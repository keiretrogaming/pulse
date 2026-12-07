package com.kei.pulse.ui.v2

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.kei.pulse.R
import com.kei.pulse.data.FanController
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.RgbMode

@Composable
fun powerTierLabel(tier: PowerTier): String = when (tier) {
    PowerTier.MAX -> stringResource(R.string.tier_max)
    PowerTier.BALANCED -> stringResource(R.string.tier_balanced)
    PowerTier.POWER_SAVING -> stringResource(R.string.tier_power_saving)
    PowerTier.CUSTOM -> stringResource(R.string.tier_custom)
}

@Composable
fun powerTierTagline(tier: PowerTier): String = when (tier) {
    PowerTier.MAX -> stringResource(R.string.tier_max_tagline)
    PowerTier.BALANCED -> stringResource(R.string.tier_balanced_tagline)
    PowerTier.POWER_SAVING -> stringResource(R.string.tier_power_saving_tagline)
    PowerTier.CUSTOM -> stringResource(R.string.tier_custom_tagline)
}

@Composable
fun autoTdpBiasLabel(bias: AutoTdpBias): String = when (bias) {
    AutoTdpBias.EFFICIENT -> stringResource(R.string.bias_efficient)
    AutoTdpBias.BALANCED -> stringResource(R.string.bias_balanced)
    AutoTdpBias.SMOOTH -> stringResource(R.string.bias_smooth)
}

@Composable
fun fanModeLabelShared(mode: Int?): String = when (mode) {
    FanController.SILENT -> stringResource(R.string.fan_mode_silent)
    FanController.SMART -> if (FanController.hardware.hasVendorModes) stringResource(R.string.fan_mode_smart) else stringResource(R.string.fan_mode_ayaneo)
    FanController.SPORT -> stringResource(R.string.fan_mode_sport)
    FanController.CUSTOM -> stringResource(R.string.fan_mode_custom)
    else -> FanController.labelFor(mode)
}

@Composable
fun rgbModeLabelShared(mode: RgbMode): String = when (mode) {
    RgbMode.OFF -> stringResource(R.string.rgb_mode_off)
    RgbMode.BATTERY -> stringResource(R.string.rgb_mode_battery)
    RgbMode.HEAT -> stringResource(R.string.rgb_mode_heat)
    RgbMode.MANUAL -> stringResource(R.string.rgb_mode_manual)
}
