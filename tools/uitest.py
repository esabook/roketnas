#!/usr/bin/env python3
"""UI regression on a phone: the UI flow tests (pages, sheets, leaks, StrictMode) and the
macrobenchmarks (startup, idle frames, scrolling, sheets), compared with a baseline.

    python3 tools/uitest.py [--serial S] [--only ui|bench] [--no-build] [--save]

    --serial    the device (default: $ANDROID_SERIAL, else the only one connected); an emulator
                gets the x86_64 build (-Pemu), and its own baseline (frame times differ by device)
    --save      a passing run becomes the baseline (tools/ui-baseline[-emu].json,
                tools/strictmode-baseline.txt)

Keeps the phone's data: APKs go in with `install -r` and run with `am instrument` (Gradle's
connectedAndroidTest uninstalls the app afterwards, and its settings, profiles and field logs
with it). Runs with the VPN on, as it is used (the home screen shows its priority box only
then; on HyperOS the test activity also stayed behind the launcher with the VPN off), and puts
it back as it was; the debug build is put back at the end. The phone must be unlocked.

Fails (exit 1) when a UI test fails, a main-thread StrictMode signature is new, or a timing is
worse than the baseline by more than its margin (frames: 25% + 1 ms; startup: 20% + 20 ms).
"""
import argparse, glob, json, os, re, subprocess, sys, tempfile, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE_STRICT = os.path.join(ROOT, "tools", "strictmode-baseline.txt")
PKG = "dev.roketnas"
APK = {
    "debug": "app/build/outputs/apk/debug/app-debug.apk",
    "uitest": "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
    "bench_app": "app/build/outputs/apk/benchmark/app-benchmark.apk",
    "bench": "benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk",
}
BENCHES = ["startup", "homeReturn", "settingsScroll", "appsScroll", "sheetOpenClose"]
BENCH_OUT = "/sdcard/Android/media/dev.roketnas.benchmark/additional_test_output"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"

ap = argparse.ArgumentParser()
ap.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
ap.add_argument("--only", choices=["ui", "bench"])
ap.add_argument("--no-build", action="store_true")
ap.add_argument("--save", action="store_true")
args = ap.parse_args()
if not args.serial:
    devs = [l.split()[0] for l in subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:] if l.endswith("device")]
    if len(devs) != 1:
        sys.exit(f"pilih perangkat dengan --serial: {devs or 'tidak ada'}")
    args.serial = devs[0]
EMU = args.serial.startswith("emulator")
BASE_TIMES = os.path.join(ROOT, "tools", "ui-baseline-emu.json" if EMU else "ui-baseline.json")
print("perangkat:", args.serial)


def adb(*cmd, check=True):
    r = subprocess.run(["adb", "-s", args.serial, *cmd], capture_output=True, text=True)
    if r.returncode != 0 and "not found" in (r.stderr + r.stdout) and cmd[0] != "wait-for-device":
        # USB blinked (it happens on long runs): wait for the phone, then once more.
        print("HP terputus, menunggu tersambung lagi ...")
        subprocess.run(["adb", "-s", args.serial, "wait-for-device"], timeout=120, check=False)
        r = subprocess.run(["adb", "-s", args.serial, *cmd], capture_output=True, text=True)
    if check and r.returncode != 0:
        sys.exit(f"adb {' '.join(cmd)}: {r.stderr.strip() or r.stdout.strip()}")
    return r.stdout


def sh(cmd, check=True):
    return adb("shell", cmd, check=check)


def install(key):
    print(f"pasang {APK[key]}")
    adb("install", "-r", "-t", os.path.join(ROOT, APK[key]))


def broadcast(action):
    sh("appops set dev.roketnas 10008 allow", check=False)  # HyperOS: autostart, reset by installs
    return sh(f"am broadcast --include-stopped-packages -p {PKG} -a {PKG}.{action}", check=False)


