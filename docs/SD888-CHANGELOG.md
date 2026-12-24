# Changes for the Snapdragon 888

## sd888-6 (24 December 2026)

Not run on a phone yet. Everything new is off until switched on.

- New: **profiles** Balanced, GPU, CPU, Long play and Auto. A game can keep its own set. They replace *Recommended settings*.
- New: **smart cores**. Light threads leave the fast cores while the heavy ones wait.
- New: **the phone's own cut point**. Reads the phone's heat rules, finds the sensor they follow, learns from cuts.
- New: **heat budget** and *Learn from play*. The held FPS limit knows what each frame rate costs and what today allows.
- New: **GPU saver**. The lowest GPU clock without root while it is enough.
- New: **Compare**. One option on and off within a session, with the range chance alone would give.
- Log: frame times, heat sensors, thread load and waiting, GPU load, heat budget, profile. New columns come before `event`.
- Cores: with smart cores on, the game keeps to the fast cores even when all eight are allowed (20 FPS took 5.3 W there and
  6.4 W on all eight).
- CI: the native code runs against a model of the phone's kernel before the build, and the unit tests after it.

Going back: profile *Own* and the switches off gives the behaviour of `sd888-5`. An older APK installs over this one, since both
have the same version code and key.

## sd888-5 (23 December 2026)

`WINE_FAST_YIELD` on, busiest threads in the log, home screen, Playnite themes.

## sd888-4 (22 December 2026)

Heat limit that holds one temperature, even frames, ten fixes in the limiter, renderer, X server and readouts.

## sd888-3 (17 December 2026)

Core turns, heat FPS limit, WFG limits and picture size, the log.
