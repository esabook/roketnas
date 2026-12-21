#!/usr/bin/env python3
"""The M5 test on the emulator's BTS (tools/emu-bts.sh): the ping a small packet gets while the
shell (uid 2000, put in Latar) downloads or uploads, with Roketnas and without, N times each.

    python3 tools/bench.py <load> [reps] [secs] [label] [sides]
        load: down | up | down4 (four downloads at once)
        sides: both (default) | dengan | tanpa

Needs: the emulator (adb root) with the BTS up, `python3 -m http.server 8099 --bind 127.0.0.1` in
tools/www, a TCP sink on 127.0.0.1:8100 for uploads, and the shell in Latar
(TIER --es pkg com.android.shell --es tier latar). Each run with Roketnas starts the engine anew:
the worst case, with no target remembered. Pings go to 10.0.2.2 every 200 ms from the start of
the load; the rate is what the BTS carried that way. Reports median, p90 and max ping per run,
and over all runs, with a Mann-Whitney test of the medians.
"""
import os
import threading
import math, re, statistics, subprocess, sys, time

LOAD = sys.argv[1] if len(sys.argv) > 1 else "down"
REPS = int(sys.argv[2]) if len(sys.argv) > 2 else 5
SECS = int(sys.argv[3]) if len(sys.argv) > 3 else 20
LABEL = sys.argv[4] if len(sys.argv) > 4 else ""
SIDES = sys.argv[5] if len(sys.argv) > 5 else "both"
SERIAL = "emulator-5560"
HOST = "10.0.2.2"
TOOLS = __file__.rsplit("/", 1)[0]


def adb(cmd, check=False):
    return subprocess.run(["adb", "-s", SERIAL, "shell", cmd], capture_output=True, text=True, check=check).stdout


def broadcast(action):
    return adb(f"am broadcast --include-stopped-packages -p dev.roketnas -a dev.roketnas.{action}")


def running():
    return '"running":true' in broadcast("STATUS")


def vpn(on):
    if running() == on:
        if on:  # a fresh engine: no target remembered
            broadcast("STOP")
            wait(False)
        else:
            return
    if on:
        broadcast("START")
    else:
        broadcast("STOP")
    wait(on)
    time.sleep(2)


def wait(on):
    for _ in range(40):
        if running() == on:
            return
        time.sleep(0.5)
    sys.exit(f"VPN did not turn {'on' if on else 'off'}")


def bts_bytes():
    out = subprocess.run(["sh", f"{TOOLS}/emu-bts.sh", "stats", SERIAL], capture_output=True, text=True).stdout
    nums = [int(x) for x in re.findall(r"\d+", out)]
    return nums[0], nums[1]  # down, up


def load_cmd():
    fetch = f"/data/local/tmp/fetch {HOST}:8099 /200m.bin 1"
    if LOAD == "down":
        return fetch
    if LOAD == "down4":
        return " & ".join([fetch] * 4) + " & wait"
    if LOAD == "up":
        return f"/data/local/tmp/upload {HOST}:8100"
    sys.exit("load: down | up | down4")


def drain():
    """Waits until the BTS carries nothing more: a stopped upload without Roketnas leaves
    megabytes in its send buffer that still go out after it, and a ping behind them waits
    for seconds (the path check would fail, the next run would start with a full queue)."""
    last = None
    for _ in range(120):
        now = bts_bytes()
        if now == last:
            return
        last = now
        time.sleep(1)
    sys.exit("the BTS keeps carrying traffic after the load stopped")


def path_ok():
    """The BTS still carries traffic (netd sometimes empties its routing table, see CLAUDE.md)."""
    return " 0% packet loss" in adb(f"su 2000 ping -c 2 -W 2 {HOST}")


