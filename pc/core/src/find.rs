//! Finding the phone on the network. The PC asks, the phone answers, and only for a shared key.
//! The PC never opens a port: it always calls the phone, so Windows Firewall has nothing to ask about.
use crate::id::{random, same, tag};
use std::net::{IpAddr, Ipv4Addr, SocketAddr};

pub const PORT: u16 = 47110;
const MAGIC: &[u8; 4] = b"SDK1";

/// `SDK1 | 1 | nonce(16) | tag(16)`
pub fn probe(key: &[u8]) -> ([u8; 16], Vec<u8>) {
    let n: [u8; 16] = random();
    let mut o = MAGIC.to_vec();
    o.push(1);
    o.extend_from_slice(&n);
    o.extend_from_slice(&tag(key, &[b"probe", &n])[..16]);
    (n, o)
}

pub fn check_probe(key: &[u8], b: &[u8]) -> Option<[u8; 16]> {
    if b.len() != 37 || &b[..4] != MAGIC || b[4] != 1 {
        return None;
    }
    let n: [u8; 16] = b[5..21].try_into().ok()?;
    same(&tag(key, &[b"probe", &n])[..16], &b[21..]).then_some(n)
}

/// `SDK1 | 2 | nonce(16) | tcp port(2) | tag(16)`
pub fn reply(key: &[u8], nonce: &[u8; 16], port: u16) -> Vec<u8> {
    let p = port.to_be_bytes();
    let mut o = MAGIC.to_vec();
    o.push(2);
    o.extend_from_slice(nonce);
    o.extend_from_slice(&p);
    o.extend_from_slice(&tag(key, &[b"reply", nonce, &p])[..16]);
    o
}

pub fn check_reply(key: &[u8], nonce: &[u8; 16], b: &[u8]) -> Option<u16> {
    if b.len() != 39 || &b[..4] != MAGIC || b[4] != 2 || &b[5..21] != nonce {
        return None;
    }
    let p = [b[21], b[22]];
    same(&tag(key, &[b"reply", nonce, &p])[..16], &b[23..]).then(|| u16::from_be_bytes(p)).filter(|p| *p != 0)
}

/// Every address worth asking: broadcast on each network, and with `sweep` each address of small networks one by one,
/// because many routers drop broadcasts.
pub fn targets(sweep: bool) -> Vec<SocketAddr> {
    let mut out = vec![SocketAddr::from((Ipv4Addr::BROADCAST, PORT))];
    for i in if_addrs::get_if_addrs().unwrap_or_default() {
        let if_addrs::IfAddr::V4(a) = i.addr else { continue };
        if a.ip.is_loopback() {
            continue;
        }
        if let Some(b) = a.broadcast {
            out.push(SocketAddr::new(IpAddr::V4(b), PORT))
        }
        if sweep && !a.ip.is_link_local() {
            // At most the 254 neighbours, even on a wide network.
            let base = u32::from(a.ip) & 0xffff_ff00;
            out.extend(
                (1..255)
                    .map(|n| Ipv4Addr::from(base | n))
                    .filter(|x| *x != a.ip)
                    .map(|x| SocketAddr::new(IpAddr::V4(x), PORT)),
            );
        }
    }
    out.dedup();
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_the_right_key_is_answered() {
        let (n, p) = probe(b"k");
        assert_eq!(check_probe(b"k", &p), Some(n));
        assert_eq!(check_probe(b"x", &p), None);
        let r = reply(b"k", &n, 5123);
        assert_eq!(check_reply(b"k", &n, &r), Some(5123));
        assert_eq!(check_reply(b"x", &n, &r), None);
        assert_eq!(check_reply(b"k", &[0; 16], &r), None);
        for i in 0..r.len() {
            let mut b = r.clone();
            b[i] ^= 1;
            assert_eq!(check_reply(b"k", &n, &b), None, "byte {i}");
        }
    }
}
