package com.skydive.assistant.control

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.coroutines.resume

/** Hardware helpers used by the agent tools: battery, torch and current GPS location. */
class DeviceController(context: Context) {
    private val appContext = context.applicationContext

    // ---------------------------------------------------------------------------------------------
    // Battery
    // ---------------------------------------------------------------------------------------------

    fun batteryStatus(): ToolResult {
        val manager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val percent = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 } ?: -1
        val charging = runCatching { manager?.isCharging == true }.getOrDefault(false)
        if (percent < 0) {
            return ToolResult(false, "Livello della batteria non disponibile su questo dispositivo.")
        }
        val message = "Batteria al $percent%${if (charging) ", in carica." else ", non in carica."}"
        return ToolResult(
            ok = true,
            message = message,
            extra = buildJsonObject {
                put("battery_percent", percent)
                put("charging", charging)
            },
            settleMs = 80L
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Torch
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    suspend fun setFlashlight(enabled: Boolean): ToolResult = withContext(Dispatchers.Main.immediate) {
        val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return@withContext ToolResult(
                false,
                "Torcia non disponibile su questo dispositivo.",
                settleMs = 120L
            )
        val cameraId = findFlashCameraId(manager)
            ?: return@withContext ToolResult(
                false,
                "Nessuna fotocamera con flash disponibile su questo dispositivo.",
                settleMs = 120L
            )
        try {
            manager.setTorchMode(cameraId, enabled)
            ToolResult(
                ok = true,
                message = if (enabled) "Torcia accesa." else "Torcia spenta.",
                extra = buildJsonObject { put("flashlight", enabled) },
                settleMs = 180L
            )
        } catch (e: Exception) {
            ToolResult(
                ok = false,
                message = "Impossibile ${if (enabled) "accendere" else "spegnere"} la torcia: " +
                    (e.message ?: "errore sconosciuto") + ".",
                settleMs = 150L
            )
        }
    }

    private fun findFlashCameraId(manager: CameraManager): String? {
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val withFlash = ids.mapNotNull { id ->
            val characteristics = runCatching { manager.getCameraCharacteristics(id) }.getOrNull()
                ?: return@mapNotNull null
            val hasFlash = runCatching {
                characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }.getOrDefault(false)
            if (!hasFlash) return@mapNotNull null
            val facing = runCatching {
                characteristics.get(CameraCharacteristics.LENS_FACING)
            }.getOrNull()
            id to facing
        }
        return withFlash.firstOrNull { it.second == CameraCharacteristics.LENS_FACING_BACK }?.first
            ?: withFlash.firstOrNull()?.first
    }

    // ---------------------------------------------------------------------------------------------
    // Location
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    suspend fun currentLocation(): ToolResult {
        val fineGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) {
            return ToolResult(
                false,
                "Permesso di posizione non concesso. Concedilo dalla dashboard di SkyDive e riprova.",
                settleMs = 100L
            )
        }

        val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return ToolResult(false, "Servizio di posizione non disponibile.", settleMs = 100L)

        val enabledProviders = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        ).filter { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }

        val bestLastKnown = enabledProviders
            .mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            .maxByOrNull { it.time }

        if (enabledProviders.isEmpty()) {
            return if (bestLastKnown != null) {
                locationResult(bestLastKnown, approximate = true)
            } else {
                ToolResult(
                    false,
                    "Posizione non disponibile: GPS e rete sono disattivati. Attiva la posizione e riprova.",
                    extra = buildJsonObject { put("location_enabled", false) },
                    settleMs = 100L
                )
            }
        }

        val provider = if (enabledProviders.contains(LocationManager.GPS_PROVIDER)) {
            LocationManager.GPS_PROVIDER
        } else {
            LocationManager.NETWORK_PROVIDER
        }

        val fresh = withTimeoutOrNull(6_500L) { awaitCurrentLocation(manager, provider) }
        val location = fresh ?: bestLastKnown
            ?: return ToolResult(
                false,
                "Impossibile ottenere la posizione in questo momento. Prova all'aperto o attiva il GPS.",
                settleMs = 100L
            )
        return locationResult(location, approximate = fresh == null)
    }

    private fun locationResult(location: Location, approximate: Boolean): ToolResult {
        val lat = String.format(Locale.US, "%.6f", location.latitude)
        val lon = String.format(Locale.US, "%.6f", location.longitude)
        val accuracy = location.accuracy.takeIf { it > 0f }?.let { " Precisione circa ${it.toInt()} m." }.orEmpty()
        val ageMinutes = ((System.currentTimeMillis() - location.time).coerceAtLeast(0L) / 60_000L)
        val note = when {
            approximate && ageMinutes >= 1L -> " (ultima posizione nota, $ageMinutes min fa)"
            approximate -> " (ultima posizione nota)"
            else -> ""
        }
        return ToolResult(
            ok = true,
            message = "Posizione: latitudine $lat, longitudine $lon.$accuracy$note",
            extra = buildJsonObject {
                put("latitude", location.latitude)
                put("longitude", location.longitude)
                put("accuracy_m", location.accuracy.toDouble())
                put("provider", location.provider ?: "")
                put("approximate", approximate)
            },
            settleMs = 100L
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitCurrentLocation(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager,
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(appContext)
                ) { location ->
                    if (continuation.isActive) continuation.resume(location)
                }
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}
