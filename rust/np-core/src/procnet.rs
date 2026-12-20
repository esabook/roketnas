//! Which app owns a flow, on Android before 10: from `/proc/net/{tcp,tcp6,udp,udp6}`, as
//! NetGuard did. `ConnectivityManager.getConnectionOwnerUid` (API 29) answers the same
//! question; from Android 10 on apps may no longer read these files.
//!
//! A line: `sl local_address rem_address st tx:rx tr:when retrnsmt uid timeout inode ...`,
//! with addresses as hex words in the kernel's byte order (`0100007F:0050` is 127.0.0.1:80 on
//! a little-endian phone). A Java socket is often a dual-stack IPv6 one, so an IPv4 flow is
//! looked for in the `6` files too, as `::ffff:a.b.c.d`.

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

/// The uid of the socket with these two ends (the app's end first), or -1.
///
/// TCP must match both ends. A UDP socket is often not connected (remote `0.0.0.0:0`) and bound
/// to any address: it matches by its port, a connected one or one bound to the app's address
/// before others.
pub fn owner_uid(proto: u8, app: SocketAddr, remote: SocketAddr) -> i32 {
    let (four, six) = match proto {
        6 => ("/proc/net/tcp", "/proc/net/tcp6"),
        17 => ("/proc/net/udp", "/proc/net/udp6"),
        _ => return -1,
    };
    let files: &[&str] = if app.is_ipv4() { &[four, six] } else { &[six] };
    let mut best: Option<(u8, i32)> = None;
    for path in files {
        let Ok(text) = std::fs::read_to_string(path) else { continue };
        if let Some(found) = find(&text, proto, app, remote) {
            if best.is_none_or(|b| found.0 > b.0) {
                best = Some(found);
            }
            if found.0 == EXACT {
                break;
            }
        }
    }
    best.map_or(-1, |b| b.1)
}

/// How well a socket matches: both ends, or for UDP the app's port with its address or any.
const EXACT: u8 = 3;

/// The best match in one file's text: (how well, uid).
fn find(text: &str, proto: u8, app: SocketAddr, remote: SocketAddr) -> Option<(u8, i32)> {
    let mut best: Option<(u8, i32)> = None;
    for line in text.lines().skip(1) {
        let mut cols = line.split_whitespace();
        let (Some(_), Some(local), Some(rem), Some(state)) = (cols.next(), cols.next(), cols.next(), cols.next())
        else {
            continue;
        };
        // A socket its app closed (TIME_WAIT 06, CLOSE 07) is the kernel's now, listed as root's:
        // an app that connects again from the same port is the live one.
        if proto == 6 && (state == "06" || state == "07") {
            continue;
        }
        let Some(uid) = cols.nth(3).and_then(|u| u.parse::<i32>().ok()) else { continue };
        let (Some(local), Some(rem)) = (parse(local), parse(rem)) else { continue };
        if local.port() != app.port() {
            continue;
        }
        let score = if same(local.ip(), app.ip()) && rem.port() == remote.port() && same(rem.ip(), remote.ip()) {
            EXACT
        } else if proto != 17 {
            continue;
        } else if rem.port() != 0 {
            continue; // connected elsewhere
        } else if same(local.ip(), app.ip()) {
            2
        } else if local.ip().is_unspecified() || is_mapped_any(local.ip()) {
            1
        } else {
            continue;
        };
        if best.is_none_or(|b| score > b.0) {
            best = Some((score, uid));
        }
        if score == EXACT {
            break;
        }
    }
    best
}

/// Equal, counting `::ffff:a.b.c.d` as `a.b.c.d`.
fn same(a: IpAddr, b: IpAddr) -> bool {
    canonical(a) == canonical(b)
}

fn canonical(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V6(v6) => v6.to_ipv4_mapped().map_or(ip, IpAddr::V4),
        v4 => v4,
    }
}

fn is_mapped_any(ip: IpAddr) -> bool {
    canonical(ip).is_unspecified()
}