def instrument(target, cls, extra=""):
    out = sh(f"am instrument -w -r --no-isolated-storage {extra} -e class {cls} {target}/{RUNNER}", check=False)
    ok = "OK (" in out and "FAILURES" not in out
    if not ok:
        fails = [l for l in out.splitlines() if l.startswith(("INSTRUMENTATION_STATUS: stack=", "INSTRUMENTATION_STATUS: test=")) or "Error" in l]
        print("\n".join(fails[:60]) or out[-3000:])
    return ok, out


if "isKeyguardShowing=true" in sh("dumpsys window", check=False):
    sys.exit("HP terkunci: buka kuncinya dulu")

if not args.no_build:
    tasks = []
    if args.only != "bench":
        tasks += [":app:assembleDebug", ":app:assembleDebugAndroidTest"]
    if args.only != "ui":
        tasks += [":app:assembleDebug", ":app:assembleBenchmark", ":benchmark:assembleBenchmark"]
    subprocess.run(["./gradlew", "-q", *dict.fromkeys(tasks), *(["-Pemu"] if EMU else [])], cwd=ROOT, check=True)

# What the user wants (want_on), not whether it runs this second: a test run that died midway
# leaves it stopped but still wanted.
status = broadcast("STATUS")
was_on = '"running":true' in status or '"want_on":true' in status
# Off while APKs go in: a notification updated while its package is replaced crashes the app
# ("Bad notification ... Couldn't inflate contentViews"). On again before each run.
broadcast("STOP")
failed = []


def vpn_on():
    """On, as used: the user's consent is kept by the system (an emulator gets it here); want_on
    makes each test's app start bring it back (the watchdog)."""
    time.sleep(3)  # the install settles (HyperOS resets the autostart appop a few seconds after)
    sh("appops set dev.roketnas ACTIVATE_VPN allow", check=False)
    broadcast("START")

strict_now, times_now = None, None

# The tests find the screens by their English text: the app in English while they run, the
# user's language back afterwards (Android 13+; older systems follow the system language).
m = re.search(r"are \[(.*)\]", sh("cmd locale get-app-locales " + PKG, check=False))
app_locale = m.group(1) if m else None
if app_locale is not None:
    sh(f"cmd locale set-app-locales {PKG} --locales en", check=False)

try:
    if args.only != "bench":
        install("debug")
        install("uitest")
        sh(f"run-as {PKG} rm -rf files/ui-checks", check=False)
        vpn_on()
        print("uji UI ...")
        ok, _ = instrument(f"{PKG}.test", f"{PKG}.UiFlowTest")
        if not ok:
            failed.append("uji UI gagal (halaman, lembar, kebocoran, atau StrictMode VM)")
        strict_now = sorted(set(l for l in sh(f"run-as {PKG} cat files/ui-checks/strictmode.txt", check=False).splitlines() if l.strip()))

    if args.only != "ui":
        broadcast("STOP")
        install("bench_app")
        install("bench")
        vpn_on()
        sh(f"rm -rf {BENCH_OUT}", check=False)
        print("macrobenchmark ... (beberapa menit; jangan sentuh HP)")
        emu = "-e androidx.benchmark.suppressErrors EMULATOR " if EMU else ""
        times_now = {}
        # One test per run, its results pulled right away (each run rewrites the JSON): a USB
        # blink then costs one test, which runs once more, not the whole set.
        for test in BENCHES:
            for attempt in (1, 2):
                print(f"  {test}" + (" (ulang)" if attempt == 2 else ""))
                ok, out = instrument(f"{PKG}.benchmark", f"{PKG}.benchmark.UiBenchmarks#{test}", f"{emu}-e additionalTestOutputDir {BENCH_OUT}")
                if ok or "INSTRUMENTATION_CODE" in out:
                    break  # finished (passed or failed for real): no second try
                subprocess.run(["adb", "-s", args.serial, "wait-for-device"], timeout=120, check=False)
                time.sleep(3)
                vpn_on()
            if not ok:
                failed.append(f"macrobenchmark {test} gagal")
            with tempfile.TemporaryDirectory() as d:
                adb("pull", BENCH_OUT, d, check=False)
                for f in glob.glob(os.path.join(d, "**", "*benchmarkData.json"), recursive=True):
                    for b in json.load(open(f)).get("benchmarks", []):
                        for group in ("metrics", "sampledMetrics"):
                            for m, v in b.get(group, {}).items():
                                for stat in ("median", "P50", "P90", "P99"):
                                    if stat in v:
                                        times_now[f"{b['name']} {m} {stat}"] = round(v[stat], 2)
            sh(f"rm -rf {BENCH_OUT}", check=False)
        shots = [l.strip() for l in sh("ls /data/local/tmp/ | grep roketnas-missing-", check=False).splitlines() if l.strip()]
        if shots:
            keep = os.path.join(ROOT, ".temp", "uitest")
            os.makedirs(keep, exist_ok=True)
            for f in shots:
                adb("pull", f"/data/local/tmp/{f}", os.path.join(keep, f), check=False)
                sh(f"rm /data/local/tmp/{f}", check=False)
            print(f"layar saat elemen tidak ada: {keep}")
