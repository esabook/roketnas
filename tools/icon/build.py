"""Roketnas icon, from the owner's sketches (launcher.svg, statusbar.svg in this folder).

The launcher icon: layers in the sketch's 165-unit space (gradients, a sheen and rim light on
the body, pineapple skin, a glass porthole, a soft shadow) on a night-sky background, written as
Android vectors (adaptive icon: foreground, background, monochrome). The status bar icon and the
monochrome layer are the second sketch's silhouette.

    python3 tools/icon/build.py              # writes app/src/main/res/drawable/ic_launcher_*.xml, ic_stat.xml
    python3 tools/icon/build.py --preview D  # also D/p_squircle.svg, D/p_circle.svg
"""
import os
import sys
HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "..", "app", "src", "main", "res")
sys.path.insert(0, HERE)
from paths import load, points

L = load(os.path.join(HERE, "launcher.svg"))
SB = [d for d, _ in load(os.path.join(HERE, "statusbar.svg"))]
FIN_R, FIN_L, EXHAUST, CROWN, BODY, FLAME = [d for d, _ in L]
PX, PY, PRX, PRY = 89.73, 76.20, 12.36, 10.98  # porthole (the body's hole)

def ellipse(cx, cy, rx, ry):
    k = 0.5523
    return (f"M {cx-rx:.2f} {cy:.2f} C {cx-rx:.2f} {cy-ry*k:.2f} {cx-rx*k:.2f} {cy-ry:.2f} {cx:.2f} {cy-ry:.2f} "
            f"C {cx+rx*k:.2f} {cy-ry:.2f} {cx+rx:.2f} {cy-ry*k:.2f} {cx+rx:.2f} {cy:.2f} "
            f"C {cx+rx:.2f} {cy+ry*k:.2f} {cx+rx*k:.2f} {cy+ry:.2f} {cx:.2f} {cy+ry:.2f} "
            f"C {cx-rx*k:.2f} {cy+ry:.2f} {cx-rx:.2f} {cy+ry*k:.2f} {cx-rx:.2f} {cy:.2f} Z")

def lin(x1, y1, x2, y2, *stops): return ("lin", (x1, y1, x2, y2), stops)
def rad(cx, cy, r, *stops): return ("rad", (cx, cy, r), stops)

# Pineapple skin: crossing diagonal lines, clipped to the body.
hatch = []
for i in range(-12, 14):
    o = i * 11.0
    hatch.append(f"M {20+o:.1f} 20 L {150+o:.1f} 150")
    hatch.append(f"M {150+o:.1f} 20 L {20+o:.1f} 150")
HATCH = " ".join(hatch)

SIL = " ".join([FIN_R, FIN_L, EXHAUST, CROWN, BODY.split(" Z ")[0] + " Z", FLAME])

