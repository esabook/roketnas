#!/usr/bin/env python3
"""Draws docs/assets/results-{en,id}-{light,dark}.svg, the test results in the READMEs.

The bars are revealed in real time: one second of animation is one second of ping. The part that
has not been reached yet stays visible but faint, so every frame shows the whole result, and with
reduced motion the picture is still. Numbers: keep them equal to the tables in the READMEs.

    python3 tools/results_svg.py
"""
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "docs/assets"
W, X0, X1 = 720, 176, 610
HOLD, END = 2.0, 4.0  # seconds with the finished picture before and after the sweep

THEMES = {
    "light": dict(bg="#ffffff", edge="#d8dce2", ink="#191919", dim="#5f6670", grid="#e6e8ec",
                  off="#eb6834", on="#2a78d6"),
    "dark": dict(bg="#191919", edge="#383838", ink="#efefef", dim="#a3a3a3", grid="#333333",
                 off="#d95926", on="#3987e5"),
}

# (link, load, ping without in ms, ping with in ms, speed kept)
PHONE = [(None, "down", 7900, 302, ("186–227", 256)), (None, "up", 14000, 374, ("100–112", 128))]
EMULATOR = [
    ("256 kbit", "down", 2118, 98, "88%"), ("256 kbit", "up", 4243, 221, "98%"),
    ("256 kbit", "four", 2116, 210, "81%"),
    ("3G", "down", 540, 76, None), ("3G", "up", 1412, 60, None), ("3G", "four", 2164, 107, None),
    ("lte", "down", 135, 48, None), ("lte", "up", 540, 34, None), ("lte", "four", 537, 88, None),
    ("EDGE", "up", 3939, 249, None),
]
GROWTH = [(3, 1.3), (21, 6.5), (74, 24)]  # (seconds into the download, ping in seconds)

TEXT = {
    "en": dict(
        title="How long a ping waits while another app is busy",
        sub="Bars fill in real time: watch how long each answer takes.",
        off="Without Roketnas", on="With Roketnas",
        phone="Phone, 256 kbit down / 128 kbit up", emu="Emulator, four kinds of link",
        median="median ping", down="Download", up="Upload", four="4 connections", lte="Weak LTE",
        kept="speed kept: {}", of="{} of {} kbit", s="s", ms="ms", dec=".", tho=",",
        grow="Phone, one download kept running", growsub="ping, by seconds since the download started",
        flat="220–330 ms throughout"),
    "id": dict(
        title="Lama ping menunggu saat aplikasi lain sibuk",
        sub="Batang terisi dalam waktu nyata: lihat lama tiap jawaban tiba.",
        off="Tanpa Roketnas", on="Dengan Roketnas",
        phone="HP, 256 kbit unduh / 128 kbit unggah", emu="Emulator, empat jenis jaringan",
        median="median ping", down="Unduh", up="Unggah", four="4 koneksi", lte="LTE lemah",
        kept="laju tetap: {}", of="{} dari {} kbit", s="dtk", ms="ms", dec=",", tho=".",
        grow="HP, satu unduhan terus berjalan", growsub="ping, menurut detik sejak unduhan dimulai",
        flat="tetap 220–330 ms"),
}


