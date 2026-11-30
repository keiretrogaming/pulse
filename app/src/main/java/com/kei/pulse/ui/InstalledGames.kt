package com.kei.pulse.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kei.pulse.model.PerAppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How many per-game profiles belong to a game that is installed, which is how many the Games list shows. A profile
 * stays saved for when its game comes back; counted, it made "5 set up" over a list of four (Portal, 2026-11-29).
 */
object InstalledGames {
    fun count(configs: List<PerAppConfig>, installed: (String) -> Boolean): Int = configs.count { installed(it.packageName) }

    /** The apps the Games list shows: those with a launcher entry. */
    fun listed(pm: PackageManager): Set<String> = pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PackageManager.MATCH_ALL,
    ).mapTo(HashSet()) { it.activityInfo.packageName }
}

/** [InstalledGames.count] for the header and Settings, looked up again on every return to the app (0 until it is known). */
@Composable
fun rememberInstalledGames(configs: List<PerAppConfig>): Int {
    val pm = LocalContext.current.packageManager
    var returns by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        returns++
        onPauseOrDispose {}
    }
    val count by produceState(0, configs, returns) {
        value = if (configs.isEmpty()) 0 else withContext(Dispatchers.IO) { InstalledGames.count(configs, InstalledGames.listed(pm)::contains) }
    }
    return count
}
