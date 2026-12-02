package com.kei.pulse.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.PulseThemeId

/** How a theme cuts its cards (the 2.0 boards' shape language). */
enum class CardForm {
    /** Signal, Crimson: soft 18 dp corners with a rim-lit gradient border. */
    ROUNDED,

    /** Cyberpunk: square corners with the top-left and bottom-right chamfered. */
    CHAMFER,

    /** Ronin: near-square sumi panels with a hairline steel border. */
    SQUARE,

    /** Ad Astra: smoked glass, 6 dp corners, "+" crosshairs on two corners. */
    GLASS,

    /** Eclipse: black, a hairline, and one star breaking over an edge. */
    VOID,

    /** Crimson: plain dark glass, with the light of a horizon along its foot. */
    EMBER,
}

/** The mark drawn before a section label. */
enum class LabelMark { BAR, SLASH, NONE, RING }

/**
 * Every visual token of one 2.0 theme. Read it with [LocalPulseStyle]; [PulseTheme] provides it, so the main
 * app, the in-game overlay and the Quick Access bar all draw from the same set.
 */
@Immutable
data class PulseStyle(
    val id: PulseThemeId,
    // Colour
    val accent: Color,
    val accentBright: Color,
    val accentDeep: Color,
    /** The second neon: Cyberpunk's cyan, Ad Astra's periwinkle. Equals [accent] where a theme has one hue. */
    val accent2: Color,
    val ink: Color,
    val inkDim: Color,
    val inkFaint: Color,
    val good: Color,
    val warn: Color,
    val hot: Color,
    val screenTop: Color,
    val screenBottom: Color,
    val cardTop: Color,
    val cardBottom: Color,
    val hairline: Color,
    /** Unselected segment / tile fill. */
    val well: Color,
    /** Unlit meter segments and bar tracks (opaque, so it never glows on translucent cards). */
    val track: Color,
    // Type
    val display: FontFamily,
    val displayWeight: FontWeight,
    val title: FontFamily,
    val label: FontFamily,
    val labelTracking: Float,
    val body: FontFamily,
    val meta: FontFamily,
    /** Ronin, Ad Astra and Eclipse set screen titles in capitals ("TUNE"). */
    val capsTitles: Boolean,
    // Form
    val cardForm: CardForm,
    val labelMark: LabelMark,
    /** Signal, Crimson, Ronin: the small "chip pins" on the hero card's top edge. */
    val pins: Boolean,
    /** Ad Astra: "+" crosshairs on card corners. */
    val crosshairs: Boolean,
    /** Cyberpunk: the chromatic split on big numerals. */
    val glitch: Boolean,
    /** 0..1: how much bloom the accent gets (Ronin is matte, Cyberpunk is loud). */
    val glow: Float,
) {
    val cardShape: CornerBasedShape
        get() = when (cardForm) {
            CardForm.ROUNDED -> RoundedCornerShape(18.dp)
            CardForm.CHAMFER -> CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp)
            CardForm.SQUARE -> RoundedCornerShape(4.dp)
            CardForm.GLASS -> RoundedCornerShape(6.dp)
            CardForm.VOID -> RoundedCornerShape(24.dp)
            CardForm.EMBER -> RoundedCornerShape(14.dp)
        }

    /** Tiles, segments, buttons: one step smaller than a card. */
    val controlShape: CornerBasedShape
        get() = when (cardForm) {
            CardForm.ROUNDED -> RoundedCornerShape(12.dp)
            CardForm.CHAMFER -> CutCornerShape(topStart = 8.dp, bottomEnd = 8.dp)
            CardForm.SQUARE -> RoundedCornerShape(2.dp)
            CardForm.GLASS -> RoundedCornerShape(5.dp)
            CardForm.VOID -> RoundedCornerShape(22.dp)
            CardForm.EMBER -> RoundedCornerShape(9.dp)
        }

    val chipShape: CornerBasedShape
        get() = when (cardForm) {
            CardForm.ROUNDED -> RoundedCornerShape(999.dp)
            CardForm.CHAMFER -> CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp)
            CardForm.SQUARE -> RoundedCornerShape(2.dp)
            CardForm.GLASS -> RoundedCornerShape(4.dp)
            CardForm.VOID -> RoundedCornerShape(999.dp)
            CardForm.EMBER -> RoundedCornerShape(7.dp)
        }

    /** Eclipse draws its own meters, rings, switch and overlay panels. */
    val eclipse: Boolean get() = cardForm == CardForm.VOID

    /** Crimson draws its own meters, marks and light (ui/v2/CrimsonKit.kt). */
    val crimson: Boolean get() = cardForm == CardForm.EMBER

    /** Screen and card titles: Eclipse's are thin, everyone else's bold. Small caps labels follow the same split. */
    val titleWeight: FontWeight get() = if (eclipse) FontWeight.Light else FontWeight.Bold
    val labelWeight: FontWeight get() = if (eclipse) FontWeight.Medium else FontWeight.Bold

    /** The themes whose overlay pieces are rounded boxes (Signal, Crimson, Eclipse). */
    val soft: Boolean get() = cardForm == CardForm.ROUNDED || cardForm == CardForm.VOID || cardForm == CardForm.EMBER

    val cardRadius: Dp
        get() = when (cardForm) {
            CardForm.ROUNDED -> 18.dp
            CardForm.CHAMFER -> 0.dp
            CardForm.SQUARE -> 4.dp
            CardForm.GLASS -> 6.dp
            CardForm.VOID -> 24.dp
            CardForm.EMBER -> 14.dp
        }
}

