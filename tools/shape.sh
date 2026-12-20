#!/bin/sh
# Membentuk link laptop -> HP jadi "LTE lemah" dengan antrean panjang (bufferbloat), hanya untuk
# lalu lintas ke/dari IP HP; lalu lintas lain di laptop tidak tersentuh. Butuh root.
#
#   sudo tools/shape.sh <dev> <ip-hp> <unduh> [unggah] [delay]   mis. wlo1 192.168.18.91 256kbit 128kbit 100ms
#   sudo tools/shape.sh <dev> off
#   tools/shape.sh <dev> show
#
# <dev>: antarmuka laptop ke HP (Wi-Fi, atau usb0/enx... saat tethering USB). Unduh dibentuk di
# egress <dev>; unggah (opsional) lewat ifb0 di ingress <dev>. Antrean netem 1000 paket, sengaja
# panjang seperti BTS sungguhan.
set -e
DEV=$1
case "$2" in
  off)
    tc qdisc del dev "$DEV" root 2>/dev/null || true
    tc qdisc del dev "$DEV" ingress 2>/dev/null || true
    tc qdisc del dev ifb0 root 2>/dev/null || true
    exit 0 ;;
  show)
    tc -s qdisc show dev "$DEV"; tc -s qdisc show dev ifb0 2>/dev/null || true
    exit 0 ;;
esac
IP=$2 DOWN=$3 UP=$4 DELAY=${5:-100ms}
[ -n "$IP" ] && [ -n "$DOWN" ] || { sed -n 2,13p "$0"; exit 1; }

# Unduh: band 4 dari prio (priomap bawaan tidak pernah memakainya) hanya untuk tujuan IP HP.
tc qdisc replace dev "$DEV" root handle 1: prio bands 4
tc qdisc replace dev "$DEV" parent 1:4 handle 40: netem rate "$DOWN" delay "$DELAY" limit 1000
tc filter replace dev "$DEV" parent 1: protocol ip prio 1 u32 match ip dst "$IP"/32 flowid 1:4

if [ -n "$UP" ]; then
  modprobe ifb numifbs=1
  ip link set ifb0 up
  tc qdisc replace dev "$DEV" handle ffff: ingress
  tc filter replace dev "$DEV" parent ffff: protocol ip prio 1 u32 match ip src "$IP"/32 \
    action mirred egress redirect dev ifb0
  tc qdisc replace dev ifb0 root netem rate "$UP" delay "$DELAY" limit 1000
fi
echo "dibentuk: $DEV ke $IP unduh $DOWN${UP:+ unggah $UP}, delay $DELAY"