# (path, fill, extra) in paint order; extra: stroke, width, evenodd, clip, alpha, dx/dy
FG = [
    # soft shadow, down and right (light from the top left)
    dict(d=SIL, fill="#000000", alpha=0.10, dx=3, dy=5),
    dict(d=SIL, fill="#000000", alpha=0.10, dx=1.5, dy=2.5),
    # flame: hot at the nozzle, red at the tip; a pale core
    dict(d=EXHAUST, fill=rad(62, 128, 34, (0, "#FFE07A"), (0.55, "#FF9A3C"), (1, "#F2512A"))),
    dict(d=FLAME, fill=lin(60, 130, 50, 155, (0, "#FFFFFF"), (1, "#FFE6A8"))),
    # fins
    dict(d=FIN_L, fill=lin(50, 78, 26, 128, (0, "#FFB56B"), (1, "#E2561E"))),
    dict(d=FIN_R, fill=lin(112, 104, 96, 152, (0, "#FFB56B"), (1, "#E2561E"))),
    dict(d=FIN_L, fill="none", stroke=lin(50, 78, 30, 110, (0, "#FFFFFFB3"), (1, "#FFFFFF00")), width=1.6),
    dict(d=FIN_R, fill="none", stroke=lin(112, 104, 100, 130, (0, "#FFFFFFB3"), (1, "#FFFFFF00")), width=1.6),
    # crown: bright tips, deep base
    dict(d=CROWN, fill=lin(130, 8, 100, 52, (0, "#7BE36A"), (0.5, "#34A83A"), (1, "#14661C"))),
    dict(d=CROWN, fill="none", stroke=lin(110, 10, 125, 45, (0, "#FFFFFF99"), (1, "#FFFFFF00")), width=1.4),
    # body: warm gold, darker on the shade side (bevel)
    dict(d=BODY, evenodd=True, fill=lin(62, 50, 118, 112, (0, "#FFE680"), (0.45, "#FFC21F"), (1, "#E88A06"))),
    # pineapple skin
    dict(d=HATCH, fill="none", stroke="#B8650059", width=1.5, clip=BODY),
    # glass: a white sheen over the lit half
    dict(d=BODY, evenodd=True, fill=lin(58, 48, 92, 84, (0, "#FFFFFF8C"), (0.55, "#FFFFFF1A"), (1, "#FFFFFF00"))),
    # rim light along the lit edge, shade along the other
    dict(d=BODY, evenodd=True, fill="none", stroke=lin(60, 45, 100, 95, (0, "#FFFFFFE6"), (0.6, "#FFFFFF00"), (1, "#FFFFFF00")), width=2.2),
    dict(d=BODY, evenodd=True, fill="none", stroke=lin(85, 75, 125, 120, (0, "#9E450000"), (1, "#9E4500A6")), width=2.2),
    # porthole: metal ring, glass, shine
    dict(d=ellipse(PX, PY, PRX + 3.2, PRY + 3.2), fill=lin(PX - 12, PY - 12, PX + 12, PY + 12, (0, "#FFFFFF"), (0.5, "#D9DDE8"), (1, "#8A93A8"))),
    dict(d=ellipse(PX, PY, PRX, PRY), fill=rad(PX - 4, PY - 4, 16, (0, "#BFEAFF"), (0.5, "#3E8CF0"), (1, "#1B3FA8"))),
    dict(d=ellipse(PX - 3.6, PY - 3.6, 4.6, 3.0), fill="#FFFFFFCC"),
    dict(d=ellipse(PX + 5.2, PY + 4.6, 1.6, 1.3), fill="#FFFFFF80"),
]

STARS = [(24, 26, 1.3), (82, 18, 1.0), (90, 84, 1.3), (20, 74, 1.0), (40, 90, 0.8), (70, 30, 0.7)]
BG = [
    dict(d="M 0 0 L 108 0 L 108 108 L 0 108 Z", fill=lin(0, 0, 108, 108, (0, "#4C5DFF"), (0.55, "#2A2F9E"), (1, "#141640"))),
    dict(d="M 0 0 L 108 0 L 108 108 L 0 108 Z", fill=rad(58, 50, 46, (0, "#8C9BFF8C"), (1, "#8C9BFF00"))),
    dict(d=" ".join(ellipse(x, y, r, r) for x, y, r in STARS), fill="#FFFFFFB3"),
    # the glassy top: a broad soft highlight
    dict(d="M 0 0 L 108 0 L 108 108 L 0 108 Z", fill=lin(30, 0, 45, 60, (0, "#FFFFFF33"), (0.6, "#FFFFFF0A"), (1, "#FFFFFF00"))),
]

# 165 sketch units into the 108 dp adaptive canvas (safe zone: 66 dp circle in the middle).
S = 0.375
TX, TY = 54 - 86 * S, 54 - 81 * S

# ---------- SVG preview ----------
def svg_paint(p, gid, defs):
    if isinstance(p, str):
        if p == "none": return "none", ""
        c = p[:7]; a = int(p[7:9], 16) / 255 if len(p) == 9 else 1
        return c, f"{a:.3f}"
    kind, g, stops = p
    st = "".join(f'<stop offset="{o}" stop-color="{c[:7]}" stop-opacity="{(int(c[7:9],16)/255 if len(c)==9 else 1):.3f}"/>' for o, c in stops)
    if kind == "lin":
        defs.append(f'<linearGradient id="{gid}" gradientUnits="userSpaceOnUse" x1="{g[0]}" y1="{g[1]}" x2="{g[2]}" y2="{g[3]}">{st}</linearGradient>')
    else:
        defs.append(f'<radialGradient id="{gid}" gradientUnits="userSpaceOnUse" cx="{g[0]}" cy="{g[1]}" r="{g[2]}">{st}</radialGradient>')
    return f"url(#{gid})", ""

