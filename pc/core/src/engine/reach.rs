//! Finding the phones again and keeping the link to each one up.
use super::*;

impl Engine {
    pub(super) fn tick(&self) {
        if self.places.1.swap(false, Relaxed) {
            self.poke();
            self.tell_phones()
        }
        let quiet = {
            let mut s = self.steer.lock().unwrap();
            if s.is_some_and(|t| t.elapsed() > Duration::from_secs(3)) {
                *s = None;
                true
            } else {
                false
            }
        };
        if quiet {
            self.desk.steering(false);
            self.poke()
        }
        // The markers vanish by themselves if the phone stops asking for them.
        let gone = {
            let mut a = self.aiming.lock().unwrap();
            let was = a.values().any(|x| x.1);
            for x in a.values_mut() {
                x.1 &= x.0.elapsed() < Duration::from_secs(4)
            }
            was && !a.values().any(|x| x.1)
        };
        if gone {
            let _ = self.desk.aim(false);
        }
        let old = {
            let mut p = self.pairing.lock().unwrap();
            if p.as_ref().is_some_and(|x| !x.offer.fresh() && x.asking.is_none()) {
                let run = p.as_ref().map_or(0, |x| x.run);
                *p = Some(Pairing {
                    run,
                    offer: Offer::new(self.me.print(), &self.desk.name()),
                    asking: None,
                    answer: None,
                });
                true
            } else {
                false
            }
        };
        if old {
            self.poke()
        }
        self.notices_tick();
        if self.moves.lock().unwrap().iter().any(|m| *m.state.lock().unwrap() == "go") {
            self.tell(json!({"t": "moves", "moves": self.moves_json()}))
        }
    }

    pub(super) async fn reach(
        &self,
        key: &[u8],
        last: Option<&str>,
        sweep: bool,
        wait: Duration,
    ) -> Option<SocketAddr> {
        let s = UdpSocket::bind("0.0.0.0:0").await.ok()?;
        let _ = s.set_broadcast(true);
        let (nonce, p) = find::probe(key);
        if let Some(ip) = last.and_then(|l| l.parse::<std::net::IpAddr>().ok()) {
            let _ = s.send_to(&p, (ip, self.find_port)).await;
        }
        // Asking a whole network can take seconds when nobody lives at most of its addresses, so answers are heard
        // while the questions still go out.
        let ask = async {
            for (i, mut t) in find::targets(sweep).into_iter().enumerate() {
                t.set_port(self.find_port);
                let _ = s.send_to(&p, t).await;
                if i % 32 == 31 {
                    sleep(Duration::from_millis(4)).await
                }
            }
        };
        tokio::pin!(ask);
        let mut asked = false;
        let mut end = tokio::time::Instant::now() + Duration::from_secs(20);
        let mut b = [0u8; 128];
        loop {
            let heard = tokio::select! {
                _ = &mut ask, if !asked => {
                    asked = true;
                    end = tokio::time::Instant::now() + wait;
                    continue;
                }
                r = tokio::time::timeout_at(end, s.recv_from(&mut b)) => r,
            };
            match heard {
                Ok(Ok((n, from))) => {
                    if let Some(port) = find::check_reply(key, &nonce, &b[..n]) {
                        return Some(SocketAddr::new(from.ip(), port));
                    }
                }
                // Windows reports "nobody there" for one address as an error on the socket. The others may still
                // answer.
                Ok(Err(_)) => sleep(Duration::from_millis(2)).await,
                Err(_) => return None,
            }
        }
    }

