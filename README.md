# Roketnas

[Bahasa Indonesia](README.id.md)

Roketnas keeps chat, calls and games responsive on slow rural networks. The Android app runs a local VPN on the phone and decides, packet by packet, which app goes first. Downloads, updates and backups wait their turn while the link is busy, so a message or a game packet no longer sits behind seconds of queued data. The app needs no root and no server, and the traffic never leaves the phone through anyone else.

## Screenshots

<p align="center">
  <img src="docs/assets/screen-en-home.webp" width="49%" alt="Home screen: a START/STOP button inside a gauge that reads a 72 ms ping while busy, one app going first and three yielding">
  <img src="docs/assets/screen-en-apps.webp" width="49%" alt="App priority: every app with its priority and data use, one of them yielding">
  <img src="docs/assets/screen-en-profile.webp" width="49%" alt="Profiles: Default, Gaming, Calls and meetings, Downloads first">
  <img src="docs/assets/screen-en-settings.webp" width="49%" alt="Settings: prioritize the app you're using, ask when an app waits long, pause during calls">
</p>

## Download

The latest APK is attached to each [release](https://github.com/esabook/roketnas/releases). Tap Check for updates on the About page to look for a newer release. The app contacts GitHub only then, and opens the APK in the browser, so Android installs it from the download.

## Results with and without Roketnas

Roketnas cuts the delay that a waiting chat or game packet sees from several seconds to a few hundred milliseconds. Each test measures the ping to the busiest server while one app in the Mengalah (background) tier downloads or uploads. The download keeps most of the link, so the gain in delay does not cost the background app its speed.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/results-en-dark.svg">
  <img src="docs/assets/results-en-light.svg" width="100%" alt="Bar charts of the median ping while another app is busy. Phone at 256 kbit: download 7.9 s without Roketnas and 302 ms with it, upload 14 s and 374 ms. Emulator at 256 kbit, 3G, weak LTE and EDGE: 135 to 4,243 ms without, 34 to 249 ms with. A download kept running raises the ping to 24 s after 74 s without Roketnas and leaves it at 220 to 330 ms with it.">
</picture>

<details>
<summary>The numbers as tables, with p90, maximum and test conditions</summary>

**Phone** (Xiaomi, Android 16, Wi-Fi limited to 256 kbit down and 128 kbit up with 100 ms delay by [tools/shape.sh](tools/shape.sh))

| Load | Ping without Roketnas | Ping with Roketnas | Speed kept with Roketnas |
|---|---|---|---|
| Download | 7.9 s median, 14 s max | 302 ms median, 550 ms p90 | 186 to 227 of 256 kbit |
| Upload | 14 s median | 374 ms median, 643 ms p90 | 100 to 112 of 128 kbit |
| Download kept running | 1.3 s after 3 s, 6.5 s after 21 s, 24 s after 74 s | 220 to 330 ms throughout | |

**Emulator, 256 kbit link** (5 runs without and 5 with, Mann-Whitney p ≤ 0.03, [tools/bench.py](tools/bench.py))

| Load | Median ping without | Median ping with | Speed kept |
|---|---|---|---|
| One download | 2,118 ms | 98 ms | 88% |
| One upload | 4,243 ms | 221 ms | 98% |
| Download over 4 connections | 2,116 ms | 210 ms | 81% |

**Emulator, other link profiles** (median ping, [tools/emu-bts.sh](tools/emu-bts.sh))

| Link | Load | Without | With |
|---|---|---|---|
| 3G | Download | 540 ms | 76 ms |
| 3G | Upload | 1,412 ms | 60 ms |
| 3G | 4 connections | 2,164 ms | 107 ms |
| Weak LTE | Download | 135 ms | 48 ms |
| Weak LTE | Upload | 540 ms | 34 ms |
| Weak LTE | 4 connections | 537 ms | 88 ms |
| EDGE | Upload | 3,939 ms | 249 ms |

</details>

The first seconds of a transfer remain the weak spot. Roketnas does not know the link's capacity before the first queue appears, so the p90 stays higher than the median (for example 457 ms for one download at 256 kbit). The full matrix, every build's numbers and the open items are in [docs/PLAN.md](docs/PLAN.md) (milestone M5). The test method is described in [tools/README.md](tools/README.md).

## How the scheduling works

Roketnas gives every app a priority tier, measures the queue on the link, and holds back only the apps that yield. The details are in [docs/SCHEDULING.md](docs/SCHEDULING.md).

## Building

The project needs the Android SDK, NDK 28.2, Rust with [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) and the Android targets. The command `./gradlew assembleDebug` builds the APK. The command `cd rust && cargo test` runs the engine's tests.

- [rust/np-core](rust/np-core) holds the engine (scheduler, estimator, policy, field log).
- [app](app) holds the Android app (Compose, `PriorityVpnService`).
- [tools/README.md](tools/README.md) explains testing on a phone, the emulator testbed, UI tests and the baseline profile.
- The network core [tunnel-core](https://github.com/esabook/tunnel-core) has its own repository. It started in [clumsy-droid](https://github.com/esabook/clumsy-droid).

## Contact

Tried Roketnas? Share how it went on your phone in [this discussion](https://github.com/esabook/roketnas/discussions/1).

Questions and field reports are welcome on Telegram at [t.me/egitsptr](https://t.me/egitsptr).

## License

Roketnas is licensed under GPL-3.0-only.
