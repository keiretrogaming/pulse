package com.kei.pulse.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Material shapes for one theme, so existing dialogs, buttons and cards follow the 2.0 shape language. */
fun pulseShapes(s: PulseStyle): Shapes = when (s.cardForm) {
    CardForm.ROUNDED, CardForm.VOID -> Shapes(
        extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp),
    )
    CardForm.CHAMFER -> Shapes(
        extraSmall = CutCornerShape(topStart = 4.dp, bottomEnd = 4.dp),
        small = CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp),
        medium = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp),
        large = CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp),
        extraLarge = CutCornerShape(topStart = 18.dp, bottomEnd = 18.dp),
    )
    CardForm.SQUARE, CardForm.EMBER -> Shapes(
        extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(2.dp), medium = RoundedCornerShape(4.dp),
        large = RoundedCornerShape(4.dp), extraLarge = RoundedCornerShape(6.dp),
    )
    CardForm.GLASS -> Shapes(
        extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(5.dp), medium = RoundedCornerShape(6.dp),
        large = RoundedCornerShape(6.dp), extraLarge = RoundedCornerShape(10.dp),
    )
}