def draw(lang, theme):
    t, c, o = TEXT[lang], THEMES[theme], []

    def text(x, y, s, size=14, fill="ink", weight=400, anchor="start"):
        o.append(f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" fill="{c[fill]}" '
                 f'font-weight="{weight}" text-anchor="{anchor}">{s}</text>')

    def rect(x, y, w, h, fill, extra=""):
        o.append(f'<rect x="{x:.1f}" y="{y:.1f}" width="{w:.1f}" height="{h:.1f}" fill="{fill}" {extra}/>')

    def line(x1, y1, x2, y2, stroke, width=1, extra=""):
        o.append(f'<line x1="{x1:.1f}" y1="{y1:.1f}" x2="{x2:.1f}" y2="{y2:.1f}" stroke="{stroke}" '
                 f'stroke-width="{width}" {extra}/>')

    def ping(ms):
        if ms >= 5000:
            return f'{ms / 1000:g}'.replace(".", t["dec"]) + " " + t["s"]
        return f"{ms:,}".replace(",", t["tho"]) + " " + t["ms"]

    def bar(y, w, colour):
        """Square at the baseline, rounded at the value."""
        r = min(4, w / 2)
        o.append(f'<path d="M{X0} {y}h{w - r:.1f}a{r:.1f} {r:.1f} 0 0 1 {r:.1f} {r:.1f}v{10 - 2 * r:.1f}'
                 f'a{r:.1f} {r:.1f} 0 0 1 -{r:.1f} {r:.1f}h-{w - r:.1f}z" fill="{colour}"/>')

    def panel(y, head, rows, seconds, ticks, cls):
        text(24, y, head, 15, weight=600)
        text(W - 24, y, t["median"], 13, "dim", anchor="end")
        top, y, px = y + 14, y + 26, (X1 - X0) / seconds
        link, labels, marks = None, [], []
        for r in rows:
            if r[0] and link and r[0] != link:
                y += 12
            labels.append((y, r, r[0] != link))
            link = r[0]
            y += 38 if r[4] else 32
        bottom = y
        for s in ticks:
            line(X0 + s * px, top, X0 + s * px, bottom, c["grid"])
            text(X0 + s * px, bottom + 17, f'{s} {t["s"]}', 12, "dim", anchor="middle")
        for y, r, _ in labels:
            bar(y, r[2] / 1000 * px, c["off"])
            bar(y + 12, r[3] / 1000 * px, c["on"])
        rect(X0, top, X1 - X0 + 2, bottom - top, c["bg"], f'class="veil {cls}"')
        line(X0, top, X0, bottom, c["dim"], 1.5, f'class="head {cls}"')
        for y, r, first in labels:
            if first and r[0]:
                text(24, y + 15, t.get(r[0], r[0]), 13, "ink", 600)
            text(X0 - 12, y + 15, t[r[1]], 13 if r[0] else 14, anchor="end")
            if r[4]:
                kept = r[4] if isinstance(r[4], str) else t["of"].format(*r[4])
                extra = f' · {t["kept"].format(kept)}'
            else:
                extra = ""
            text(X0 + r[2] / 1000 * px + 7, y + 9.5, ping(r[2]), 12.5, weight=600)
            o.append(f'<text x="{X0 + r[3] / 1000 * px + 7:.1f}" y="{y + 22.5}" font-size="12.5" '
                     f'fill="{c["ink"]}" font-weight="600">{ping(r[3])}'
                     f'<tspan fill="{c["dim"]}" font-weight="400">{extra}</tspan></text>')
        return bottom + 17

    text(24, 38, t["title"], 20, weight=700)
    text(24, 60, t["sub"], 14, "dim")
    x = 24
    for k in ("off", "on"):
        rect(x, 77, 12, 12, c[k], 'rx="3"')
        text(x + 19, 88, t[k], 14)
        x += 170
    y = panel(126, t["phone"], PHONE, 14, (0, 2, 4, 6, 8, 10, 12, 14), "a")
    y = panel(y + 42, t["emu"], EMULATOR, 4.5, (0, 1, 2, 3, 4), "b")

    # Ping over a long download: measured points only, joined by straight lines.
    y += 42
    text(24, y, t["grow"], 15, weight=600)
    text(24, y + 19, t["growsub"], 13, "dim")
    top, bottom, left, right = y + 40, y + 170, 64, 640
    px, py = (right - left) / 80, (bottom - top) / 25
    for s in (0, 10, 20):
        line(left, bottom - s * py, right, bottom - s * py, c["grid"])
        text(left - 8, bottom - s * py + 4, f'{s} {t["s"]}', 12, "dim", anchor="end")
    for s in (0, 20, 40, 60, 80):
        text(left + s * px, bottom + 18, f'{s} {t["s"]}', 12, "dim", anchor="middle")
    pts = [(left + a * px, bottom - b * py) for a, b in GROWTH]
    o.append(f'<polyline points="{" ".join(f"{a:.1f},{b:.1f}" for a, b in pts)}" fill="none" '
             f'stroke="{c["off"]}" stroke-width="2"/>')
    line(pts[0][0], bottom - .275 * py, pts[-1][0], bottom - .275 * py, c["on"], 3)
    for (a, b), (_, v) in zip(pts, GROWTH):
        o.append(f'<circle cx="{a:.1f}" cy="{b:.1f}" r="5" fill="{c["off"]}" stroke="{c["bg"]}" stroke-width="2"/>')
        text(a - 2, b - 11, f"{v:g}".replace(".", t["dec"]) + " " + t["s"], 12.5, weight=600, anchor="middle")
    text(pts[-1][0], bottom - 11, t["flat"], 12.5, weight=600, anchor="end")
    h = bottom + 38

    cycle = HOLD + 14 + END
    css = [f"text{{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Noto Sans',sans-serif;"
           f"paint-order:stroke;stroke:{c['bg']};stroke-width:3px;stroke-linejoin:round}}"
           f".veil{{opacity:.72;transform:scaleX(0);transform-box:fill-box;transform-origin:100% 50%}}"
           f".head{{opacity:0}}@media (prefers-reduced-motion:no-preference){{"]
    for cls, seconds in (("a", 14), ("b", 4.5)):
        p0, p1 = HOLD / cycle * 100, (HOLD + seconds) / cycle * 100
        css.append(
            f".veil.{cls}{{animation:v{cls} {cycle:g}s linear infinite}}"
            f".head.{cls}{{animation:h{cls} {cycle:g}s linear infinite}}"
            f"@keyframes v{cls}{{0%,{p0:g}%{{transform:scaleX(0)}}{p0 + .01:g}%{{transform:scaleX(1)}}"
            f"{p1:g}%,100%{{transform:scaleX(0)}}}}"
            f"@keyframes h{cls}{{0%,{p0:g}%{{opacity:0;transform:translateX(0)}}"
            f"{p0 + .01:g}%{{opacity:1;transform:translateX(0)}}"
            f"{p1:g}%{{opacity:1;transform:translateX({X1 - X0}px)}}"
            f"{p1 + .01:g}%,100%{{opacity:0;transform:translateX({X1 - X0}px)}}}}")
    css.append("}")
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {h:g}" width="{W}" height="{h:g}" role="img">'
            f'<title>{t["title"]}</title><style>{"".join(css)}</style>'
            f'<rect x=".5" y=".5" width="{W - 1}" height="{h - 1:g}" rx="12" fill="{c["bg"]}" stroke="{c["edge"]}"/>'
            + "\n".join(o) + "</svg>\n")


OUT.mkdir(parents=True, exist_ok=True)
for lang in TEXT:
    for theme in THEMES:
        (OUT / f"results-{lang}-{theme}.svg").write_text(draw(lang, theme))
