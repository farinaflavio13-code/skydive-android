package com.skydive.assistant.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.ui.theme.SkyCyan
import com.skydive.assistant.ui.theme.SkyMuted
import com.skydive.assistant.ui.theme.SkyOrange
import com.skydive.assistant.ui.theme.SkyOutline
import com.skydive.assistant.ui.theme.SkySurface
import com.skydive.assistant.ui.theme.SkyTeal
import com.skydive.assistant.ui.theme.SkyText

@Composable
fun SkyCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, SkyOutline.copy(alpha = 0.55f))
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
    colors: List<Color> = listOf(SkyTeal, SkyCyan),
    contentColor: Color = Color(0xFF042F2E)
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
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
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
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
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
    accent: Color = SkyTeal
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.03f))
            .border(1.dp, if (selected) accent else SkyOutline.copy(alpha = 0.75f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = if (selected) accent else SkyMuted,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
            accent = SkyTeal,
            onClick = { onModeChange(AgentMode.DRIVE) }
        )
        ModeCard(
            modifier = Modifier.weight(1f),
            title = "Guida",
            subtitle = "Mostra dove toccare",
            icon = Icons.Rounded.AutoAwesome,
            selected = mode == AgentMode.GUIDE,
            accent = SkyOrange,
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
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (selected) accent.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.03f))
            .border(if (selected) 1.5.dp else 1.dp, if (selected) accent else SkyOutline.copy(alpha = 0.6f), shape)
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accent else SkyMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                color = SkyText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selezionato",
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = subtitle,
            color = SkyMuted,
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
        shape = RoundedCornerShape(18.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, if (granted) SkyTeal.copy(alpha = 0.28f) else SkyOutline.copy(alpha = 0.6f))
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
                    .clip(RoundedCornerShape(13.dp))
                    .background((if (granted) SkyTeal else actionAccent).copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) SkyTeal else actionAccent,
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
                        granted -> StatusPill("Attivo", SkyTeal)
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
                    tint = SkyTeal,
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
                        fontWeight = FontWeight.Bold,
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
    cursorColor = SkyTeal,
    focusedBorderColor = SkyTeal,
    unfocusedBorderColor = SkyOutline,
    disabledBorderColor = SkyOutline,
    focusedLabelColor = SkyTeal,
    unfocusedLabelColor = SkyMuted,
    errorBorderColor = com.skydive.assistant.ui.theme.SkyRed,
    errorLabelColor = com.skydive.assistant.ui.theme.SkyRed,
    focusedSupportingTextColor = SkyMuted,
    unfocusedSupportingTextColor = SkyMuted,
    errorSupportingTextColor = com.skydive.assistant.ui.theme.SkyRed,
    focusedPlaceholderColor = SkyMuted.copy(alpha = 0.7f),
    unfocusedPlaceholderColor = SkyMuted.copy(alpha = 0.7f),
    focusedTrailingIconColor = SkyMuted,
    unfocusedTrailingIconColor = SkyMuted
)
