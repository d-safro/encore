#!/usr/bin/env python3
"""Makes assets/fonts/Inter.ttf: Inter's Regular to Bold as one variable font (a weight axis, 400 to 700).

Four separate files (Inter-400/500/600/700.ttf, 1.3 MB together) hold nearly the same drawings four times. Inter's
Medium and SemiBold are drawn by blending Regular and Bold, so one file with those two and the difference between
them gives all four weights (0.46 MB). Flutter sets the weight axis from a text style's fontWeight by itself.

    pip install fonttools
    tools/fonts/make-variable.py Inter-400.ttf Inter-700.ttf assets/fonts/Inter.ttf [Inter-500.ttf Inter-600.ttf]

The two inputs are Inter's static Regular and Bold (https://github.com/rsms/inter/releases, or this repository's
history before Inter.ttf). With the Medium and SemiBold files given too, each is compared with what the variable
font draws at its weight, and the script fails if any point or width is more than 2 units (of 2048) away.
Encore Desktop ships the same file (copy it there).
"""
import os
import sys

from fontTools import varLib
from fontTools.designspaceLib import AxisDescriptor, DesignSpaceDocument, SourceDescriptor
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont


def build(regular, bold, out):
    ds = DesignSpaceDocument()
    axis = AxisDescriptor()
    axis.name, axis.tag, axis.minimum, axis.default, axis.maximum = "Weight", "wght", 400, 400, 700
    ds.addAxis(axis)
    for path, weight in ((regular, 400), (bold, 700)):
        src = SourceDescriptor()
        src.path, src.location, src.familyName = os.path.abspath(path), {"Weight": weight}, "Inter"
        ds.addSource(src)
    font, _, _ = varLib.build(ds, optimize=True)
    font["post"].formatType = 3.0  # no glyph names: nothing reads them in an app
    font.save(out)


def check(out, static, weight):
    made = instantiateVariableFont(TTFont(out), {"wght": weight})
    want = TTFont(static)
    worst = 0.0
    for a, b in zip(want.getGlyphOrder(), made.getGlyphOrder()):
        ga, gb = want["glyf"][a], made["glyf"][b]
        if ga.numberOfContours > 0:
            assert len(ga.coordinates) == len(gb.coordinates), f"{a}: different outlines at {weight}"
            for (x1, y1), (x2, y2) in zip(ga.coordinates, gb.coordinates):
                worst = max(worst, abs(x1 - x2), abs(y1 - y2))
        worst = max(worst, abs(want["hmtx"][a][0] - made["hmtx"][b][0]))
    print(f"weight {weight}: at most {worst:.2f} units from {os.path.basename(static)}")
    assert worst <= 2, f"weight {weight} is not the static font's"


if __name__ == "__main__":
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    build(sys.argv[1], sys.argv[2], sys.argv[3])
    check(sys.argv[3], sys.argv[1], 400)
    check(sys.argv[3], sys.argv[2], 700)
    for path, weight in zip(sys.argv[4:], (500, 600)):
        check(sys.argv[3], path, weight)
    print(f"{sys.argv[3]}: {os.path.getsize(sys.argv[3])} bytes")