def run_once():
    if not path_ok():
        sys.exit("no path to the laptop: tools/emu-bts.sh up <profil> again")
    b0 = bts_bytes()
    t0 = time.time()
    load = subprocess.Popen(["adb", "-s", SERIAL, "shell", f"su 2000 sh -c '{load_cmd()}'"],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    count = SECS * 5
    trace = []
    stop = threading.Event()
    if os.environ.get("TRACE"):
        def poll():
            while not stop.is_set():
                st = broadcast("STATUS")
                f = dict(re.findall(r'"(\w+)":(-?\d+)', st))
                f["bts_up"] = bts_bytes()[1]
                trace.append((time.time() - t0, f))
                time.sleep(0.5)
        threading.Thread(target=poll, daemon=True).start()
    out = adb(f"su 2000 ping -i 0.2 -W 10 -c {count} {HOST}")
    stop.set()
    if trace:
        by_sec = {}
        for seq, t in re.findall(r"icmp_seq=(\d+) ttl=\d+ time=([\d.]+) ms", out):
            sec = (int(seq) - 1) // 5
            by_sec[sec] = max(by_sec.get(sec, 0), float(t))
        first = re.findall(r"icmp_seq=(\d+) ttl=\d+ time=([\d.]+) ms", out)[:25]
        print("  first pings:", " ".join(f"{s}:{float(t):.0f}" for s, t in first), flush=True)
        print("  t   ping  rate_up target_up queue probe_q bts_up_kB", flush=True)
        for t, f in trace:
            sec = int(t)
            print(f"  {t:4.1f} {by_sec.get(sec, -1):5.0f} {f.get('rate_up_kbit','?'):>6} {f.get('target_up_kbit','?'):>6}"
                  f" {f.get('queue_ms','?'):>6} {f.get('probe_queue_ms','?'):>6} {(f['bts_up'] - b0[1]) / 1000:7.1f}", flush=True)
    # Read the BTS before stopping the load: after it, the BTS queue (5 s) and the send buffer
    # still drain, bytes that came after the time measured (an upload without Roketnas read
    # about 1.5 times its profile so).
    b1 = bts_bytes()
    elapsed = time.time() - t0
    adb("pkill -f /data/local/tmp/fetch; pkill -f /data/local/tmp/upload")
    # Roketnas still sends what its tunnel took of a closed upload (up to 1 MB a flow, PLAN
    # open decision 7): over a minute on EDGE. The next run starts the engine anew anyway.
    vpn(False)
    try:
        load.wait(timeout=10)
    except subprocess.TimeoutExpired:  # adb keeps the upload's shell open
        load.kill()
        load.wait()
    drain()
    rtts = [float(x) for x in re.findall(r"time=([\d.]+) ms", out)]
    lost = count - len(rtts)
    # A lost ping counts as the 10 s it waited for at least.
    rtts += [10_000.0] * lost
    way = 1 if LOAD == "up" else 0
    kbit = (b1[way] - b0[way]) * 8 / 1000 / elapsed
    return rtts, kbit


def pct(v, p):
    v = sorted(v)
    return v[min(len(v) - 1, int(p * len(v)))]


def mann_whitney(a, b):
    """Two-sided p of the U test, normal approximation with ties ignored (n ≥ 5 a side)."""
    both = sorted([(x, 0) for x in a] + [(x, 1) for x in b])
    ranks = {}
    i = 0
    while i < len(both):
        j = i
        while j < len(both) and both[j][0] == both[i][0]:
            j += 1
        for k in range(i, j):
            ranks.setdefault(k, (i + j + 1) / 2)
        i = j
    r_a = sum(ranks[k] for k, (_, g) in enumerate(both) if g == 0)
    n1, n2 = len(a), len(b)
    u = r_a - n1 * (n1 + 1) / 2
    mu, sd = n1 * n2 / 2, math.sqrt(n1 * n2 * (n1 + n2 + 1) / 12)
    z = (abs(u - mu) - 0.5) / sd if sd else 0
    return math.erfc(z / math.sqrt(2))


def main():
    res = {}
    for on in (False, True):
        name = "dengan" if on else "tanpa"
        if SIDES not in ("both", name):
            continue
        res[name] = []
        for r in range(REPS):
            vpn(on)
            rtts, kbit = run_once()
            med = statistics.median(rtts)
            res[name].append((med, pct(rtts, 0.9), max(rtts), kbit, rtts))
            print(f"{LABEL} {LOAD} {name} {r + 1}: median {med:.0f} ms, p90 {pct(rtts, 0.9):.0f}, "
                  f"maks {max(rtts):.0f}, {kbit:.0f} kbit/s", flush=True)
            time.sleep(3)
    for name, rows in res.items():
        allr = [x for row in rows for x in row[4]]
        print(f"{LABEL} {LOAD} {name}: median of medians {statistics.median(r[0] for r in rows):.0f} ms, "
              f"all pings median {statistics.median(allr):.0f}, p90 {pct(allr, 0.9):.0f}, "
              f"maks {max(allr):.0f}, rate median {statistics.median(r[3] for r in rows):.0f} kbit/s")
    if len(res) == 2:
        p = mann_whitney([r[0] for r in res["tanpa"]], [r[0] for r in res["dengan"]])
        print(f"{LABEL} {LOAD}: Mann-Whitney p = {p:.3f}")


if __name__ == "__main__":
    main()
