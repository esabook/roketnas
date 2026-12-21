# Roketnas

[Bahasa Indonesia](README.id.md)

Roketnas keeps chat, calls and games responsive on slow rural networks. The Android app runs a local VPN on the phone and decides, packet by packet, which app goes first. Downloads, updates and backups wait their turn while the link is busy, so a message or a game packet no longer sits behind seconds of queued data. The app needs no root and no server, and the traffic never leaves the phone through anyone else.

## Download

The latest APK is attached to each [release](https://github.com/esabook/roketnas/releases). The app checks for a newer release on its About page and opens the APK in the browser, so Android installs it from the download.

## Results with and without Roketnas

Roketnas cuts the delay that a waiting chat or game packet sees from several seconds to a few hundred milliseconds. Each test below measures the ping to the busiest server while one app in the Mengalah (background) tier downloads or uploads. The download keeps most of the link, so the gain in delay does not cost the background app its speed.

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

The first seconds of a transfer remain the weak spot. Roketnas does not know the link's capacity before the first queue appears, so the p90 stays higher than the median (for example 457 ms for one download at 256 kbit). The full matrix, every build's numbers and the open items are in [docs/PLAN.md](docs/PLAN.md) (milestone M5). The test method is described in [tools/README.md](tools/README.md).

## How the scheduling works

Roketnas schedules traffic by priority tier and by the queue it measures on the link. Every app belongs to one tier. Utama (first) is never held back. Biasa (normal) runs as usual until the link fills. Mengalah (yields) waits whenever others need the network. Blokir blocks the app. Android system services and DNS always count as Utama. The app on screen rises one tier while it is open, so a video in the Mengalah tier still plays while you watch it.

The engine finds the app behind each connection before the connection opens. Android tells the VPN which app owns a socket (`getConnectionOwnerUid`). While any Mengalah app exists, a new TCP connection waits about 2.5 ms for that answer, so its limits apply from the first packet.

The engine measures the queue instead of guessing the speed. It sends two small pings per second to the server that moves the most data, outside the tunnel. The ping above its quiet baseline is the queue. An estimator reports the link as idle, active or congested, with a capacity and a confidence for each direction.

A target rate follows the queue in each direction. The target drops by 15% when the queue grows past its threshold (by half when the queue is four times too long). After the queue drains, the target returns to 90% of its previous rate and then climbs 5% per second, faster while the queue stays empty. Token buckets share the target. Utama is counted but never held. Biasa draws from the whole bucket. Mengalah gets only what Biasa leaves.

Roketnas holds traffic back without dropping TCP packets. Downloads slow down because the engine reads less from the server and gives the connection a small receive buffer, so the server's own TCP waits. Uploads slow down through kernel pacing (`SO_MAX_PACING_RATE`) and a write budget for the first segments that Linux does not pace. UDP above its budget is dropped with an ICMP message, so the sending app learns at once.

The design and its reasons are in [docs/PLAN.md](docs/PLAN.md). The research behind it, competitors and sources are in [docs/RISET.md](docs/RISET.md).

## Building

The project needs the Android SDK, NDK 28.2, Rust with [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) and the Android targets. The command `./gradlew assembleDebug` builds the APK. The command `cd rust && cargo test` runs the engine's tests.

- [rust/np-core](rust/np-core) holds the engine (scheduler, estimator, policy, field log).
- [app](app) holds the Android app (Compose, `PriorityVpnService`).
- [tools/README.md](tools/README.md) explains testing on a phone, the emulator testbed, UI tests and the baseline profile.
- The network core [tunnel-core](https://github.com/esabook/tunnel-core) has its own repository. It started in [clumsy-droid](https://github.com/esabook/clumsy-droid).

## Contact

Questions and field reports are welcome on Telegram at [t.me/egitsptr](https://t.me/egitsptr).

## License

Roketnas is licensed under GPL-3.0-only.
