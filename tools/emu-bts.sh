#!/bin/sh
# Jaringan seluler lambat di dalam emulator Android (image google_apis, x86_64), untuk menguji
# estimator dan penjadwal tanpa HP dan tanpa sudo. Pembatas bawaan emulator (-netspeed) tidak
# berlaku di emulator 37, dan jaringan emulator (slirp) memutus TCP di QEMU, sehingga pembatas di
# laptop tidak terlihat oleh TCP di dalam emulator. Maka "BTS" dibuat di dalam emulator: sebuah
# network namespace `bts` yang dilewati semua lalu lintas Wi-Fi emulator, dengan HTB + antrean
# panjang (bfifo, sekian detik pada laju itu) di arah unduh dan unggah. Kernel emulator tidak punya
# netem: tidak ada delay buatan, RTT dasar = jalur sungguhan.
#
#   tools/emu-bts.sh up <profil> [serial]     profil: edge | 3g | lte-lemah | 256
#   tools/emu-bts.sh rate <profil> [serial]   ganti profil tanpa membangun ulang
#   tools/emu-bts.sh stats [serial]           byte terkirim per arah (unduh, unggah)
#   tools/emu-bts.sh down [serial]
#
# Server uji di laptop terjangkau dari emulator di 10.0.2.2 dan ikut lewat BTS (DNS 10.0.2.3 tidak).
set -e
CMD=$1
case $CMD in up|rate) PROFILE=$2; SERIAL=${3:-emulator-5560} ;; *) SERIAL=${2:-emulator-5560} ;; esac
A="adb -s $SERIAL"

# laju unduh, laju unggah (kbit/s); antrean = BUF_S detik pada laju itu
case $PROFILE in
  edge) DOWN=200; UP=100 ;;
  3g) DOWN=1000; UP=384 ;;
  lte-lemah) DOWN=4000; UP=1000 ;;
  256) DOWN=256; UP=128 ;;
  "") ;;
  *) echo "profil tidak dikenal: $PROFILE"; exit 1 ;;
esac
BUF_S=5

$A root >/dev/null 2>&1 || true
sleep 1

shape() { # <dev> <kbit>
  limit=$(( $2 * 1000 / 8 * BUF_S )); [ $limit -lt 65536 ] && limit=65536
  # A root htb cannot be replaced by itself ("Invalid argument"): add it only if missing.
  echo "tc qdisc show dev $1 | grep -q 'htb 1:' || tc qdisc add dev $1 root handle 1: htb default 10
tc class replace dev $1 parent 1: classid 1:10 htb rate ${2}kbit ceil ${2}kbit
tc qdisc replace dev $1 parent 1:10 handle 10: bfifo limit $limit"
}

case $CMD in
up)
  $A shell sh <<EOF
