//! Pairing: the code on the screen, the phone that scans it, and the yes on both sides.
use super::*;

impl Engine {
    pub fn pair_start(self: &Arc<Self>) {
        let run = self.next.fetch_add(1, Relaxed);
        let fresh = {
            let mut p = self.pairing.lock().unwrap();
            if p.is_some() {
                false
            } else {
                *p = Some(Pairing {
                    run,
                    offer: Offer::new(self.me.print(), &self.desk.name()),
                    asking: None,
                    answer: None,
                });
                true
            }
        };
        if fresh {
            let e = self.clone();
            self.rt.spawn(async move {
                let mut round = 0u32;
                loop {
                    let Some(o) = e.pairing.lock().unwrap().as_ref().filter(|p| p.run == run).map(|p| p.offer.clone())
                    else {
                        return;
                    };
                    let mut to: Vec<SocketAddr> = if round % 2 == 0 {
                        e.cfg.lock().unwrap().addrs.iter().filter_map(|a| a.parse().ok()).collect()
                    } else {
                        vec![]
                    };
                    if let Some(a) = e.reach(&o.find_key(), None, round % 4 == 1, Duration::from_millis(500)).await {
                        to.insert(0, a)
                    }
                    for a in to {
                        match e.clone().meet(&o, a).await {
                            Ok(true) => {
                                *e.pairing.lock().unwrap() = None;
                                e.poke();
                                return;
                            }
                            Ok(false) => {}
                            Err(x) => e.tell(json!({"t": "log", "text": format!("pairing {a}: {x:#}")})),
                        }
                    }
                    round += 1;
                    sleep(Duration::from_millis(250)).await
                }
            });
        }
        self.poke()
    }

    pub fn pair_stop(&self) {
        *self.pairing.lock().unwrap() = None;
        self.poke()
    }

    pub fn pair_answer(&self, yes: bool) {
        if let Some(a) = self.pairing.lock().unwrap().as_mut().and_then(|p| p.answer.take()) {
            let _ = a.send(yes);
        }
    }

    pub(super) async fn meet(self: Arc<Self>, o: &Offer, a: SocketAddr) -> Result<bool> {
        let (mut t, who) = self.call(a, None, json!({"kind": "pair"})).await?;
        let v = timeout(Duration::from_secs(10), files::message(&mut t)).await.context("the phone said nothing")??;
        let print: Vec<u8> = (0..32).map(|i| u8::from_str_radix(&who[i * 2..i * 2 + 2], 16).unwrap()).collect();
        if v["t"] != "pair" || !o.check(&print, &unb64(v["proof"].as_str().unwrap_or(""))?) {
            let _ = frame::write(
                &mut t,
                &Frame::msg(json!({
                    "t": "pair",
                    "ok": false,
                    "err": "That code is no longer good. Scan the new one."
                })),
            )
            .await;
            bail!("wrong code")
        }
        let find = unb64(v["find"].as_str().unwrap_or(""))?;
        if find.len() != 32 {
            bail!("no key")
        }
        let short =
            |k: &str| v[k].as_str().unwrap_or("").chars().filter(|c| !c.is_control()).take(60).collect::<String>();
        let (name, model) = (short("name"), short("model"));
        let rx = {
            let mut p = self.pairing.lock().unwrap();
            let Some(p) = p.as_mut().filter(|p| p.offer.secret == o.secret && p.asking.is_none()) else {
                bail!("too late")
            };
            let (tx, rx) = oneshot::channel();
            p.asking = Some((name.clone(), model.clone()));
            p.answer = Some(tx);
            rx
        };
        self.poke();
        self.tell(json!({"t": "asking", "name": name}));
        self.desk.note("asking", &name);
        // The person at the PC says yes. The phone hanging up counts as no.
        let yes = {
            let mut b = [0u8; 1];
            tokio::select! {
                a = rx => a.unwrap_or(false),
                _ = sleep(Duration::from_secs(90)) => false,
                _ = tokio::io::AsyncReadExt::read(&mut t, &mut b) => false,
            }
        };
        // Used once, whatever the answer was.
        if let Some(p) = self.pairing.lock().unwrap().as_mut() {
            *p = Pairing {
                run: p.run,
                offer: Offer::new(self.me.print(), &self.desk.name()),
                asking: None,
                answer: None,
            }
        }
        self.poke();
        if !yes {
            let _ =
                frame::write(&mut t, &Frame::msg(json!({"t": "pair", "ok": false, "err": "The PC said no."}))).await;
            return Ok(false);
        }
        let p = Phone { id: who.clone(), name, model, find: b64(&find), last: Some(a.ip().to_string()), since: now() };
        let known = self.phone(&who).is_some();
        self.edit(|c| {
            c.phones.retain(|x| x.id != p.id);
            c.phones.push(p)
        })?;
        frame::write(&mut t, &Frame::msg(json!({"t": "pair", "ok": true, "name": self.desk.name()}))).await?;
        let _ = timeout(Duration::from_secs(3), files::message(&mut t)).await;
        if known {
            self.woke.notify_waiters()
        } else {
            self.rt.spawn(self.clone().tend(who));
        }
        Ok(true)
    }
}

pub(super) struct Pairing {
    /// Which search it belongs to. Closed and opened again there is a new one, and the old one ends.
    pub(super) run: u64,
    pub(super) offer: Offer,
    pub(super) asking: Option<(String, String)>,
    pub(super) answer: Option<oneshot::Sender<bool>>,
}
