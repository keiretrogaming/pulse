package com.kei.pulse.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.bodyStyle

/**
 * The bar shown while the overlay is being moved (2026-12-05 hotfix): how to move it, then Reset and Done, each drawn
 * with its controller button the way the Quick Access footer draws "A Select / B Close", and tappable. Its window takes
 * the controller while it is up (PerformanceOverlay), so the D-pad nudges the overlay and A or B finishes; the game has
 * the controller back the moment it locks. Only moving lives here (a Layout button beside it was unclear: user, Portal).
 */
@Composable
internal fun OverlayMoveBar(onReset: () -> Unit, onDone: () -> Unit) {
    val s = LocalPulseStyle.current
    val pill = RoundedCornerShape(50)
    com.kei.pulse.ui.v2.CappedTextScale {
        Row(
            modifier = Modifier
                .padding(6.dp)
                .clip(pill)
                .background(Color(0xF00C0C10))
                .border(1.dp, s.accent.copy(alpha = 0.5f), pill)
                .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("✥  Drag it, or nudge with the D-pad", style = bodyStyle(13.sp, Color.White, FontWeight.Medium), maxLines = 1)
            MoveBarButton("X", s.inkDim, "Reset", primary = false, onClick = onReset)
            MoveBarButton("A", s.good, "Done", primary = true, onClick = onDone)
        }
    }
}

@Composable
private fun MoveBarButton(key: String, keyColor: Color, label: String, primary: Boolean, onClick: () -> Unit) {
    val pill = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .clip(pill)
            .background(if (primary) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(keyColor.copy(alpha = 0.18f))
                .border(1.dp, keyColor.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(key, style = bodyStyle(10.5.sp, keyColor, FontWeight.Bold))
        }
        Text(label, style = bodyStyle(13.sp, Color.White, if (primary) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
    }
}
