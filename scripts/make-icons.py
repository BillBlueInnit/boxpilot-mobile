"""Renders the app icons that have to be images.

    python scripts/make-icons.py

The artwork is the desktop app's (crates/app/src/icon_art.rs): a white paper
plane on a blue-to-violet diagonal. Android draws it from the vectors in
android/app/src/main/res/drawable; this script makes the rest.

iOS (https://developer.apple.com/design/human-interface-guidelines/app-icons):
  - one 1024 px square, opaque, no rounded corners (the system applies the mask);
  - Dark: a coloured glyph on transparent, the system adds the backdrop;
  - Tinted: a grey glyph on transparent, the system applies the tint.
Google Play: a 512 px full-bleed square, Play applies the mask.
"""

import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PLANE = [(0.20, 0.50), (0.80, 0.22), (0.58, 0.80), (0.46, 0.57)]
# Between its centre of mass and the centre of the circle through its tips. The
# middle of its bounds looks off centre, most of all in a round icon.
VISUAL_CENTRE = (0.548, 0.468)
C0, C1 = (0x3B, 0x82, 0xF6), (0x8B, 0x5C, 0xF6)


def in_polygon(x, y, pts):
    inside = False
    j = len(pts) - 1
    for i in range(len(pts)):
        xi, yi = pts[i]
        xj, yj = pts[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def plane_at(scale, centre=None):
    """The plane scaled about its own centre, centred on the canvas."""
    xs = [p[0] for p in PLANE]
    ys = [p[1] for p in PLANE]
    cx, cy = centre or ((min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2)
    return [(0.5 + (x - cx) * scale, 0.5 + (y - cy) * scale) for x, y in PLANE]


def gradient(t):
    return [C0[c] + (C1[c] - C0[c]) * t for c in range(3)]


def render_png(size, plane, background, glyph, ss=2):
    """background: 'gradient' (opaque) or None (transparent).
    glyph: 'white', 'gradient', 'gray' or None (background only)."""
    opaque = background is not None
    xs = [p[0] for p in plane] if plane else [0]
    ys = [p[1] for p in plane] if plane else [0]
    x0, x1, y0, y1 = min(xs) * size - 1, max(xs) * size + 1, min(ys) * size - 1, max(ys) * size + 1
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            f = 0.0
            # Only pixels near the glyph need sampling.
            if glyph and x0 <= x <= x1 and y0 <= y <= y1:
                hits = 0
                for sy in range(ss):
                    for sx in range(ss):
                        if in_polygon((x + (sx + 0.5) / ss) / size, (y + (sy + 0.5) / ss) / size, plane):
                            hits += 1
                f = hits / (ss * ss)
            t = (x + y) / (2 * size)
            fg = {"white": [255, 255, 255], "gradient": gradient(t), "gray": [235, 235, 235], None: [0, 0, 0]}[glyph]
            if opaque:
                bg = gradient(t)
                row.extend(round(bg[c] + (fg[c] - bg[c]) * f) for c in range(3))
            else:
                row.extend(round(fg[c]) for c in range(3))
                row.append(round(255 * f))
        rows.append(bytes(row))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    color_type = 2 if opaque else 6
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, color_type, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(b"".join(rows), 9))
        + chunk(b"IEND", b"")
    )


def write(rel, content):
    path = os.path.join(ROOT, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(content)
    print("wrote", rel)


def main():
    # iOS shows the whole square; the plane spans 37 % of its width.
    icons = "ios/App/Assets.xcassets/AppIcon.appiconset"
    plane = plane_at(0.62)
    write(f"{icons}/icon.png", render_png(1024, plane, "gradient", "white"))
    write(f"{icons}/icon-dark.png", render_png(1024, plane, None, "gradient"))
    write(f"{icons}/icon-tinted.png", render_png(1024, plane, None, "gray"))
    # The same as an Android launcher shows: the plane spans 44 % of the width.
    write("shared/store/play-icon-512.png", render_png(512, plane_at(0.44 / 0.6, VISUAL_CENTRE), "gradient", "white"))


if __name__ == "__main__":
    main()
