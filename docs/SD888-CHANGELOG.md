# Changes for the Snapdragon 888

## sd888-7 (24 December 2026)

Tested on virtual Android 13 and 14 phones, not on a real one yet. The lock screen is off until switched on.

- New: **lock screen** (Appearance > Lock screen). Over the phone's own lock, in landscape, when the power button turns the screen on.
  Opens with a swipe, the circle (tap or hold) or one controller button of your choice; each can be off, but one way by touch stays.
  The phone's PIN is only ever typed on Android's own page. A finger read by the power button skips the lock screen.
  It draws itself sideways and never turns the phone's screen: turned at the wrong moment, Android 13 can stop taking touches and keys.
- New: **qylock themes** for it (https://github.com/Darkkal44/qylock): the picture or video, font and colours of 44 themes, fetched
  from qylock's own page one at a time. Or your own picture, video or .zip. No theme files are in this repo.
- New: **Library > Apps**: every app on the phone, with search, favourites, app info, uninstall, hide and "Add to Games". L2 / R2
  switches between Games and Apps. In Deck, XMB and Classic a button at the top opens it.
- **Signing:** APKs now carry Win888lator's own key instead of only Android's public test key, with a hand-over (`keystore/win888lator.lineage`),
  so they install over older builds. After that, an APK with only the test key is refused.

Going back: older builds have only the test key, so they no longer install over this one without uninstalling (which deletes the app's data).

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