def svg_layers(layers, prefix, defs):
    out = []
    for i, l in enumerate(layers):
        f, fo = svg_paint(l["fill"], f"{prefix}f{i}", defs)
        attrs = f'd="{l["d"]}" fill="{f}"'
        if fo: attrs += f' fill-opacity="{fo}"'
        if l.get("evenodd"): attrs += ' fill-rule="evenodd"'
        if "stroke" in l:
            s, so = svg_paint(l["stroke"], f"{prefix}s{i}", defs)
            attrs += f' stroke="{s}" stroke-width="{l["width"]}" stroke-linejoin="round" stroke-linecap="round"'
            if so: attrs += f' stroke-opacity="{so}"'
        if "alpha" in l: attrs += f' opacity="{l["alpha"]}"'
        el = f"<path {attrs}/>"
        if "dx" in l: el = f'<g transform="translate({l["dx"]} {l["dy"]})">{el}</g>'
        if "clip" in l:
            defs.append(f'<clipPath id="{prefix}c{i}"><path d="{l["clip"]}"/></clipPath>')
            el = f'<g clip-path="url(#{prefix}c{i})">{el}</g>'
        out.append(el)
    return "".join(out)

def preview(path, mask):
    defs = []
    bg = svg_layers(BG, "b", defs)
    fg = svg_layers(FG, "g", defs)
    clip = {"squircle": '<rect x="18" y="18" width="72" height="72" rx="20"/>',
            "circle": '<circle cx="54" cy="54" r="36"/>'}[mask]
    # launchers show the middle 72 of 108
    open(path, "w").write(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="18 18 72 72">'
        f'<defs>{"".join(defs)}<clipPath id="m">{clip}</clipPath></defs>'
        f'<g clip-path="url(#m)">{bg}<g transform="translate({TX:.3f} {TY:.3f}) scale({S})">{fg}</g></g></svg>')

# ---------- Android VectorDrawable ----------
def vd_color(c):
    return "#" + (c[7:9] if len(c) == 9 else "FF") + c[1:7]

def vd_paint(attr, p):
    if isinstance(p, str):
        return (f' android:{attr}="{vd_color(p)}"' if p != "none" else ""), ""
    kind, g, stops = p
    items = "".join(f'<item android:offset="{o}" android:color="{vd_color(c)}"/>' for o, c in stops)
    if kind == "lin":
        grad = (f'<gradient android:type="linear" android:startX="{g[0]}" android:startY="{g[1]}" '
                f'android:endX="{g[2]}" android:endY="{g[3]}">{items}</gradient>')
    else:
        grad = f'<gradient android:type="radial" android:centerX="{g[0]}" android:centerY="{g[1]}" android:gradientRadius="{g[2]}">{items}</gradient>'
    return "", f'<aapt:attr name="android:{attr}">{grad}</aapt:attr>'

def vd_layers(layers, ind="        "):
    out = []
    for l in layers:
        a, inner = vd_paint("fillColor", l["fill"])
        attrs = f'android:pathData="{l["d"]}"' + a
        if l.get("evenodd"): attrs += ' android:fillType="evenOdd"'
        if "stroke" in l:
            sa, si = vd_paint("strokeColor", l["stroke"])
            attrs += sa + f' android:strokeWidth="{l["width"]}" android:strokeLineJoin="round" android:strokeLineCap="round"'
            inner += si
        if "alpha" in l: attrs += f' android:fillAlpha="{l["alpha"]}"'
        el = f"<path {attrs}>{inner}</path>" if inner else f"<path {attrs}/>"
        if "dx" in l: el = f'<group android:translateX="{l["dx"]}" android:translateY="{l["dy"]}">{el}</group>'
        if "clip" in l: el = f'<group><clip-path android:pathData="{l["clip"]}"/>{el}</group>'
        out.append(ind + el)
    return "\n".join(out)

HEAD = ('<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="108dp" android:height="108dp"\n'
        '    android:viewportWidth="108" android:viewportHeight="108">\n')

