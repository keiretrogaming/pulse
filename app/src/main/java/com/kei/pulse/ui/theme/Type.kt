package com.kei.pulse.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kei.pulse.R

// Signal / Crimson display face (angular, technical). The rest of the 2.0 type set lives in Fonts.kt.
val ChakraPetch = FontFamily(
    Font(R.font.chakra_petch_regular, FontWeight.Normal),
    Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_semibold, FontWeight.SemiBold),
    Font(R.font.chakra_petch_bold, FontWeight.Bold),
)

/**
 * The Material type scale for one theme. Numerals and big titles use the theme's display face, headings its
 * title face, small caps labels its label face (tracked), and everything else Inter (Ad Astra: Saira upright).
 * Existing screens read MaterialTheme.typography, so this alone moves them onto the 2.0 type set.
 */
fun pulseTypography(s: PulseStyle): Typography {
    // Michroma is very wide: keep its tracking modest inside dense existing layouts.
    val labelTrack = if (s.label == Michroma) 0.12f else (s.labelTracking * 0.6f).coerceAtMost(0.16f)
    // Eclipse: thin headings, like its screen titles.
    val heading = if (s.eclipse) FontWeight.Light else FontWeight.SemiBold
    return Typography(
        displayLarge = TextStyle(fontFamily = s.display, fontWeight = s.displayWeight, fontSize = 40.sp, letterSpacing = 0.02.em),
        displayMedium = TextStyle(fontFamily = s.display, fontWeight = s.displayWeight, fontSize = 32.sp, letterSpacing = 0.02.em),
        displaySmall = TextStyle(fontFamily = s.display, fontWeight = s.displayWeight, fontSize = 28.sp, letterSpacing = 0.02.em),
        headlineLarge = TextStyle(fontFamily = s.title, fontWeight = s.titleWeight, fontSize = 30.sp, letterSpacing = 0.01.em),
        headlineMedium = TextStyle(fontFamily = s.title, fontWeight = heading, fontSize = 26.sp, letterSpacing = 0.01.em),
        headlineSmall = TextStyle(fontFamily = s.title, fontWeight = heading, fontSize = 22.sp, letterSpacing = 0.01.em),
        titleLarge = TextStyle(fontFamily = s.title, fontWeight = heading, fontSize = 20.sp, letterSpacing = 0.01.em),
        titleMedium = TextStyle(fontFamily = s.body, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.em),
        titleSmall = TextStyle(fontFamily = s.body, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.em),
        bodyLarge = TextStyle(fontFamily = s.body, fontWeight = FontWeight.Normal, fontSize = 15.sp, letterSpacing = 0.em),
        bodyMedium = TextStyle(fontFamily = s.body, fontWeight = FontWeight.Normal, fontSize = 13.sp, letterSpacing = 0.em),
        bodySmall = TextStyle(fontFamily = s.body, fontWeight = FontWeight.Normal, fontSize = 12.sp, letterSpacing = 0.em),
        labelLarge = TextStyle(fontFamily = s.body, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.02.em),
        labelMedium = TextStyle(fontFamily = s.label, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = labelTrack.em),
        labelSmall = TextStyle(fontFamily = s.label, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = labelTrack.em),
    )
}
