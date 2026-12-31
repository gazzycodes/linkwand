use super::*;

#[test]
fn names_from_outside_are_tamed() {
    for (a, b) in [
        ("a.txt", "a.txt"),
        ("../../etc/passwd", "passwd"),
        ("C:\\Windows\\x.dll", "x.dll"),
        ("con", "_con"),
        ("NUL.txt", "_NUL.txt"),
        ("COM1", "_COM1"),
        ("com10", "com10"),
        ("a:b?.jpg", "a_b_.jpg"),
        ("x. . ", "x"),
        ("", "_"),
        ("..", "_"),
        ("inv\u{202e}gpj.exe", "inv_gpj.exe"),
        ("日本.png", "日本.png"),
    ] {
        assert_eq!(clean(a), b, "{a}");
    }
    assert!(clean(&("x".repeat(400) + ".jpeg")).ends_with(".jpeg"));
    assert_eq!(clean(&"é".repeat(400)).chars().count(), 200);
    assert_eq!(clean_path("a/../../b\\c.txt"), PathBuf::from("a").join("b").join("c.txt"));
    assert_eq!(clean_path("/etc/x"), PathBuf::from("etc").join("x"));
}

#[tokio::test]
async fn batch_folders_resume_and_damage() {
    let a = tempfile::tempdir().unwrap();
    let b = tempfile::tempdir().unwrap();
    let ib = Into::all(b.path());
    std::fs::create_dir_all(a.path().join("trip/day 1")).unwrap();
    let big: Vec<u8> = (0..3_000_000u32).map(|i| (i * 7 % 251) as u8).collect();
    std::fs::write(a.path().join("trip/day 1/big.bin"), &big).unwrap();
    std::fs::write(a.path().join("trip/none.txt"), b"").unwrap();
    std::fs::write(a.path().join("one.txt"), b"one").unwrap();
    std::fs::write(b.path().join("one.txt"), b"mine").unwrap();
    std::fs::create_dir(b.path().join("trip")).unwrap();
    let items = gather(&[a.path().join("trip"), a.path().join("one.txt")]).unwrap();
    assert_eq!(items.items.len(), 3);
    let mut m = Memo::default();
    let (mut x, mut y) = tokio::io::duplex(1 << 20);
    let (p, q) = (Progress::default(), Progress::default());
    let (s, r) = tokio::join!(send(&mut x, &items, &p), receive(&mut y, &ib, &q, &mut m));
    s.unwrap();
    let r = r.unwrap();
    assert_eq!(r.len(), 3);
    assert_eq!(std::fs::read(b.path().join("trip (2)/day 1/big.bin")).unwrap(), big);
    assert_eq!(std::fs::read(b.path().join("one.txt")).unwrap(), b"mine");
    assert_eq!(std::fs::read(b.path().join("one (2).txt")).unwrap(), b"one");
    assert_eq!(p.done.load(Relaxed), p.total.load(Relaxed));
    assert_eq!(q.done.load(Relaxed), 3_000_003);

    // The link breaks half way; the second try sends only the rest.
    let mut m = Memo::default();
    let c = tempfile::tempdir().unwrap();
    let one = gather(&[a.path().join("trip/day 1/big.bin")]).unwrap();
    let ic = Into::all(c.path());
    let (mut x, mut y) = tokio::io::duplex(1 << 16);
    let (p, q) = (Progress::default(), Progress::default());
    {
        let s = send(&mut x, &one, &p);
        let r = receive(&mut y, &ic, &q, &mut m);
        tokio::pin!(s, r);
        loop {
            tokio::select! {
                biased;
                _ = &mut s => panic!(),
                _ = &mut r => panic!(),
                _ = tokio::time::sleep(Duration::from_micros(10)) => if q.done.load(Relaxed) > 1_000_000 { break },
            }
        }
    }
    drop((x, y));
    assert!(!c.path().join("big.bin").exists());
    let (mut x, mut y) = tokio::io::duplex(1 << 20);
    let (p2, q2) = (Progress::default(), Progress::default());
    let (s, r) = tokio::join!(send(&mut x, &one, &p2), receive(&mut y, &ic, &q2, &mut m));
    s.unwrap();
    r.unwrap();
    assert_eq!(std::fs::read(c.path().join("big.bin")).unwrap(), big);
    assert_eq!(std::fs::read_dir(c.path()).unwrap().count(), 1);

    // A spoiled half is noticed and thrown away.
    let mut m = Memo::default();
    let part = c.path().join(format!("big.bin.{:x}{:x}{PART}", one.items[0].size, one.items[0].mtime));
    std::fs::write(&part, vec![0u8; 500_000]).unwrap();
    let (mut x, mut y) = tokio::io::duplex(1 << 20);
    let (s, r) = tokio::join!(
        async {
            let r = send(&mut x, &one, &p2).await;
            drop(x);
            r
        },
        async {
            let r = receive(&mut y, &ic, &q2, &mut m).await;
            drop(y);
            r
        }
    );
    assert!(s.is_err() && r.is_err());
    assert!(!part.exists());
}

