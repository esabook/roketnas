"""CPU per MB of an app's threads for N downloads of 200 MB by the shell through the VPN.
Method of rust/clumsy-core/README.md: /proc/<pid>/task/*/stat before and after, keyed by tid
(JNA renames the engine thread), every body checked by hash."""
import os, re, subprocess, sys

RUNS = int(sys.argv[1]) if len(sys.argv) > 1 else 3
LABEL = sys.argv[2] if len(sys.argv) > 2 else ""
PKG = sys.argv[3] if len(sys.argv) > 3 else "dev.roketnas"
HOST = sys.argv[4] if len(sys.argv) > 4 else "192.168.18.7:8099"
WANT = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "www", "200m.fnv")).read().strip()[2:]
TICK_MS = 10  # CLK_TCK 100


def sh(cmd):
    return subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, check=True).stdout


def snap(pid):
    out = sh(f"for t in /proc/{pid}/task/*; do cat $t/stat; echo; done 2>/dev/null")
    cpu = {}
    for line in out.splitlines():
        line = line.strip()
        if not line:
            continue
        tid = int(line.split(" ", 1)[0])
        comm = line[line.index("(") + 1 : line.rindex(")")]
        f = line[line.rindex(")") + 2 :].split()
        cpu[tid] = (comm, (int(f[11]) + int(f[12])) * TICK_MS)  # utime, stime
    return cpu


pid = sh(f"pidof {PKG}").strip()
for run in range(RUNS):
    a = snap(pid)
    out = sh(f"/data/local/tmp/fetch {HOST} /200m.bin 1 half")
    b = snap(pid)
    body = re.search(r"body (\d+) bytes, fnv1a ([0-9a-f]+)", out)
    rate = re.search(r"= ([\d.]+) MB/s", out)
    ok = body and int(body.group(1)) == 209715200 and body.group(2) == WANT
    mb = 209715200 / 1e6
    deltas = {t: (b[t][0], b[t][1] - a.get(t, ("", 0))[1]) for t in b}
    total = sum(d for _, d in deltas.values())
    busiest = max(deltas.items(), key=lambda kv: kv[1][1])
    print(f"{LABEL} run {run + 1}: app {total / mb:.1f} ms/MB, busiest thread {busiest[1][0]}({busiest[0]}) "
          f"{busiest[1][1] / mb:.1f} ms/MB, {rate.group(1) if rate else '?'} MB/s, body {'OK' if ok else 'BAD ' + out}")
    top = sorted(deltas.items(), key=lambda kv: -kv[1][1])[:6]
    print("   ", ", ".join(f"{c}({t}) {d / mb:.1f}" for t, (c, d) in top))