/// `0100007F:0050` or 32 hex digits and a port: four words in the kernel's (native) order.
fn parse(s: &str) -> Option<SocketAddr> {
    let (addr, port) = s.split_once(':')?;
    let port = u16::from_str_radix(port, 16).ok()?;
    let word = |i: usize| u32::from_str_radix(addr.get(i * 8..i * 8 + 8)?, 16).ok().map(u32::to_ne_bytes);
    let ip = match addr.len() {
        8 => IpAddr::V4(Ipv4Addr::from(word(0)?)),
        32 => {
            let mut b = [0u8; 16];
            for i in 0..4 {
                b[i * 4..i * 4 + 4].copy_from_slice(&word(i)?);
            }
            IpAddr::V6(Ipv6Addr::from(b))
        }
        _ => return None,
    };
    Some(SocketAddr::new(ip, port))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::{TcpListener, TcpStream, UdpSocket};

    fn me() -> i32 {
        // SAFETY: no arguments, cannot fail.
        unsafe { libc::getuid() as i32 }
    }

    /// `cargo test --release -- --ignored --nocapture procnet_cost`: one lookup against this
    /// host's sockets (a phone has a few hundred).
    #[test]
    #[ignore]
    fn procnet_cost() {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        // Accepted as they come: the listen backlog is smaller than 300.
        let conns: Vec<_> = (0..300)
            .map(|_| (TcpStream::connect(server.local_addr().unwrap()).unwrap(), server.accept().unwrap().0))
            .collect();
        let c = &conns[150].0;
        let t = std::time::Instant::now();
        for _ in 0..100 {
            assert_eq!(owner_uid(6, c.local_addr().unwrap(), c.peer_addr().unwrap()), me());
        }
        println!("{} us per lookup, 600 sockets", t.elapsed().as_micros() / 100);
    }

    #[test]
    fn the_kernels_hex_is_read() {
        let a = parse("0100007F:0050").unwrap();
        assert_eq!(a, "127.0.0.1:80".parse().unwrap(), "little-endian words");
        let b = parse("0000000000000000FFFF00000100007F:1F90").unwrap();
        assert_eq!(canonical(b.ip()), a.ip());
        assert!(parse("zz:1").is_none());
    }

    #[test]
    fn a_tcp_connections_owner_is_found_by_both_ends() {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let c = TcpStream::connect(server.local_addr().unwrap()).unwrap();
        let (app, remote) = (c.local_addr().unwrap(), c.peer_addr().unwrap());
        assert_eq!(owner_uid(6, app, remote), me());
        let elsewhere = SocketAddr::new(remote.ip(), remote.port().wrapping_add(1));
        assert_eq!(owner_uid(6, app, elsewhere), -1, "the other end must match too");
    }

    #[test]
    fn an_ipv4_flow_on_a_dual_stack_socket_is_found() {
        let Ok(server) = TcpListener::bind("[::]:0") else { return }; // no IPv6 on this host
        let port = server.local_addr().unwrap().port();
        let c = TcpStream::connect(("127.0.0.1", port)).unwrap();
        let (_accepted, _) = server.accept().unwrap();
        // The server's end, as an IPv4 flow would name it: only tcp6 has it, as ::ffff:.
        let (app, remote) = (SocketAddr::new("127.0.0.1".parse().unwrap(), port), c.local_addr().unwrap());
        assert_eq!(owner_uid(6, app, remote), me());
    }

    #[test]
    fn a_closed_connection_is_not_taken_for_the_owner() {
        let text = "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0100007F:1F90 0100007F:D431 06 00000000:00000000 03:00000F2F 00000000     0        0 0 3
   1: 0100007F:1F90 0100007F:D431 01 00000000:00000000 00:00000000 00000000 10123        0 4242 1";
        let (app, remote) = ("127.0.0.1:8080".parse().unwrap(), "127.0.0.1:54321".parse().unwrap());
        assert_eq!(find(text, 6, app, remote), Some((EXACT, 10123)));
    }

    #[test]
    fn an_unconnected_udp_socket_is_found_by_its_port() {
        let s = UdpSocket::bind("0.0.0.0:0").unwrap();
        let port = s.local_addr().unwrap().port();
        let app = SocketAddr::new("10.111.222.1".parse().unwrap(), port);
        assert_eq!(owner_uid(17, app, "8.8.8.8:53".parse().unwrap()), me());
        let c = UdpSocket::bind("127.0.0.1:0").unwrap();
        c.connect("127.0.0.1:9").unwrap();
        let other = "127.0.0.1:10".parse().unwrap();
        assert_eq!(owner_uid(17, c.local_addr().unwrap(), other), -1, "connected elsewhere");
        assert_eq!(owner_uid(17, c.local_addr().unwrap(), "127.0.0.1:9".parse().unwrap()), me());
    }
}