set -e
ip link del vd0 2>/dev/null || true
ip link del vu0 2>/dev/null || true
[ -f /data/local/tmp/bts.pid ] && kill \$(cat /data/local/tmp/bts.pid) 2>/dev/null || true
# Namespace bts: dijaga hidup oleh sebuah proses sleep.
nohup unshare -n sleep 2147483647 >/dev/null 2>&1 &
echo \$! > /data/local/tmp/bts.pid
sleep 1
P=\$(cat /data/local/tmp/bts.pid)
B="nsenter -t \$P -n --"
ip link add vd0 type veth peer name vd1
ip link add vu0 type veth peer name vu1
ip link set vd1 netns \$P
ip link set vu1 netns \$P
ip addr add 10.77.0.1/30 dev vd0; ip link set vd0 up
ip addr add 10.77.1.1/30 dev vu0; ip link set vu0 up
\$B ip link set lo up
\$B ip addr add 10.77.0.2/30 dev vd1; \$B ip link set vd1 up
\$B ip addr add 10.77.1.2/30 dev vu1; \$B ip link set vu1 up
\$B ip route add default via 10.77.1.1 dev vu1
\$B sh -c 'echo 1 > /proc/sys/net/ipv4/ip_forward; for f in /proc/sys/net/ipv4/conf/*/rp_filter; do echo 0 > \$f; done'
\$B iptables -t nat -A POSTROUTING -o vu1 -j MASQUERADE
echo 1 > /proc/sys/net/ipv4/ip_forward
for f in all vd0 vu0 wlan0; do echo 0 > /proc/sys/net/ipv4/conf/\$f/rp_filter; done
# Android -> bts: rute Wi-Fi (tabel wlan0) lewat vd0; server uji di laptop juga.
ip route replace default via 10.77.0.2 dev vd0 src 10.77.0.1 onlink table wlan0
ip route replace 10.0.2.2/32 via 10.77.0.2 dev vd0 src 10.77.0.1 onlink table wlan0
# bts -> internet: dari vu0 keluar wlan0, di-NAT.
ip route replace default via 10.0.2.2 dev wlan0 onlink table 1077
ip rule del iif vu0 lookup 1077 2>/dev/null || true
ip rule add iif vu0 lookup 1077 priority 9000
# Balasan yang sudah di-de-NAT ke 10.77.x: Android tidak memakai tabel main (rute veth ada di sana).
ip rule del to 10.77.0.0/16 lookup main 2>/dev/null || true
ip rule add to 10.77.0.0/16 lookup main priority 9001
iptables -t nat -D POSTROUTING -s 10.77.1.0/30 -o wlan0 -j MASQUERADE 2>/dev/null || true
iptables -t nat -A POSTROUTING -s 10.77.1.0/30 -o wlan0 -j MASQUERADE
iptables -D FORWARD -i vu0 -j ACCEPT 2>/dev/null || true
iptables -D FORWARD -o vu0 -j ACCEPT 2>/dev/null || true
iptables -I FORWARD -i vu0 -j ACCEPT
iptables -I FORWARD -o vu0 -j ACCEPT
\$B sh -c "$(shape vd1 $DOWN)"
\$B sh -c "$(shape vu1 $UP)"
EOF
  echo "BTS $PROFILE: unduh ${DOWN} kbit/s, unggah ${UP} kbit/s, antrean ${BUF_S} dtk"
  ;;
rate)
  $A shell sh <<EOF
P=\$(cat /data/local/tmp/bts.pid)
nsenter -t \$P -n -- sh -c "$(shape vd1 $DOWN)"
nsenter -t \$P -n -- sh -c "$(shape vu1 $UP)"
EOF
  echo "BTS $PROFILE: unduh ${DOWN} kbit/s, unggah ${UP} kbit/s"
  ;;
stats)
  $A shell 'P=$(cat /data/local/tmp/bts.pid); for d in vd1 vu1; do nsenter -t $P -n -- tc -s qdisc show dev $d | grep -m1 -o "Sent [0-9]* bytes"; done' | awk '{print $2}' | tr '\n' ' '; echo
  ;;
down)
  $A shell sh <<'EOF'
ip rule del iif vu0 lookup 1077 2>/dev/null
ip rule del to 10.77.0.0/16 lookup main 2>/dev/null
iptables -t nat -D POSTROUTING -s 10.77.1.0/30 -o wlan0 -j MASQUERADE 2>/dev/null
iptables -D FORWARD -i vu0 -j ACCEPT 2>/dev/null
iptables -D FORWARD -o vu0 -j ACCEPT 2>/dev/null
ip route replace default via 10.0.2.2 dev wlan0 table wlan0
ip route del 10.0.2.2/32 table wlan0 2>/dev/null
ip link del vd0 2>/dev/null; ip link del vu0 2>/dev/null
[ -f /data/local/tmp/bts.pid ] && kill $(cat /data/local/tmp/bts.pid) 2>/dev/null
rm -f /data/local/tmp/bts.pid
true
EOF
  echo "BTS dicabut"
  ;;
*) sed -n 2,14p "$0"; exit 1 ;;
esac