def write_vd(res):
    open(f"{res}/drawable/ic_launcher_fg.xml", "w").write(
        HEAD.replace("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
            "<!-- Launcher foreground: the pineapple rocket (owner's sketch, tools/icon/launcher.svg) with gradients,\n"
            "     a sheen and a rim light on the body, a glass porthole and a soft shadow. Built by tools/icon/build.py. -->\n")
        + f'    <group android:translateX="{TX:.3f}" android:translateY="{TY:.3f}" android:scaleX="{S}" android:scaleY="{S}">\n'
        + vd_layers(FG) + "\n    </group>\n</vector>\n")
    open(f"{res}/drawable/ic_launcher_bg.xml", "w").write(
        HEAD.replace("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
            "<!-- Launcher background: a night sky, blue to deep indigo, a glow behind the rocket, stars and a\n"
            "     glassy highlight along the top. Built by tools/icon/build.py. -->\n")
        + vd_layers(BG, "    ") + "\n</vector>\n")

def silhouette(size, box, bold=0.0):
    """The status bar sketch fitted into a size x size viewport, box units across, centred.
    [bold] (sketch units) fattens it: each outline (not the porthole) stroked in the same white."""
    pts = [p for d in SB for p in points(d)]
    xs, ys = [p[0] for p in pts], [p[1] for p in pts]
    s = box / (max(max(xs) - min(xs), max(ys) - min(ys)) + bold)
    tx = size / 2 - (min(xs) + max(xs)) / 2 * s
    ty = size / 2 - (min(ys) + max(ys)) / 2 * s
    out = []
    for d in SB:
        if bold:
            outline = d.split(" Z ")[0].rstrip(" Z") + " Z"
            out.append(f'        <path android:strokeColor="#FFFFFFFF" android:strokeWidth="{bold}" '
                       f'android:strokeLineJoin="round" android:pathData="{outline}"/>')
        out.append(f'        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{d}"/>')
    return (f'    <group android:translateX="{tx:.3f}" android:translateY="{ty:.3f}" android:scaleX="{s:.4f}" android:scaleY="{s:.4f}">\n'
            + "\n".join(out) + "\n    </group>\n")

STAT_BOX, STAT_BOLD = 25, 1.0

def stat_preview(path):
    """ic_stat as SVG, for a look at its size and weight (white on dark, at 24, 36 and 72 px)."""
    import re
    g = silhouette(24, STAT_BOX, STAT_BOLD)
    m = re.search(r'translateX="([^"]+)" android:translateY="([^"]+)" android:scaleX="([^"]+)"', g)
    body = "".join(
        f'<path d="{d}" fill="{"none" if "stroke" in a else "#fff"}" '
        + (f'stroke="#fff" stroke-width="{STAT_BOLD}" stroke-linejoin="round"' if "stroke" in a else 'fill-rule="evenodd"') + "/>"
        for a, d in re.findall(r'<path ([^>]*?)android:pathData="([^"]*)"', g))
    one = f'<g transform="translate({m.group(1)} {m.group(2)}) scale({m.group(3)})">{body}</g>'
    svgs = "".join(f'<svg width="{w}" height="{w}" viewBox="0 0 24 24" style="background:#333">{one}</svg>' for w in (24, 48, 200))
    open(path, "w").write(f'<html><body style="margin:0;background:#111;display:flex;gap:16px;padding:16px;align-items:center">{svgs}</body></html>')

def write_small():
    open(f"{RES}/drawable/ic_stat.xml", "w").write(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Status bar icon: the pineapple rocket's silhouette (owner's sketch, tools/icon/statusbar.svg), the\n"
        "     porthole cut out. White only; the system tints it. Built by tools/icon/build.py. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp" android:height="24dp"\n'
        '    android:viewportWidth="24" android:viewportHeight="24">\n'
        + silhouette(24, STAT_BOX, STAT_BOLD) + "</vector>\n")
    open(f"{RES}/drawable/ic_launcher_mono.xml", "w").write(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Themed icon (Android 13+): the status bar silhouette at the launcher rocket's size; the system\n"
        "     tints it. Built by tools/icon/build.py. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp" android:height="108dp"\n'
        '    android:viewportWidth="108" android:viewportHeight="108">\n'
        + silhouette(108, 154 * S) + "</vector>\n")

if __name__ == "__main__":
    write_vd(RES)
    write_small()
    if "--preview" in sys.argv:
        d = sys.argv[sys.argv.index("--preview") + 1]
        preview(f"{d}/p_squircle.svg", "squircle")
        preview(f"{d}/p_circle.svg", "circle")
        stat_preview(f"{d}/stat.html")