    /// Calls a phone. When it isn't `want`, it hears nothing: a phone that is greeted by its PC takes that for a new
    /// line and drops the one it has.
    pub(super) async fn call(&self, to: SocketAddr, want: Option<&str>, hello: Value) -> Result<(Tls, String)> {
        let c = timeout(Duration::from_secs(3), TcpStream::connect(to)).await.context("no answer")??;
        c.set_nodelay(true)?;
        let _ = socket2::SockRef::from(&c).set_tcp_keepalive(
            &socket2::TcpKeepalive::new().with_time(Duration::from_secs(60)).with_interval(Duration::from_secs(10)),
        );
        let mut t = timeout(Duration::from_secs(10), TlsAcceptor::from(self.tls.clone()).accept(c))
            .await
            .context("no answer")??;
        let print = t
            .get_ref()
            .1
            .peer_certificates()
            .and_then(|c| c.first())
            .map(|c| hex(&sha256(c)))
            .context("no certificate")?;
        if want.is_some_and(|w| w != print) {
            bail!(OTHER)
        }
        let mut h = hello;
        h["v"] = json!(1);
        h["name"] = json!(self.desk.name());
        frame::write(&mut t, &Frame::msg(h)).await?;
        Ok((t, print))
    }

    pub(super) async fn tend(self: Arc<Self>, id: String) {
        let mut round = 0u32;
        loop {
            let Some(p) = self.phone(&id) else { return };
            let mut to: Vec<SocketAddr> = vec![];
            if round % 2 == 0 {
                to.extend(self.cfg.lock().unwrap().addrs.iter().filter_map(|a| a.parse::<SocketAddr>().ok()))
            }
            let key = unb64(&p.find).unwrap_or_default();
            // Paired anew, awake again or on another network: then this search is the wrong one, and the next starts at
            // once.
            let found = tokio::select! {
                a = self.reach(&key, p.last.as_deref(), sweeps(round), Duration::from_millis(900)) => a,
                _ = self.woke.notified() => {
                    round = 0;
                    continue;
                }
            };
            if let Some(a) = found {
                to.insert(0, a)
            }
            for a in to {
                match self
                    .call(
                        a,
                        Some(&id),
                        json!({
                            "kind": "main",
                            "os": std::env::consts::OS,
                            "settings": self.told()
                        }),
                    )
                    .await
                {
                    Ok((t, _)) => {
                        let began = Instant::now();
                        if let Err(e) = self.clone().stay(&p, a, t).await {
                            self.tell(json!({"t": "log", "text": format!("{}: {e:#}", p.name)}))
                        }
                        round = if began.elapsed() > Duration::from_secs(5) { 0 } else { round };
                        break;
                    }
                    Err(e) if e.to_string() == OTHER => {}
                    Err(e) => self.tell(json!({"t": "log", "text": format!("{a}: {e:#}")})),
                }
            }
            round += 1;
            tokio::select! {
                _ = sleep(Duration::from_millis(if round < 30 { 700 } else { 2500 })) => {}
                _ = self.woke.notified() => {
                    round = 0
                }
            }
        }
    }

