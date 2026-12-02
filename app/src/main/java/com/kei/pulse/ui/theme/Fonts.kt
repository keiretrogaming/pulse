package com.kei.pulse.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.kei.pulse.R

// The PULSE 2.0 type set. Every face is bundled (Google Fonts, SIL Open Font License) so the themes look the
// same offline. Variable fonts get one Font entry per weight the UI uses, each pinned with variation settings.

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weight: Int, width: Float? = null): Font = Font(
    resId = res,
    weight = FontWeight(weight),
    variationSettings = if (width != null) {
        FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width))
    } else {
        FontVariation.Settings(FontVariation.weight(weight))
    },
)

/** Body and UI text in every theme (the boards' `Inter, system-ui`). */
val Inter = FontFamily(
    variable(R.font.inter_variable, 400),
    variable(R.font.inter_variable, 500),
    variable(R.font.inter_variable, 600),
    variable(R.font.inter_variable, 700),
)

/** Cyberpunk numerals. */
val Orbitron = FontFamily(
    variable(R.font.orbitron_variable, 600),
    variable(R.font.orbitron_variable, 700),
    variable(R.font.orbitron_variable, 800),
)

/** Cyberpunk small readouts. */
val ShareTechMono = FontFamily(Font(R.font.share_tech_mono, FontWeight.Normal))

/** Ronin: titles, labels and numerals. */
val BarlowCondensed = FontFamily(
    Font(R.font.barlow_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

/** Ad Astra numerals and titles: Saira at width 125 (wide, cinematic). */
val SairaWide = FontFamily(
    variable(R.font.saira_variable, 500, 125f),
    variable(R.font.saira_variable, 600, 125f),
    variable(R.font.saira_variable, 700, 125f),
)

/** Ad Astra body and metadata: Saira upright at width 96. Never a serif in Ad Astra. */
val SairaBody = FontFamily(
    variable(R.font.saira_variable, 400, 96f),
    variable(R.font.saira_variable, 500, 96f),
    variable(R.font.saira_variable, 600, 96f),
)

/** Ad Astra wide-tracked labels. */
val Michroma = FontFamily(Font(R.font.michroma, FontWeight.Normal))

/** Eclipse numerals and titles: Saira, thin and a little wide. */
val SairaThin = FontFamily(
    variable(R.font.saira_variable, 200, 112f),
    variable(R.font.saira_variable, 300, 112f),
    variable(R.font.saira_variable, 400, 112f),
    variable(R.font.saira_variable, 500, 112f),
    variable(R.font.saira_variable, 600, 112f),
)

/** Crimson numerals and titles: Saira, upright. */
val SairaEmber = FontFamily(
    variable(R.font.saira_variable, 500, 92f),
    variable(R.font.saira_variable, 600, 92f),
    variable(R.font.saira_variable, 700, 92f),
)
