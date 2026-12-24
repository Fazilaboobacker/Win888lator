# Measuring on the phone

One rule: **don't compare two days.** The heat the phone can lose changed from 4.7 to 6 W between sessions, more than most
options change. Use *Compare*, which switches within one session, wherever it can.

## Before each run

- Unplugged, battery above 40%, screen brightness fixed, 60 Hz, the same apps closed.
- Cooler on the upper back near the cameras, or off, but the same for the whole run.
- The same saved place in the game. Stand still or run the same circle.

## 1. First look (20 minutes)

Profile *Balanced*, play. Then open the log (`Download/Win888lator/core_log_*.csv`):

- The `# heat_rules` and `# cut` lines at the top: does the phone show its rules, and which sensor is followed?
- `event`: "cut at ..." lists every sensor at the moment CPU6 went away.
- `event`: "threads: ..." names the busiest threads. `heavy_wait` shows how long they wait for a core.
- `gpu_mhz` and `gpu_busy`: below about 220 MHz of work (clock times load) the GPU saver has a chance.

## 2. Compare one option (24 minutes, or 56 for half an hour on each side)

FPS limit on. In-game menu > Snapdragon 888 > Compare > pick one > Start, and stay in the same place. Changing any setting
stops it. The result says "no clear difference" when the change is within chance. Order: smart cores, GPU saver, core turns.

Smart cores only act while cores are missing. To test them without waiting for heat, pick only CPU4 and CPU5 under *Cores the
game may use*: that is what the phone leaves when it is hot.

## 3. Things that need a restart

Drivers, DXVK versions, FEX presets, resolution, *Sync CPU topology*. One change at a time, at least 25 minutes each, in the
order A B B A on one day, 15 minutes of rest in between. Compare these columns over the last 20 minutes:

| Question | Columns |
|---|---|
| Average FPS | `real_fps` |
| Even or not | `frame_p95_ms`, `frame_max_ms`, `hitches` |
| Cost | `watts` at the same `real_fps`, better: `real_fps` / `watts` |
| Protection | share of lines with 6 in `phone_switched_off`, `fast_max_mhz` |
| Heat | `scaled_c` (52.8 = the cut), `heat_budget_w` |

"1% low" needs many frames: *Compare* works it out for each side, the log has the parts for each 2 seconds.

## What not to trust

- FPS on screen with frame generation on. Use the real FPS.
- The first 5 minutes: the phone's body still soaks up heat.
- Watts while charging. The log marks it and *Compare* leaves it out.
