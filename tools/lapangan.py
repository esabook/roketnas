#!/usr/bin/env python3
"""Analisis log lapangan Roketnas (M2.5, docs/PLAN.md).

Pemakaian: python3 tools/lapangan.py <folder atau file CSV>... [--kali 2] [--jeda 10] [--min-kb 256]

Masukan: file harian `YYYY-MM-DD.csv` dan `peristiwa.csv` dari tombol "Bagikan catatan" (atau
`adb shell run-as dev.roketnas cat files/lapangan/<file>`). Satu folder per HP.

Cara menilai:
- Baseline per (hari, jaringan) = persentil ke-10 `min_rtt_ms`: RTT jalur saat antrean kosong.
- Detik melonjak = `rtt_p50_ms` > KALI × baseline.
- Detik melonjak yang berjarak ≤ JEDA detik digabung jadi satu episode.
- Episode "dibuat HP sendiri" = aplikasi dengan byte terbanyak selama episode bukan aplikasi yang
  sedang dibuka (di latar, atau layar mati) dan memindahkan ≥ MIN_KB.
Gerbang M2.5: episode semacam itu terjadi beberapa kali sehari.
"""

import argparse
import csv
import statistics
import sys
from collections import Counter, defaultdict
from pathlib import Path


def rows_of(paths):
    for p in paths:
        p = Path(p)
        files = sorted(p.glob("[0-9]*.csv")) if p.is_dir() else [p]
        for f in files:
            if f.name == "peristiwa.csv":
                continue
            with open(f, newline="") as fh:
                for r in csv.DictReader(fh):
                    yield r


def events_of(paths):
    for p in paths:
        p = Path(p)
        f = p / "peristiwa.csv" if p.is_dir() else p.with_name("peristiwa.csv")
        if f.exists():
            with open(f, newline="") as fh:
                yield from csv.DictReader(fh)


def num(s):
    try:
        return float(s)
    except (TypeError, ValueError):
        return None


def coverage_hours(events):
    """Jam VPN aktif per hari, dari pasangan mulai/berhenti."""
    hours = defaultdict(float)
    start = None
    for e in sorted(events, key=lambda e: int(e["unix_ms"])):
        t = int(e["unix_ms"])
        if e["peristiwa"] == "mulai":
            start = t
        elif e["peristiwa"] == "berhenti" and start is not None:
            hours[e["waktu"][:10]] += (t - start) / 3.6e6
            start = None
    return hours


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("paths", nargs="+")
    ap.add_argument("--kali", type=float, default=2.0, help="ambang lonjakan, kelipatan baseline")
    ap.add_argument("--jeda", type=int, default=10, help="detik melonjak sejauh ini digabung")
    ap.add_argument("--min-kb", type=int, default=256, help="byte minimum aplikasi latar dalam episode")
    a = ap.parse_args()

    rows = list(rows_of(a.paths))
    if not rows:
        sys.exit("tidak ada baris")
    rows.sort(key=lambda r: int(r["unix_ms"]))

    base = {}
    by_key = defaultdict(list)
    for r in rows:
        m = num(r["min_rtt_ms"])
        if m:
            by_key[(r["waktu"][:10], r["jaringan"])].append(m)
    for k, v in by_key.items():
        v.sort()
        base[k] = v[len(v) // 10]

    spikes = []
    for r in rows:
        b = base.get((r["waktu"][:10], r["jaringan"]))
        p50 = num(r["rtt_p50_ms"])
        if b and p50 and p50 > a.kali * b:
            spikes.append(r)

    episodes = []
    for r in spikes:
        t = int(r["unix_ms"])
        if episodes and t - int(episodes[-1][-1]["unix_ms"]) <= a.jeda * 1000:
            episodes[-1].append(r)
        else:
            episodes.append([r])

    def bytes_by_app(ep):
        c = Counter()
        for r in ep:
            for i in (1, 2, 3):
                if r[f"app{i}"]:
                    c[r[f"app{i}"]] += int(r[f"app{i}_B"] or 0)
        return c

    per_day = defaultdict(lambda: [0, 0])
    print(f"{len(rows)} detik berlalu lintas, {len(spikes)} melonjak (> {a.kali:g}× baseline), {len(episodes)} episode\n")
    print("Baseline (p10 min_rtt) per hari dan jaringan:")
    for (d, net), b in sorted(base.items()):
        print(f"  {d} {net:9} {b:7.1f} ms  ({len(by_key[(d, net)])} sampel)")
    print("\nEpisode:")
    print(f"  {'mulai':19} {'dtk':>4} {'p50 maks':>9} {'×':>5}  {'pembawa byte':28} {'KB':>7} {'di depan':24} korban (RTT maks)")
    for ep in episodes:
        r0 = ep[0]
        d = r0["waktu"][:10]
        b = base[(d, r0["jaringan"])]
        peak = max(num(r["rtt_p50_ms"]) for r in ep)
        apps = bytes_by_app(ep)
        top, top_b = apps.most_common(1)[0] if apps else ("", 0)
        fg = Counter(r["depan"] if r["layar"] == "1" else "(layar mati)" for r in ep).most_common(1)[0][0]
        victim = Counter(r["rtt_maks_app"] for r in ep if r["rtt_maks_app"]).most_common(1)
        own = bool(top and fg and top != fg and top_b >= a.min_kb * 1024)
        per_day[d][0] += 1
        per_day[d][1] += own
        dur = (int(ep[-1]["unix_ms"]) - int(r0["unix_ms"])) // 1000 + 1
        mark = "*" if own else " "
        print(f"{mark} {r0['waktu']} {dur:4} {peak:9.0f} {peak / b:5.1f}  {top[:28]:28} {top_b >> 10:7} {fg[:24]:24} "
              f"{victim[0][0] if victim else ''}")
    print("  (* = pembawa byte terbanyak bukan aplikasi di depan, ≥ %d KB: kemacetan buatan HP sendiri)" % a.min_kb)

    cover = coverage_hours(events_of(a.paths))
    print("\nPer hari:")
    print(f"  {'hari':10} {'jam aktif':>9} {'episode':>8} {'buatan HP':>10}")
    for d in sorted(set(per_day) | set(cover)):
        e, own = per_day.get(d, (0, 0))
        print(f"  {d:10} {cover.get(d, 0):9.1f} {e:8} {own:10}")
    days = [d for d in cover if cover[d] >= 4] or list(per_day)
    if days:
        own = [per_day[d][1] for d in days]
        print(f"\nRata-rata episode buatan HP per hari (hari dengan ≥ 4 jam aktif): {statistics.mean(own):.1f}")


if __name__ == "__main__":
    main()
