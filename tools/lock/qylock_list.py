#!/usr/bin/env python3
"""Writes app/src/main/assets/lock/qylock.json: which files of each qylock theme the lock screen needs, and where its
clock sits and in which colours (read from the themes' QML by eye). Usage: qylock_list.py <qylock clone> <out.json>.
The app downloads the files from qylock's own GitHub at the commit named here; none of them are in this repo."""
import json, os, subprocess, sys

src, out = sys.argv[1], sys.argv[2]
commit = subprocess.check_output(["git", "-C", src, "rev-parse", "HEAD"], text=True).strip()
VID = "bg.mp4"; PIX = "font/PixelifySans-Bold.ttf"; ORB = "font/Orbitron-VariableFont_wght.ttf"; ITIM = "font/Itim-Regular.ttf"; OUT = "font/Outfit-Black.ttf"
# id: name, backgrounds, font, place, clock style, clock colour, second colour, clock size on a 1080-line screen, capitals, plain colour
T = {
 "Genshin": ("Genshin", ["dawn.mp4", "day.mp4", "dusk.mp4", "night.mp4"], None, "TR", "line", "#ece5d8", "#d3bc8e", 84, 1, "#101a34"),
 "R1999_1": ("Reverse 1999 · 1", [VID], "font/Cinzel-Bold.ttf", "TR", "space", "#fdfaf2", "#c9a063", 100, 1, "#2c2620"),
 "R1999_2": ("Reverse 1999 · 2", [VID], "font/Cinzel-Bold.ttf", "TL", "line", "#fdfaf2", "#c9a063", 84, 1, "#1d1712"),
 "bioshock-infinite": ("BioShock Infinite", ["assets/street.jpg"], None, "BC", "line", "#ffffff", "#f0dcb0", 84, 1, "#86522a"),
 "clockwork/neo-orbital": ("Clockwork · Neo orbital", ["bg.png"], OUT, "CL", "stack", "#231c1a", "#6a5a54", 150, 1, "#ffe3cf"),
 "clockwork/orbital": ("Clockwork · Orbital", [], OUT, "CL", "orbit", "#ffffff", "#666666", 150, 1, "#000000"),
 "clockwork/tape": ("Clockwork · Tape", [], OUT, "CL", "space", "#e8dcc8", "#d4a44c", 150, 1, "#060504"),
 "dog-samurai": ("Dog samurai", [VID], ORB, "TL", "line", "#f8f1e5", "#ffb7c5", 84, 1, "#1c2018"),
 "enfield": ("Enfield", [VID], ORB, "TL", "line", "#e8eef2", "#d4849e", 80, 1, "#1a1f2e"),
 "field": ("Field", ["bg.png"], ORB, "TL", "line", "#f0ede8", "#d8eef8", 96, 1, "#28455a"),
 "forest": ("Forest", [VID], "font/Figtree-Bold.ttf", "TL", "line", "#ffffff", "#d3eaad", 84, 1, "#0f1c12"),
 "girl-coffee": ("Girl with coffee", ["bg.png"], ITIM, "CL", "line", "#324746", "#c17d91", 110, 0, "#8cc4bf"),
 "girl-pillow": ("Girl with pillow", ["bg.png"], ITIM, "TC", "line", "#4a4e69", "#8a8eaf", 100, 0, "#d9dbe6"),
 "last-of-us": ("The Last of Us", [VID], OUT, "TL", "line", "#fffdf5", "#f7c594", 96, 1, "#2a1c10"),
 "man-bicycle": ("Man on a bicycle", ["bg.png"], ITIM, "TL", "line", "#ffffff", "#e9a820", 108, 0, "#2a8c93"),
 "material-you": ("Material You", ["bg.png"], "font/GoogleSans-VariableFont_GRAD,opsz,wght.ttf", "CL", "stack", "#173d2a", "#3d5c48", 170, 1, "#f3e9c5"),
 "material-you-dark": ("Material You · Dark", ["bg.png"], "font/GoogleSans-VariableFont_GRAD,opsz,wght.ttf", "CL", "stack", "#e4e1ec", "#a9a6b6", 170, 1, "#16151c"),
 "minecraft": ("Minecraft", ["background.png"], None, "TC", "line", "#ffffff", "#ffff55", 110, 0, "#2b1f16"),
 "nier-automata": ("NieR Automata", ["bg.png"], None, "TC", "line", "#2a2820", "#706c58", 96, 1, "#c0bc9e"),
 "ninesols": ("Nine Sols", ["bg.png"], "font/DejaVuSans.ttf", "TL", "line", "#dfd59c", "#dfd59c", 96, 0, "#14202c"),
 "ninja_gaiden": ("Ninja Gaiden", ["bg.png"], "font/Tektur-VariableFont_wdth,wght.ttf", "TR", "line", "#ffffff", "#cc0020", 84, 1, "#0d0003"),
 "nothing": ("Nothing", [], "font/NDot55.otf", "C", "stack", "#ffffff", "#d71921", 190, 1, "#0c0c0c"),
 "osu": ("osu!", ["background/A Glow.jpg"], "font/Torus Regular.otf", "TR", "line", "#ffffff", "#ff66aa", 72, 1, "#160a24"),
 "osumania": ("osu!mania", ["background/B Glow.jpg"], None, "TR", "line", "#ffffff", "#b3ff66", 72, 1, "#08100a"),
 "paper-mario": ("Paper Mario", ["assets/loop.jpg"], None, "BL", "line", "#ffffff", "#ffe08a", 90, 0, "#4aa3e0"),
 "pixel-coffee": ("Pixel · Coffee", [VID], PIX, "BL", "line", "#ffffff", "#d2976b", 84, 1, "#1b1420"),
 "pixel-cyberpunk": ("Pixel · Cyberpunk", [VID], PIX, "TL", "line", "#ffffff", "#5ce5e6", 84, 1, "#0b151f"),
 "pixel-dusk-city": ("Pixel · Dusk city", [VID], PIX, "TL", "line", "#f0ece4", "#e8803c", 90, 1, "#1a100c"),
 "pixel-emerald": ("Pixel · Emerald", [VID], PIX, "TL", "line", "#ffffff", "#c0f0d8", 84, 1, "#4a9a80"),
 "pixel-hollowknight": ("Pixel · Hollow Knight", [VID], PIX, "BC", "line", "#ffffff", "#8498ab", 72, 1, "#060606"),
 "pixel-munchlax": ("Pixel · Munchlax", [VID], PIX, "TR", "line", "#fcf8eb", "#ffffff", 96, 1, "#4a9ce0"),
 "pixel-night-city": ("Pixel · Night city", [VID], PIX, "TL", "bar", "#ffffff", "#50c8d8", 100, 1, "#141020"),
 "pixel-rainyroom": ("Pixel · Rainy room", [VID], PIX, "CL", "line", "#ffffff", "#e6bb5c", 100, 1, "#070d1c"),
 "pixel-sakura": ("Pixel · Sakura", [VID], PIX, "TL", "line", "#32354c", "#df7a8c", 90, 1, "#eef0f4"),
 "pixel-skyscrapers": ("Pixel · Skyscrapers", [VID], PIX, "TL", "line", "#fae8d0", "#ffd0a8", 84, 1, "#d07880"),
 "pixel-waterfall": ("Pixel · Waterfall", [VID], PIX, "BL", "line", "#ffffff", "#b2f0f4", 96, 1, "#12303a"),
 "skyrim": ("Skyrim", [], "font/futura-condensed-light.otf", "C", "line", "#fbfbfb", "#9a9a9a", 150, 1, "#000000"),
 "star-rail": ("Star Rail", [VID], None, "TL", "line", "#eef2f8", "#c8a96e", 84, 0, "#080d18"),
 "sword": ("Sword", [VID], "font/The Last Shuriken.ttf", "TL", "line", "#ffffff", "#6090b8", 88, 1, "#0a0f18"),
 "terraria": ("Terraria", ["ter1.png"], None, "TC", "line", "#ffffff", "#ffe34d", 110, 0, "#3c8cc8"),
 "windows_7": ("Windows 7", ["background.png"], None, "BL", "line", "#ffffff", "#ffffff", 150, 0, "#1a74c0"),
 "winter": ("Winter", [VID], ORB, "TC", "line", "#ffffff", "#cde4ef", 170, 1, "#5a6468"),
 "women-umbrella": ("Women with umbrella", ["bg.png"], ITIM, "TL", "line", "#4b4b4b", "#8b6b70", 100, 0, "#ece8e2"),
 "wuwa": ("Wuthering Waves", [VID], ORB, "TL", "line", "#eaf0f6", "#9ecfdf", 84, 1, "#1a2030"),
}
found = sorted(os.path.relpath(d, src + "/themes") for d, _, f in os.walk(src + "/themes") if "theme.conf" in f)
assert found == sorted(T), set(found) ^ set(T)
items = []
for i, (name, bg, font, place, style, c1, c2, size, caps, plain) in sorted(T.items(), key=lambda t: t[1][0].lower()):
    files = bg + ([font] if font else [])
    n = sum(os.path.getsize(f"{src}/themes/{i}/{f}") for f in files)
    items.append(dict(id=i, name=name, bg=bg, font=font or "", place=place, style=style, clock=c1, second=c2, size=size, caps=bool(caps), plain=plain, bytes=n))
with open(out, "w") as f:
    f.write('{"repo":"Darkkal44/qylock","commit":"%s","themes":[\n' % commit + ",\n".join(json.dumps(x, ensure_ascii=False, separators=(",", ":")) for x in items) + "\n]}\n")
print(len(items), "themes,", sum(1 for x in items if x["bg"]), "with a background,", round(sum(x["bytes"] for x in items) / 1e6), "MB")
