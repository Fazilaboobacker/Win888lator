# Snapdragon 888: audit and roadmap

State of 24 December 2026, build `sd888-6`. **Measured** means a log from an Xperia 1 III. **Model** means a simulation or a PC.
**Source** means read in code. Nothing in this file is a promise of more FPS: builds 4, 5 and 6 have not run on the phone yet.

## What limits the phone

| | Limit | Evidence |
|---|---|---|
| 1 | **Heat.** The phone can lose about 5 to 6 W. 20 real FPS in a heavy DirectX 11 game took 5.3 W on CPU4-7 and 6.4 W on all eight cores. | Measured |
| 2 | **Losing CPU6.** The phone takes the X1 away, then CPU6. With two fast cores left, 20 FPS becomes 15 to 17, and a higher clock does not bring it back. | Measured |
| 3 | **Translation.** The game's own translated code is nearly all of the CPU load (2.5 to 2.8 cores). Wine's helpers take about 0.1. | Measured |
| 4 | **Threads that wait at full load.** On Linux 5.4 one of them can take a third of two cores from the others. | Model |
| 5 | **GPU driver on DXVK 1.x.** Hidden-pixel skipping was off by mistake. | Source, PC |

## What was looked at

| Area | Found | Result |
|---|---|---|
| CPU affinity | *Prefer big cores* picks CPU4-7, which matches the measurement. The whole game moves as one, so with two fast cores left every small thread competes with the heavy ones | Smart cores |
| Thread priority | *Thread Priority Boost* raises every thread of the game by the same amount, once, 5 s after the start. Threads of the game gain nothing over each other | Left as it is. Placement does the job |
| Heat limit | Followed `xo-therm`, which read 52.8 to 54.7 °C at the same cut. The phone follows another sensor | The phone's own cut point |
| Temperature Watchdog | Watches the chip (85 °C and up) and undoes root tweaks and the GPU lock. Not a double of the heat limit, which works at 52 °C of the board | Kept |
| Sustained Performance Mode | Android's switch. The hint behind it has no settings on this chip, so expect nothing | Kept, no effect here |
| Game thread hints | Snapdragon 8 Elite only. It raises clocks, which costs heat | Kept off here |
| Lock GPU to max clock | Works without root. Costs heat | Kept. GPU saver stays out while it is on |
| FPS limiter | Holds back the game's buffers, sleeps in between (since `sd888-4`) | Fine |
| Performance dashboard, readouts | Averages over half a second. Single slow frames did not show in the log | Frame times in the log |
| FEX | The fastest preset with full x87 has no memory ordering left to remove. The code cache is on for each game | Nothing to gain in the settings |
| Box64 | Only used in x86-64 containers. 0.4.5, presets go up to *Extreme*. Weaker barriers can corrupt games | Nothing changed. See below |
| DXVK, VKD3D-Proton | DXVK 1.5.5 and 1.10.3 lose hidden-pixel skipping on the bundled Turnip. DXVK 2.x does not, for about 10% more CPU in DXVK and the driver (PC). DXVK 3.x does not start on Adreno 6xx | Use the 1.5.5-sd888 package |
| Turnip | Newer versions cost the same CPU and make nearly the same shaders (PC). Newer is not faster here | Keep the bundled one |
| Qualcomm's own driver | Not compared | Open |
| Present modes, frame generation, X server | Reviewed in `sd888-4`, bugs fixed there | Fine |
| Shader caches | On for each game, 1 GB. *Prepare shaders* is there | Fine |
| Root features | Off without root, untouched | Kept |

Not read: game stores, downloads, most menus, the Linux and Steam parts. They do not run during a game.

**Box64 or FEX?** In an Arm64EC container Wine and the graphics driver calls run as native Arm code and only the game is
translated (by FEX). In an x86-64 container Box64 translates Wine as well. So FEX is the first choice for 64-bit games, and
Box64 for a game that does not start or breaks there. This follows from how they are built; it was not measured game by game.

## The five changes in `sd888-6`

| | Change | Why it is on the list | Files | What to expect | What can go wrong | Way back |
|---|---|---|---|---|---|---|
| 1 | **Smart cores** | Limit 2: every FPS lost there is lost to waiting | `ThreadPlacer`, `ThreadControl`, `thread_place.c`, `Sd888Session` | More FPS only while cores are missing. Model with two fast cores: 17.2 to 20.0. Not measured | A light thread that others wait for is slower on a small core | Switch *Smart cores* |
| 2 | **The phone's own cut point** | Limits 1 and 2: the old sensor read anything within 1.9 °C at the same cut | `ThermalRules`, `CutPoint`, `PhoneSensors` | The limit can stay closer to the cut without crossing it | The phone may not let the app read the sensor; then it works as before | Switch in *Heat FPS limit* |
| 3 | **Frame times and Compare** | Nothing could be judged: days differ by more than 1 W | `FrameTimes`, `AbTest`, `Sd888Log` | No FPS. It decides about all the others | Needs 24 minutes in one place of the game | Not used unless started |
| 4 | **Profiles, learned heat budget** | Limit 1 differs by day, cooler and game | `Profiles`, `HeatBudget`, `HeatHold`, `Sd888Settings` | Fewer cuts for about 2% lower average. Model: 0.8 to 3 cuts an hour become 0 to 1.1 | A wrong estimate holds the limit too low until it is corrected | *Learn from play* off, profile *Own* |
| 5 | **GPU saver** | Limit 1: the only GPU clock control without root that saves power | `GpuSaver`, `kgsl_saver.c` | Less power only in games that leave the GPU half idle. Not known how much | The game may stutter for up to 4 s before it lets go | Switch *GPU saver* |

All of them are off until switched on. Other phones: the code asks for core speeds, sensors and rules instead of the phone's
name. Where something is missing the part stays out and says so in the menu.

## What was asked and is not possible, or not done

- **Changing the game's resolution while it runs.** The game picks it at its start. What can change live is the size frame
  generation works at. For less GPU work choose a lower resolution and start the game again.
- **Setting the number of translation threads.** FEX and Box64 translate on the game's own threads. The number that matters
  is how many cores the game sees: *Sync CPU topology*.
- **Reading GPU clock and load** may need the app's own reader on phones that hide them; it costs about 1% of a small core and
  only runs for *Auto*, *GPU saver* and *Compare*.
- **Phone benchmarks.** They need the phone. See [SD888-BENCHMARK.md](SD888-BENCHMARK.md).

## Next, in this order

1. Phone run with *Balanced* and the log on. It answers: which sensor and rule set, which threads, GPU clock and load.
2. *Compare* for smart cores, then for the GPU saver. Keep only what is clear.
3. CPU4 to CPU6 only with *Sync CPU topology*: the X1 never runs and the game starts fewer threads.
4. 960x540 against 1280x720, one session each, judged by watts at the same real FPS.
5. Native Arm DXVK 1.5.5-sd888 against the x64 one.
6. Memory compression for typeless colour targets in DXVK (needs a fallback).
7. A faster `rcpps`/`rsqrtps` in FEX, if the game uses them. Needs an own FEX build.
8. Qualcomm's Vulkan driver, if it runs the game at all.