finally:
    if app_locale is not None:
        sh(f"cmd locale set-app-locales {PKG} --locales '{app_locale}'", check=False)
    print("pasang lagi build debug")
    broadcast("STOP")
    install("debug")
    for p in (f"{PKG}.test", f"{PKG}.benchmark"):
        adb("uninstall", p, check=False)
    if not was_on:
        broadcast("STOP")
        print("Roketnas dimatikan lagi, seperti sebelum uji")
    else:
        # HyperOS resets the autostart appop a few seconds after an install: set it again, retry.
        on = False
        for _ in range(5):
            time.sleep(3)
            if '"running":true' in broadcast("START"):
                on = True
                break
        print("nyalakan lagi Roketnas:", "ok" if on else "GAGAL, nyalakan manual")

if strict_now is not None:
    base = set(open(BASE_STRICT).read().split("\n")) - {""} if os.path.exists(BASE_STRICT) else set()
    new = [s for s in strict_now if s not in base]
    gone = sorted(base - set(strict_now))
    print(f"\nStrictMode thread: {len(strict_now)} tanda tangan, {len(new)} baru, {len(gone)} hilang")
    for s in new:
        print("  BARU  ", s)
    for s in gone:
        print("  hilang", s)
    if new and not args.save:
        failed.append(f"{len(new)} pelanggaran StrictMode baru di main thread")

if times_now is not None:
    base = json.load(open(BASE_TIMES)) if os.path.exists(BASE_TIMES) else {}
    print(f"\n{'metrik':<52} {'baseline':>9} {'sekarang':>9}")
    for k in sorted(times_now):
        b, n = base.get(k), times_now[k]
        startup = "timeTo" in k
        # frameCount only tells how much was measured: shown, not judged.
        worse = b is not None and "frameCount" not in k and n > (b * 1.2 + 20 if startup else b * 1.25 + 1)
        print(f"{k:<52} {b if b is not None else '-':>9} {n:>9}{'  LEBIH BURUK' if worse else ''}")
        if worse and not args.save:
            failed.append(f"{k}: {b} → {n}")

if args.save and not failed:
    if strict_now is not None:
        open(BASE_STRICT, "w").write("".join(s + "\n" for s in strict_now))
    if times_now is not None:
        json.dump(times_now, open(BASE_TIMES, "w"), indent=1, sort_keys=True)
    print("\nbaseline disimpan")
elif args.save:
    print("\nbaseline TIDAK disimpan: ada yang gagal")
if failed:
    print("\nGAGAL:\n  " + "\n  ".join(failed))
    sys.exit(1)
print("\nlulus")
