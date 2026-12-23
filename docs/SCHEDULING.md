# How the scheduling works

[Bahasa Indonesia](SCHEDULING.id.md)

Roketnas schedules traffic by priority tier and by the queue it measures on the link. Every app belongs to one tier. Utama (first) is never held back. Biasa (normal) runs as usual until the link fills. Mengalah (yields) waits whenever others need the network. Blokir blocks the app. Android system services and DNS always count as Utama. The app on screen rises one tier while it is open, so a video in the Mengalah tier still plays while you watch it.

The engine finds the app behind each connection before the connection opens. Android tells the VPN which app owns a socket (`getConnectionOwnerUid`). While any Mengalah app exists, a new TCP connection waits about 2.5 ms for that answer, so its limits apply from the first packet.

The engine measures the queue instead of guessing the speed. It sends two small pings per second to the server that moves the most data, outside the tunnel. The ping above its quiet baseline is the queue. An estimator reports the link as idle, active or congested, with a capacity and a confidence for each direction.

A target rate follows the queue in each direction. The target drops by 15% when the queue grows past its threshold (by half when the queue is four times too long). After the queue drains, the target returns to 90% of its previous rate and then climbs 5% per second, faster while the queue stays empty. A target that passes twice the rate at the last cut with no queue doubles every second, and is dropped at four times that rate: the link is faster than assumed. Token buckets share the target. Utama is counted but never held. Biasa draws from the whole bucket. Mengalah gets only what Biasa leaves.

Roketnas holds traffic back without dropping TCP packets. Downloads slow down because the engine reads less from the server and gives the connection a small receive buffer, so the server's own TCP waits. Uploads slow down through kernel pacing (`SO_MAX_PACING_RATE`) and a write budget for the first segments that Linux does not pace. UDP above its budget is dropped silently. QUIC from apps in the Mengalah tier is refused with an ICMP message, so the app moves to TCP at once.

The design and its reasons are in [docs/PLAN.md](PLAN.md). The research behind it, competitors and sources are in [docs/RISET.md](RISET.md).
