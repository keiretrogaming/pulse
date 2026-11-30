package com.kei.pulse.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SmokeShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    @Test fun smoke() {
        rule.setContent {
            PulseTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Text("PULSE 2.0 smoke", style = MaterialTheme.typography.displayMedium)
                }
            }
        }
        rule.shoot("smoke")
    }
}