val LocalPulseStyle = staticCompositionLocalOf { pulseStyleFor(PulseThemeId.SIGNAL) }

/** The 2.0 tokens for [themeId]. A custom accent (Settings → Appearance) replaces the theme's main hue. */
fun pulseStyleFor(themeId: PulseThemeId, customAccent: Color? = null): PulseStyle {
    val base = when (themeId) {
        PulseThemeId.SIGNAL -> PulseStyle(
            id = themeId,
            accent = Color(0xFF3DF0E0), accentBright = Color(0xFFB4FFF9), accentDeep = Color(0xFF17605B),
            accent2 = Color(0xFF3DF0E0),
            ink = Color(0xFFE6F6F4), inkDim = Color(0xFF9DB3B9), inkFaint = Color(0xFF6F858C),
            good = Color(0xFF62FFB8), warn = Color(0xFFFFB648), hot = Color(0xFFFF5D6C),
            screenTop = Color(0xFF10293A), screenBottom = Color(0xFF04080D),
            cardTop = Color(0xFF0F1D2A), cardBottom = Color(0xFF09121B),
            hairline = Color(0xFF182838), well = Color(0xFF0C1620), track = Color(0xFF15222F),
            display = ChakraPetch, displayWeight = FontWeight.Bold, title = ChakraPetch, label = ChakraPetch,
            labelTracking = 0.2f, body = Inter, meta = Inter, capsTitles = false,
            cardForm = CardForm.ROUNDED, labelMark = LabelMark.BAR,
            pins = true, crosshairs = false, glitch = false, glow = 0.8f,
        )
        PulseThemeId.CRIMSON -> PulseStyle(
            id = themeId,
            accent = Color(0xFFF2452A), accentBright = Color(0xFFFFB27A), accentDeep = Color(0xFF6B120C),
            accent2 = Color(0xFFFFA75E),
            ink = Color(0xFFFBF3EF), inkDim = Color(0xFFB9A49D), inkFaint = Color(0xFF8A746D),
            good = Color(0xFFFFB27A), warn = Color(0xFFFFB84D), hot = Color(0xFFFF5A4D),
            screenTop = Color(0xFF050101), screenBottom = Color(0xFF050101),
            cardTop = Color(0xD0050101), cardBottom = Color(0xD8080202),
            hairline = Color(0x24FFB09A), well = Color(0x80040000), track = Color(0xFF2A1512),
            display = SairaEmber, displayWeight = FontWeight.SemiBold, title = SairaEmber, label = Inter,
            labelTracking = 0.14f, body = Inter, meta = Inter, capsTitles = false,
            cardForm = CardForm.EMBER, labelMark = LabelMark.NONE,
            pins = false, crosshairs = false, glitch = false, glow = 0.5f,
        )
        PulseThemeId.CYBERPUNK -> PulseStyle(
            id = themeId,
            accent = Color(0xFFFF2BD6), accentBright = Color(0xFFFF8BEB), accentDeep = Color(0xFF5A0F55),
            accent2 = Color(0xFF25E6FF),
            ink = Color(0xFFEEE7F5), inkDim = Color(0xFFA993C3), inkFaint = Color(0xFF7A6196),
            good = Color(0xFF39FF88), warn = Color(0xFFFFE600), hot = Color(0xFFFF4D6D),
            screenTop = Color(0xFF1A0F24), screenBottom = Color(0xFF050307),
            cardTop = Color(0xFF19111F), cardBottom = Color(0xFF100B14),
            hairline = Color(0xFF40126E), well = Color(0xFF140E18), track = Color(0xFF24152E),
            display = Orbitron, displayWeight = FontWeight.ExtraBold, title = ChakraPetch, label = ChakraPetch,
            labelTracking = 0.2f, body = Inter, meta = ShareTechMono, capsTitles = false,
            cardForm = CardForm.CHAMFER, labelMark = LabelMark.BAR,
            pins = false, crosshairs = false, glitch = true, glow = 1f,
        )
        PulseThemeId.RONIN -> PulseStyle(
            id = themeId,
            accent = Color(0xFFE11D36), accentBright = Color(0xFFFF2E3A), accentDeep = Color(0xFF8A1020),
            accent2 = Color(0xFFC9D0D7),
            ink = Color(0xFFECEEF0), inkDim = Color(0xFF9FA9B7), inkFaint = Color(0xFF6E7887),
            good = Color(0xFF7FD9A0), warn = Color(0xFFF2A93B), hot = Color(0xFFFF4D5E),
            screenTop = Color(0xFF16161A), screenBottom = Color(0xFF08080A),
            cardTop = Color(0xBD1A1A1D), cardBottom = Color(0xD1101012),
            hairline = Color(0x21C9D0D7), well = Color(0xFF141416), track = Color(0xFF27282C),
            display = BarlowCondensed, displayWeight = FontWeight.SemiBold, title = BarlowCondensed,
            label = BarlowCondensed, labelTracking = 0.24f, body = Inter, meta = Inter, capsTitles = true,
            cardForm = CardForm.SQUARE, labelMark = LabelMark.SLASH,
            pins = true, crosshairs = false, glitch = false, glow = 0.45f,
        )
        PulseThemeId.ADASTRA -> PulseStyle(
            id = themeId,
            accent = Color(0xFF84FFFF), accentBright = Color(0xFFDDFBFF), accentDeep = Color(0xFF07343A),
            accent2 = Color(0xFF8C9EFF),
            ink = Color(0xFFE6F6FF), inkDim = Color(0xFF9AA3C7), inkFaint = Color(0xFF8B93B8),
            good = Color(0xFF84FFFF), warn = Color(0xFFFF8F00), hot = Color(0xFFFF6E5A),
            screenTop = Color(0xFF0B1020), screenBottom = Color(0xFF05070E),
            cardTop = Color(0x8F12162C), cardBottom = Color(0xB8080A18),
            hairline = Color(0x2B8C9EFF), well = Color(0x8C080A16), track = Color(0xFF161B33),
            display = SairaWide, displayWeight = FontWeight.Bold, title = SairaWide, label = Michroma,
            labelTracking = 0.32f, body = SairaBody, meta = SairaBody, capsTitles = true,
            cardForm = CardForm.GLASS, labelMark = LabelMark.NONE,
            pins = false, crosshairs = true, glitch = false, glow = 0.7f,
        )
        PulseThemeId.ECLIPSE -> PulseStyle(
            id = themeId,
            accent = Color(0xFFF6F1E8), accentBright = Color(0xFFFFFFFF), accentDeep = Color(0xFF4C4B4A),
            accent2 = Color(0xFF9CC8FF),
            ink = Color(0xFFF5F5F4), inkDim = Color(0xFFA3A5AA), inkFaint = Color(0xFF777A80),
            good = Color(0xFFF6F1E8), warn = Color(0xFFFFC267), hot = Color(0xFFFF5C6E),
            screenTop = Color.Black, screenBottom = Color.Black,
            cardTop = Color(0x8F000000), cardBottom = Color(0x8F000000),
            hairline = Color(0x26FFFFFF), well = Color(0x66000000), track = Color(0xFF1D1D20),
            display = SairaThin, displayWeight = FontWeight.Light, title = SairaThin, label = SairaThin,
            labelTracking = 0.22f, body = Inter, meta = Inter, capsTitles = true,
            cardForm = CardForm.VOID, labelMark = LabelMark.RING,
            pins = false, crosshairs = false, glitch = false, glow = 0.5f,
        )
    }
    return if (customAccent != null) base.copy(accent = customAccent, accentBright = customAccent) else base
}
