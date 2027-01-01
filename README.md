<div align="center">

# P.U.L.S.E.

### Performance Utility for Load and System Efficiency

*A no-root performance tuner for handheld gaming devices — give your handheld a brain.*

![GitHub Downloads (all assets, all releases)](https://img.shields.io/github/downloads/keiretrogaming/pulse/total)
![GitHub Release](https://img.shields.io/github/v/release/keiretrogaming/pulse)
![Android](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![No root required](https://img.shields.io/badge/root-not%20required-brightgreen)
![License](https://img.shields.io/badge/license-GPL%20v2.0-blue)

<img src="docs/screenshots/hero.png" alt="PULSE main screen" width="720">

</div>

---

## What is PULSE?

I kept wanting two things from my handheld that felt mutually exclusive: **good, sustained frame rates** and **a battery that lasts (and a fan that isn't screaming).** Stock firmware gives you a couple of blunt "performance modes" and calls it a day. I wanted a knob for everything — and something smart enough to turn those knobs for me, per game, in real time.

So I built **PULSE**.

It is a per-cluster CPU/GPU tuner, a closed-loop **AutoTDP** controller that holds a target frame rate and trims the clocks it doesn't need for it, a closed-loop **Custom fan** controller, an in-game **overlay** and **Quick Access bar**, a **Device page** that reads your own unit's health and specs, and joystick **RGB** control — and it does all of it **without Magisk and without user-granted root**. It drives the device's own built-in `PServer` service to write the protected sysfs nodes, the same no-root technique pioneered by ClusterTune (see [Attribution](#license-and-attribution)).

If your device ships that service, PULSE just works. If it does not, PULSE tells you it is incompatible and never asks you to root anything.

## Supported devices

| Device | SoC | `ro.soc.model` | GPU | Android |
| --- | --- | --- | --- | --- |
| **AYN Odin 3** / **Odin 3 Portal** | Qualcomm Dragonwing Q8 | `CQ8725S` | Adreno 830 | 15 |
| **AYN Thor** (Base / Pro / Max) | Snapdragon 8 Gen 2 | `QCS8550` | Adreno 740 | 13 |
| **Retroid Pocket Nova** / **Pocket 6** | Snapdragon 8 Gen 2 | `QCS8550` | Adreno 740 | 13 |
| **Retroid Pocket Duo Lite Plus** | Qualcomm Dragonwing | `CQ7790S` | Adreno 722 | 16 |
| **AYANEO Pocket FIT Elite** *(experimental)* | Snapdragon 8 Elite | `SM8750P` | Adreno 830 | 16 |

> PULSE reads each device's clusters, per-core frequency ranges, and GPU power levels live from sysfs at runtime, so it adapts to whatever the hardware exposes. Other AYN and Retroid handhelds with a `PServerBinder` service may work, but the ones above are what it is tuned and tested on. The Pocket 6 was tested on earlier versions of PULSE; the AYANEO uses AYANEO's own helper instead of PServer and is still experimental.

> [!WARNING]
> **PULSE changes CPU and GPU frequency limits.** That affects stability, thermals, battery life, and performance, and is **not guaranteed safe for your hardware.** Use it only if you understand what frequency limits do and accept the risk. The device's own kernel thermal limiter always stays in charge underneath PULSE, but you are still the one turning the dials.

---

## Features

### AutoTDP — the brain

This is the headline. **AutoTDP is a closed-loop controller that auto-tunes your CPU and GPU clocks, in real time, to hold a target FPS without running them higher than the game needs.** Point it at a game, give it a target (e.g. 60), and it does the rest — trimming clocks while frames are smooth, giving them back within a few seconds when a scene gets heavy, and learning each game's floor as it goes.

It judges itself by **late frames**, not just the average, and remembers what each game needs (PC games inside DroidDeck are remembered one by one). On the Odin 3 family it limits average power rather than short bursts, and lowers that limit when the device gets critically hot. Frame targets are the ones your screen can really hold: 30, 40, 60 and 120 on a 120 Hz screen.

It has an efficiency-to-smoothness bias with three modes, set globally or per game:

| Mode | What it prioritises | On the Odin 3 it aims to stay under... |
| --- | --- | --- |
| **Efficient** | Lowest power, quietest, coolest | ~11 W |
| **Balanced** | A sensible middle | ~12.5 W |
| **Smooth** | Best frames, holds clocks higher | ~14 W |

The watt number is a **limit for sustained power, not a target.** AutoTDP trims what your frame rate doesn't need, so a light game sits far below it. In a scene that can't hold the target under the limit, smooth frames come first and the overlay tells you the draw is over.

#### Does it work? The test

One Odin 3, one play session on 24 Nov 2026, AutoTDP and stock taking turns every 90 seconds in the heaviest area of Queen's Domain:

<div align="center"><img src="docs/screenshots/result-power.jpg" alt="AutoTDP against stock, taking turns: 11.97 W against 17.93 W at the same 60 fps" width="760"></div>

Same 60 fps, **33 % less power**, and a 7 °C lower peak. Late frames were too close to call. That's one session on one handheld, so don't expect it in every game. In a light game the difference is inside the test's noise:

<div align="center"><img src="docs/screenshots/result-games.jpg" alt="Power by game: Coffee Talk Tokyo 3.46 W stock, 3.28 W AutoTDP; Queen's Domain 17.93 W stock, 11.97 W AutoTDP" width="760"></div>

<sub>Odin 3, Efficient, both sides capped at 60 fps, power is the whole device with the fan included. Queen's Domain: 24 Nov 2026, 55 % render scale, 5 pairs of 90-second turns, PULSE ran the fan on both sides (45 % with AutoTDP, 100 % for most of stock). Coffee Talk Tokyo: 28 Nov 2026, 4 pairs of 75-second turns, AYN's Smart fan on both sides. One device: yours will vary.</sub>

**Newer tests were closer.** On 26 Dec 2026 I compared them again, Efficient against stock at the same 60 fps cap, two turns of about 70 seconds on each side. In Queen's Domain on the Odin 3 Portal, and in Wreckfest on the Thor and Pocket Nova, both drew the same power within 0.2 W, with about the same late frames. On the Odin 3, Queen's Domain ran much smoother with AutoTDP (59.5 fps with 28 late frames a minute, against 55 fps with 285), but it used **1.5 W more**. PULSE was open and running the fan during the stock turns too, so its own draw, about 0.2 W on the Odin 3, is in both numbers. What you save depends on the game and on how your handheld runs on stock.

It isn't always free. In Megabonk (a PC game in DroidDeck, same Odin 3, Efficient, 28 Nov 2026, 4 pairs of 75-second turns) AutoTDP drew **6.2 W against 8.4 W**, but it held the target in 84.5 % of readings against 95 % on stock. The frame difference swung too much between turns to be sure of; if a game feels less smooth to you, try Balanced or Smooth.

<details>
<summary><b>Guide: getting the most out of AutoTDP</b></summary>

<br>

<div align="center"><img src="docs/screenshots/autotdp.png" alt="AutoTDP panel" width="640"></div>

- **Turn it on, pick an FPS target, play.** With no per-app setup, AutoTDP becomes the default for any foreground game.
- **Pick a mode for the moment:** *Efficient* for long battery sessions and emulators, *Smooth* for a demanding title where you want every frame, *Balanced* when you are not sure.
- **Per-game profiles win.** Set a different mode (or target) for a specific game and PULSE remembers it.
- **Honest expectations:** a genuinely heavy AAA title on a small handheld is bound by physics — if one CPU core is pegged and cannot clock higher, no tuner can conjure 60 fps out of it. AutoTDP then gets as close as it can. If you'd rather have it cooler and quieter, pick a lower target the game can hold.
- **Fan:** AutoTDP uses the fan mode you pick: Silent, Smart, Sport or Custom.

</details>

### Custom fan (closed-loop)

PULSE drives the fan controller directly, two ways via a single **Hold a temperature** switch:

- **Hold a temperature** — a PI controller aims for a chip temperature you pick and uses only as much fan as that takes. Quiet when it can be, full when it must be.
- **Manual curve** — an EVGA-style temperature-to-fan-% spline with draggable points, a Curve offset slider (quieter to cooler), and an Auto-calibrate sweep that learns your fan's real range.

It works on the Android UI, in games and during AutoTDP. While the chip is cool or the screen is off, the maker's own fan control takes over.

<details>
<summary><b>Guide: tuning the fan</b></summary>

<br>

<div align="center"><img src="docs/screenshots/fan.png" alt="Custom fan panel" width="640"></div>

- **Most people want Hold a temperature.** Set a target (e.g. 78-80 C) and forget it — the PI controller works toward it with as little fan as it can. In a very heavy game the chip can still get hotter, even at full fan.
- **Keep the fan target at or above your AutoTDP mode's comfort point.** When AutoTDP is cooling with clocks, a slightly higher fan target lets the fan idle — quietest combo.
- **Prefer a manual curve?** Turn Hold a temperature off, drag the points, and use Curve offset to move the whole curve without redrawing it. Run **Auto-calibrate** once so the curve maps to your fan's actual duty range.
- **Physics, again:** under a heavy load these chips can run 88-94 C even at 100% fan. No curve makes a genuinely hot chip silent — but a good one keeps it quiet every other moment.

</details>

### Manual control — clocks, tiers and Power Target

When you want to drive it yourself:

- **Per-cluster CPU caps** — one slider per cpufreq policy, snapped to the device's real available frequencies.
- **GPU cap** — set via the Adreno power-level index (the lever the GPU governor actually honours).
- **CPU and GPU floors** — hold either side above a chosen share of its max for steadier frame pacing.
- **Prime-core boost limit** — cap just the prime cluster below its turbo bin to shed heat without touching the other cores.
- **Four power tiers** — AAA/Max, Balanced, Power Saving, and Custom. Snapdragon has no programmable wattage cap, so each tier is a power envelope built from CPU + GPU caps, snapped to each device's real OPPs.
- **Power Target** — a single TDP-style master slider that scales every CPU cluster and the GPU ceiling together (with an optional CPU-only mode).
- **Display** — render-scale (drop resolution for GPU headroom, fully reversible) and refresh-rate select.

### In-game overlay

Live **FPS** (average, low and trend), CPU/GPU clocks, load and temperatures, RAM, power draw and time left on battery, floating over any game. Three layouts (Compact, Detailed, Full), each with its own size. Place it in one of six spots, or use **Move overlay** to drag it anywhere or nudge it with the D-pad; Compact keeps its own place, apart from Detailed and Full. Per-game control: always show, always hide, or only over games with a profile.

<div align="center"><img src="docs/screenshots/overlay.png" alt="The overlay's three layouts" width="640"></div>

### Quick Access bar

Off by default, and worth turning on: a panel on the right edge, opened with a controller shortcut or an edge handle, that changes mode, target, bias, fan, lights, overlay, brightness and volume without leaving the game. For this game or for all games.

<div align="center"><img src="docs/screenshots/quickaccess.png" alt="Quick Access bar" width="640"></div>

### Device page

**Under the Hood** reads your own unit: battery health and charge cycles, storage wear and when the storage chip was made, what the charger is really delivering, the display and the cooling. The **spec sheet** behind it names the chip, memory, storage and panel, and shows where every value was read from. If your device doesn't report a value, it shows a dash instead of a guess.

<div align="center"><img src="docs/screenshots/device.png" alt="Device page" width="640"></div>

### Joystick RGB

Drive the joystick LEDs three ways: **Battery**, **Heat** (tracks the chip's temperature), or **Manual** per-stick colours with brightness. Off puts the lights back as they were.

### Profiles and automation

Per-game profiles that apply when you open a game and put your settings back when you leave it. Saved clock setups you can export and share. Reapply-on-boot, a setup for sleep, and a Quick Settings tile that shows the mode that is set and opens a small panel (modes, frame target, bias), steps to the next mode, or launches the app.

<div align="center"><img src="docs/screenshots/tile.png" alt="Quick Settings tile panel" width="640"></div>

### Six themes

**Signal** (default), **Crimson**, **Cyberpunk**, **Ronin**, **Ad Astra** and **Eclipse** — all dark and OLED-friendly, each with its own colours, type, shapes and background. Every page can be used with a controller (the sliders need a touch) and with Android's larger text sizes.

<div align="center"><img src="docs/screenshots/themes.png" alt="PULSE's six themes" width="720"></div>

<details>
<summary>What each theme looks like</summary>

- **Signal** — a constellation telemetry field in teal.
- **Crimson** — embers of a dying star: a molten world under a setting red giant. A still picture.
- **Cyberpunk** — neon magenta and cyan, cut corners and a perspective grid.
- **Ronin** — ink black and crimson: a lone ronin under a blood moon.
- **Ad Astra** — a ray-traced black hole over a starfield.
- **Eclipse** — a ringed world eclipsing its star, near-black for OLED screens. A still picture.

</details>

---

## Install and first run

1. **Download the latest APK** from the [Releases](https://github.com/keiretrogaming/pulse/releases) page and install it (you may need to allow "install from unknown sources").
2. **Grant two permissions** the first time PULSE asks:
   - **Usage Access** — so PULSE can tell which game is in the foreground (for per-app profiles and AutoTDP).
   - **Display over other apps** — so the OSD overlay can draw over games.
3. **That is it — no root prompt, ever.** If your device lacks the `PServerBinder` service, PULSE will tell you it is incompatible instead.

Requires Android 12+ (`minSdk 31`).

### Quick start (your first 5 minutes)

1. Open PULSE — the Tune page shows your live clocks, temps, and draw.
2. Pick **AutoTDP** under Mode, set a target of **60**, and leave the bias on **Efficient**.
3. (Optional) Set the fan to **Custom** and turn on **Hold a temperature** at ~80 C.
4. Launch a game. PULSE tunes it automatically in the background.
5. Want every frame in a heavy title? Switch that game's bias to **Smooth**.

---

## Settings reference

<details>
<summary><b>AutoTDP settings</b></summary>

- **Enable AutoTDP** — turns the closed-loop controller on as the default for foreground games.
- **FPS target** — the rate to hold (options depend on the device's panel).
- **Bias** — Efficient / Balanced / Smooth (the power and responsiveness trade described above).
- **Aggressive park** — switches the prime cores off in games that don't need them, and back on when frames dip.
- **Per game** — give a game its own mode and target; it always wins over the global setting.

</details>

<details>
<summary><b>Fan settings</b></summary>

- **Fan mode** — Silent / Smart / Sport (stock vendor modes) or **Custom** (PULSE drives it).
- **Hold a temperature** — on = PI controller to a target temp; off = your own curve.
- **Target temp** — the temperature the PI controller holds.
- **Curve editor** — drag the points; Curve offset moves the whole curve; Auto-calibrate learns the fan's range.
- **Response** — how aggressively the fan ramps toward its goal.

</details>

<details>
<summary><b>Manual performance settings</b></summary>

- **Power tier** — AAA/Max, Balanced, Power Saving, Custom.
- **Power Target** — master slider scaling all clusters + GPU together (CPU-only mode optional).
- **Per-cluster CPU caps / GPU cap / floors / prime-boost limit** — fine-grained manual control.
- **Governor** — Performance / Balanced / Power Save, in Custom. Each preset sets its own.
- **Render scale / refresh rate** — display levers.

</details>

<details>
<summary><b>Overlay (OSD) settings</b></summary>

- **Enable overlay** — float the telemetry stats over games (needs Display-over-apps permission).
- **Layout, size and position** — Compact, Detailed or Full, each 60–100 %; six spots (top or bottom, left, centre or right). Compact keeps its own place, apart from Detailed and Full.
- **Move overlay** — in Settings, the Quick Access bar or PULSE's notification: drag the overlay anywhere or nudge it with the D-pad, then Done (A or B). Locked, it never takes your taps or controller.
- **Elements** — pick which readouts show (FPS, clocks, temps, draw, battery-remaining, session timer, etc.).
- The OSD shows over any game and hides automatically over PULSE itself, the home screen, and Android UI. If your home app runs games itself, like DroidDeck, it shows there too.

</details>

<details>
<summary><b>RGB, profiles and automation</b></summary>

- **RGB mode** — Off / Battery / Heat / Manual per-stick colour + brightness.
- **Saved setups** — save / edit / delete / import / export.
- **Automation** — reapply-on-boot, sleep-aware switching, Quick Settings tile behaviour.
- **Theme** — Signal / Crimson / Cyberpunk / Ronin / Ad Astra / Eclipse.

</details>

---

## How the no-root mechanism works

These devices ship a privileged system service (`PServerBinder`) in their stock firmware. PULSE obtains it via reflection and runs a short shell script through it as root — no Magisk, no granted root, nothing for you to unlock:

```sh
# CPU cluster - write the chosen frequency (kHz) to scaling_max_freq
chmod 666 /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq
echo 2745600 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq   # kHz
chmod 444 /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq

# GPU - cap by Adreno power-level index (0 = fastest), not by frequency.
# min_pwrlevel is widened to the slowest level first, or the kernel snaps the cap back.
chmod 666 /sys/class/kgsl/kgsl-3d0/min_pwrlevel
echo 13 > /sys/class/kgsl/kgsl-3d0/min_pwrlevel
chmod 444 /sys/class/kgsl/kgsl-3d0/min_pwrlevel
chmod 666 /sys/class/kgsl/kgsl-3d0/max_pwrlevel
echo 6 > /sys/class/kgsl/kgsl-3d0/max_pwrlevel                # power-level index (~660 MHz here)
chmod 444 /sys/class/kgsl/kgsl-3d0/max_pwrlevel
```

If `PServerBinder` is absent, the app degrades gracefully and reports the device as incompatible — it never asks for or requires granted root.

> **Unit note:** cpufreq nodes take a frequency in kHz; the kgsl cap takes a power-level index (0 = fastest), not a frequency. PULSE keeps every frequency in kHz internally and converts to the power-level index at the write boundary.

---

## FAQ and troubleshooting

<details>
<summary><b>PULSE says my device is incompatible.</b></summary>

Your firmware does not expose the `PServerBinder` service PULSE needs to write protected nodes without root. There is no workaround that does not involve rooting — and PULSE deliberately will not go there.

</details>

<details>
<summary><b>AutoTDP will not hold 60 fps in a heavy game.</b></summary>

If one CPU core is pegged and the chip is already at its frequency ceiling, that is a hardware wall — no tuner can pull more frames out of it. AutoTDP then gets as close to the target as it can. Try the **Smooth** mode if you want it to lean harder into frames at the cost of more heat and power, or pick a lower target the game can hold.

</details>

<details>
<summary><b>The fan is loud in a demanding game.</b></summary>

Under heavy load these chips genuinely run hot, and a hot chip needs airflow — physics. Use the **Custom** fan with **Hold a temperature** at a sensible target, and the **Efficient** bias, for the quietest result the thermals allow.

</details>

<details>
<summary><b>The OSD overlay is not showing.</b></summary>

Make sure **Display over other apps** and **Usage access** are both granted, and that the overlay is enabled in settings. The OSD intentionally hides over PULSE itself, the home screen (unless your home app runs games itself, like DroidDeck), and Android UI.

</details>

<details>
<summary><b>A PC game in DroidDeck runs past my frame target, or tears.</b></summary>

DroidDeck 0.7.11 ignores Android's per-app frame cap, so set the game's (or Steam's) own frame limit to your AutoTDP target. Tearing or dark flickering lines come from its zero-copy option: turn it off under Steam Settings, Display, Session Display.

</details>

<details>
<summary><b>The Duo Lite Plus uses more battery than the Thor when nothing is running.</b></summary>

That is mostly its screens. The Duo has two LCD screens, and their backlights use power even on a dark picture; the Thor's two are AMOLED. With PULSE open and both screens at full brightness, my Duo drew about 3.8 W and my Thor about 2.3 W. With both screens dimmed, the Duo dropped to about 1.6 W. PULSE and its fan control were about 0.2 W of that on either one. Turning the brightness down helps: with only the main screen at half, the Duo went from 3.9 W to 3.0 W in one test.

</details>

<details>
<summary><b>I'm uninstalling PULSE.</b></summary>

Set the render scale back to Native if you changed it, then turn PULSE off with the main switch. That hands the clocks, fan and lights back to your device. If you picked a refresh rate in PULSE, set it again in Android's display settings.

</details>

<details>
<summary><b>How do I report a problem?</b></summary>

Settings, Diagnostics & About, Share diagnostics. Crash reports are always in there; turn on Detailed logging first and reproduce the problem if it isn't a crash. Attach the file to an issue.

</details>

---

## Build from source

```bash
./gradlew testDebugUnitTest assembleDebug
```

Debug APK lands in `app/build/outputs/apk/debug/`. A signing config is picked up automatically from `ANDROID_KEYSTORE_*` environment variables or `local.properties` when present; without it, debug builds use the default debug key.

---

## Development and AI assistance

PULSE is developed with substantial help from an AI coding assistant (Anthropic's Claude). A large share of the source code, and most of this README and the project's documentation, were written with that assistance under the maintainer's direction and review. Every release is built, unit-tested, and checked on real hardware before it ships.

This is disclosed in the interest of transparency — if you're evaluating, contributing to, or forking PULSE, you should know how it is built.

---

## License and Attribution

Distributed under the **GNU General Public License v2.0** — see [LICENSE](LICENSE).

PULSE uses the no-root `PServer` technique pioneered by **ClusterTune**; full credits and third-party notices are in [NOTICE.md](NOTICE.md). Please keep this attribution intact in any fork or redistribution (the GPL requires it).

---

<div align="center">

*Built with care for the handheld community. If PULSE made your handheld quieter, cooler, or last longer, that is the whole point.*

</div>