    pub(super) async fn stay(self: Arc<Self>, p: &Phone, addr: SocketAddr, t: Tls) -> Result<()> {
        let (mut r, mut w) = tokio::io::split(t);
        let hi = timeout(Duration::from_secs(8), files::message(&mut r)).await.context("the phone said nothing")??;
        if hi["t"] != "hello" {
            bail!("not a greeting")
        }
        let (tx, mut rx) = mpsc::unbounded_channel::<Frame>();
        let name =
            hi["name"].as_str().filter(|n| !n.is_empty()).unwrap_or(&p.name).chars().take(60).collect::<String>();
        let l = Arc::new(Live {
            tx: tx.clone(),
            addr,
            name: Mutex::new(name.clone()),
            may: Mutex::new(Value::Null),
            held: Default::default(),
            model: hi["model"].as_str().unwrap_or("").chars().take(60).collect(),
            awake: AtomicBool::new(false),
            since: now(),
            end: Notify::new(),
            battery: Mutex::new(Value::Null),
            notices: Mutex::new(Value::Null),
        });
        self.live.lock().unwrap().insert(p.id.clone(), l.clone());
        let _ = self.edit(|c| {
            if let Some(x) = c.phones.iter_mut().find(|x| x.id == p.id) {
                x.last = Some(addr.ip().to_string());
                x.name = name.clone()
            }
        });
        // Told once more, because something may have been switched since the greeting was sent.
        self.shared(&hi["share"]);
        let _ = tx.send(Frame::msg(json!({"t": "settings", "settings": self.told()})));
        self.poke();
        self.desk.note("here", &name);

        let heard = Arc::new(Mutex::new(Instant::now()));
        let writer = tokio::spawn(async move {
            while let Some(f) = rx.recv().await {
                frame::write(&mut w, &f).await?
            }
            anyhow::Ok(())
        });
        let mut reader = {
            let (e, l, heard, id) = (self.clone(), l.clone(), heard.clone(), p.id.clone());
            tokio::spawn(async move {
                let end = loop {
                    match frame::read(&mut r).await {
                        Ok(f) => {
                            *heard.lock().unwrap() = Instant::now();
                            match f {
                                Frame::Input(b) => match input::unpack(&b) {
                                    Ok(v) => e.steer(&v, &l),
                                    Err(x) => break x,
                                },
                                Frame::Msg(v, b) => {
                                    let e = e.clone();
                                    if v["t"] == "bye" {
                                        e.let_go(&l);
                                        e.forget(&id);
                                        break anyhow::anyhow!("unpaired on the phone");
                                    }
                                    e.hear(&id, &l, v, b)
                                }
                                Frame::Chunk(_) => break anyhow::anyhow!("a piece of a file in the wrong place"),
                            }
                        }
                        Err(x) => break x,
                    }
                };
                // Whatever the phone was holding down is let go.
                e.let_go(&l);
                end
            })
        };
        // When the phone was last asked something: one that steers without a pause is never quiet, but it has to hear
        // from here too.
        let mut asked: Option<Instant> = None;
        let mut spoke = Instant::now();
        let mut clock = std::time::SystemTime::now();
        let end = loop {
            tokio::select! {
                e = &mut reader => break e?,
                _ = l.end.notified() => break anyhow::anyhow!("closed here"),
                _ = sleep(Duration::from_secs(1)) => {
                    // A jump in the clock means this PC slept: check at once.
                    let t = std::time::SystemTime::now();
                    let slept = t.duration_since(clock).map(|d| d > Duration::from_secs(8)).unwrap_or(false);
                    clock = t;
                    let quiet = heard.lock().unwrap().elapsed();
                    let limit = if slept {
                        0
                    } else if l.awake.load(Relaxed) {
                        4
                    } else {
                        110
                    };
                    match asked {
                        Some(a) if *heard.lock().unwrap() > a => asked = None,
                        Some(a) if a.elapsed() > Duration::from_secs(if l.awake.load(Relaxed) { 5 } else { 12 }) => {
                            break anyhow::anyhow!("the phone went quiet")
                        }
                        None if quiet.as_secs() >= limit
                            || (quiet.as_secs() < 4 && spoke.elapsed().as_secs() >= 50) =>
                        {
                            let _ = l.tx.send(Frame::msg(json!({"t": "ping"})));
                            asked = Some(Instant::now());
                            spoke = Instant::now()
                        }
                        _ => {}
                    }
                }
            }
        };
        reader.abort();
        writer.abort();
        self.let_go(&l);
        {
            let mut m = self.live.lock().unwrap();
            if m.get(&p.id).is_some_and(|x| Arc::ptr_eq(x, &l)) {
                m.remove(&p.id);
            }
        }
        self.sides.lock().await.remove(&p.id);
        self.notices_left(&p.id);
        if self.live.lock().unwrap().is_empty() {
            if self.steer.lock().unwrap().take().is_some() {
                self.desk.steering(false)
            }
        }
        self.poke();
        self.desk.note("gone", &name);
        Err(end)
    }

    /// Lets go of every key and button this phone holds down here.
    pub(super) fn let_go(&self, l: &Live) {
        let mut h = l.held.lock().unwrap();
        let up = h.release();
        if !up.is_empty() {
            self.desk.input(&up)
        }
    }
}

/// When to ask every address nearby. Often at first. A phone that stays away for long is asked for about once a minute,
/// so no network takes this for snooping.
pub(super) fn sweeps(round: u32) -> bool {
    round % if round < 200 { 6 } else { 18 } == 2
}
