package com.kei.pulse.model

/**
 * The handhelds PULSE has been tested on, by maker, as Settings → Diagnostics & About lists them. Each runs on a
 * chip [DeviceProfiles] knows (Dragonwing Q8, Snapdragon 8 Gen 2 or Snapdragon 8 Elite); a device on any other chip gets the main
 * screen's "hasn't been tested on this device" notice. Add a device here only once it has been tested on hardware.
 */
object TestedDevices {
    val byMaker: List<Pair<String, List<String>>> = listOf(
        "AYN" to listOf("Odin 3", "Odin 3 Portal", "Thor"),
        // The Pocket 6 was tested on earlier versions of PULSE, as the README says.
        "Retroid" to listOf("Pocket Nova", "Pocket Duo Lite Plus", "Pocket 6 (earlier versions)"),
        // Experimental until AYANEO's firmware bug is handled: its power driver takes a max-clock CPU floor when Android's
        // game power mode turns on (any game, DroidDeck included) and never releases it, so idle draw stays high.
        "AYANEO" to listOf("Pocket FIT Elite (Experimental)"),
    )
}
