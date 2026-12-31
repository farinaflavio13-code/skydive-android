package com.skydive.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.ui.theme.SkyBlue
import com.skydive.assistant.ui.theme.SkyBlueDeep
import com.skydive.assistant.ui.theme.SkyBlueSoft
import com.skydive.assistant.ui.theme.SkyGreen
import com.skydive.assistant.ui.theme.SkyMuted
import com.skydive.assistant.ui.theme.SkyOrange
import com.skydive.assistant.ui.theme.SkyOutline
import com.skydive.assistant.ui.theme.SkyRed
import com.skydive.assistant.ui.theme.SkySurface
import com.skydive.assistant.ui.theme.SkySurfaceHigh
import com.skydive.assistant.ui.theme.SkyText
import kotlin.math.cos
import kotlin.math.sin

/**
 * The SkyDive mark: a white-blue scalloped cloud with the dark navy pointer inside,
 * drawn in code so it stays sharp at any size.
 */
@Composable
fun SkyDiveLogo(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Canvas(modifier = modifier.size(size)) {
        val side = this.size.minDimension
        val r = side / 2f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val lobes = listOf(
            0f to 0.34f, 51f to 0.34f, 103f to 0.34f, 154f to 0.34f,
            206f to 0.34f, 257f to 0.34f, 309f to 0.34f
        )
        fun drawBlob(color: Color, scale: Float) {
            for ((deg, dist) in lobes) {
                val a = Math.toRadians(deg.toDouble())
                drawCircle(
                    color = color,
                    radius = r * 0.42f * scale,
                    center = Offset(
                        cx + (cos(a) * r * dist * scale).toFloat(),
                        cy + (sin(a) * r * dist * scale).toFloat()
                    )
                )
            }
            drawCircle(color = color, radius = r * 0.74f * scale, center = Offset(cx, cy))
        }
        drawBlob(Color(0xFFC4E0FF), 1.06f)
        drawBlob(Color.White, 1.0f)
        drawBlob(Color.White, 0.78f)
        val body = Brush.radialGradient(
            colors = listOf(Color(0xFFB9E2FF), Color(0xFFEAF6FF), Color.White),
            center = Offset(cx, cy + r * 0.22f),
            radius = r * 1.0f
        )
        drawBlob(Color.White, 0.98f)
        for ((deg, dist) in lobes) {
            val a = Math.toRadians(deg.toDouble())
            drawCircle(
                brush = body,
                radius = r * 0.40f,
                center = Offset(
                    cx + (cos(a) * r * dist * 0.98f).toFloat(),
                    cy + (sin(a) * r * dist * 0.98f).toFloat()
                )
            )
        }
        drawCircle(brush = body, radius = r * 0.72f, center = Offset(cx, cy))

        val pointer = Path().apply {
            moveTo(cx - r * 0.10f, cy - r * 0.34f)
            cubicTo(
                cx + r * 0.10f, cy - r * 0.36f,
                cx + r * 0.34f, cy - r * 0.18f,
                cx + r * 0.22f, cy + r * 0.02f
            )
            cubicTo(
                cx + r * 0.16f, cy + r * 0.12f,
                cx + r * 0.02f, cy + r * 0.30f,
                cx - r * 0.10f, cy + r * 0.46f
            )
            cubicTo(
                cx - r * 0.18f, cy + r * 0.34f,
                cx - r * 0.26f, cy + r * 0.02f,
                cx - r * 0.22f, cy - r * 0.16f
            )
            close()
        }
        drawPath(
            path = pointer,
            color = SkyBlueDeep,
            style = Stroke(width = r * 0.16f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(path = pointer, color = SkyBlueDeep)
    }
}

@Composable
fun SkyCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, SkyOutline)
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun GradientButton(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    colors: List<Color> = listOf(SkyBlue, Color(0xFF5CA6F7)),
    contentColor: Color = Color.White
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(50))
            .background(Brush.linearGradient(colors))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(21.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = SkyBlue
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) accent else SkySurface)
            .border(1.dp, if (selected) accent else SkyOutline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else SkyText,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
fun ModeSelector(
    mode: AgentMode,
    onModeChange: (AgentMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ModeCard(
            modifier = Modifier.weight(1f),
            title = "Drive",
            subtitle = "Agisce sul telefono",
            icon = Icons.Rounded.TouchApp,
            selected = mode == AgentMode.DRIVE,
            onClick = { onModeChange(AgentMode.DRIVE) }
        )
        ModeCard(
            modifier = Modifier.weight(1f),
            title = "Guida",
            subtitle = "Mostra dove toccare",
            icon = Icons.Rounded.AutoAwesome,
            selected = mode == AgentMode.GUIDE,
            onClick = { onModeChange(AgentMode.GUIDE) }
        )
    }
}

@Composable
private fun ModeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.16f))
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) Color.White else Color.White.copy(alpha = 0.35f),
                shape
            )
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) SkyBlue else Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                color = if (selected) SkyBlueDeep else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selezionato",
                    tint = SkyBlue,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = if (selected) SkyMuted else Color.White.copy(alpha = 0.85f),
            fontSize = 11.5.sp,
            lineHeight = 15.sp
        )
    }
}

@Composable
fun PermissionCard(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    required: Boolean,
    actionLabel: String,
    actionAccent: Color,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, SkyOutline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (granted) Color(0xFFE8F7EE) else SkyBlueSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) SkyGreen else actionAccent,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 11.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        color = SkyText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(7.dp))
                    when {
                        granted -> StatusPill("Attivo", SkyGreen)
                        required -> StatusPill("Necessario", SkyOrange)
                        else -> StatusPill("Opzionale", SkyMuted)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = description,
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp
                )
            }
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Concesso",
                    tint = SkyGreen,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = actionLabel,
                        color = actionAccent,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun skyFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = SkyText,
    unfocusedTextColor = SkyText,
    disabledTextColor = SkyMuted,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    cursorColor = SkyBlue,
    focusedBorderColor = SkyBlue,
    unfocusedBorderColor = SkyOutline,
    disabledBorderColor = SkyOutline,
    focusedLabelColor = SkyBlue,
    unfocusedLabelColor = SkyMuted,
    errorBorderColor = SkyRed,
    errorLabelColor = SkyRed,
    focusedSupportingTextColor = SkyMuted,
    unfocusedSupportingTextColor = SkyMuted,
    errorSupportingTextColor = SkyRed,
    focusedPlaceholderColor = SkyMuted.copy(alpha = 0.7f),
    unfocusedPlaceholderColor = SkyMuted.copy(alpha = 0.7f),
    focusedTrailingIconColor = SkyMuted,
    unfocusedTrailingIconColor = SkyMuted
)