#[tokio::test]
async fn empty_folders_odd_names_and_what_stays_behind() {
    let a = tempfile::tempdir().unwrap();
    let b = tempfile::tempdir().unwrap();
    let box_ = a.path().join("box");
    let long = "l".repeat(150) + ".txt";
    std::fs::create_dir_all(box_.join("in/deeper/nothing")).unwrap();
    std::fs::create_dir_all(box_.join("void")).unwrap();
    std::fs::create_dir_all(a.path().join("alone")).unwrap();
    std::fs::create_dir(b.path().join("alone")).unwrap();
    for n in ["LICENSE", "naïve 日本 🙂.txt", "a & b (1) #% 'q'.tar.gz", ".hidden", &long] {
        std::fs::write(box_.join("in").join(n), n).unwrap();
    }
    std::fs::write(box_.join("goes.txt"), "x").unwrap();
    #[cfg(unix)]
    std::os::unix::fs::symlink(a.path(), box_.join("loop")).unwrap();
    let l = gather(&[box_.clone(), a.path().join("alone")]).unwrap();
    assert_eq!(l.items.len(), 6);
    assert_eq!(l.empty.len(), 3);
    if cfg!(unix) {
        assert_eq!(l.left, ["box/loop"])
    }
    std::fs::remove_file(box_.join("goes.txt")).unwrap(); // vanishes after the list was made
    let mut m = Memo::default();
    let ib = Into::all(b.path());
    let (mut x, mut y) = tokio::io::duplex(1 << 20);
    let (p, q) = (Progress::default(), Progress::default());
    let (s, r) = tokio::join!(send(&mut x, &l, &p), receive(&mut y, &ib, &q, &mut m));
    s.unwrap();
    assert_eq!(r.unwrap().len(), 5);
    for d in ["box/in/deeper/nothing", "box/void", "alone (2)"] {
        assert!(b.path().join(d).is_dir(), "{d}");
    }
    for n in ["LICENSE", "naïve 日本 🙂.txt", "a & b (1) #% 'q'.tar.gz", ".hidden", &long] {
        assert_eq!(std::fs::read_to_string(b.path().join("box/in").join(n)).unwrap(), n);
    }
    for n in [&p, &q] {
        let n = n.note.lock().unwrap().clone();
        assert!(n.contains("box/goes.txt"), "{n}");
        if cfg!(unix) {
            assert!(n.contains("box/loop"), "{n}")
        }
    }
    // Only a folder with nothing in it: it arrives, and it's what the PC can show afterwards.
    let l = gather(&[a.path().join("alone")]).unwrap();
    let mut m = Memo::default();
    let (mut x, mut y) = tokio::io::duplex(1 << 20);
    let (s, r) = tokio::join!(send(&mut x, &l, &p), receive(&mut y, &ib, &q, &mut m));
    s.unwrap();
    assert_eq!(r.unwrap(), [b.path().join("alone (3)")]);
}
