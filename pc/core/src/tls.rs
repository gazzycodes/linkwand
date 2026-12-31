//! TLS 1.3 with both sides showing a certificate. No authorities: a certificate counts only if its fingerprint is
//! known.
use crate::id::{sha256, Identity};
use anyhow::Result;
use rustls::{
    client::danger::HandshakeSignatureValid,
    crypto::{ring, verify_tls13_signature, CryptoProvider},
    pki_types::{CertificateDer, PrivatePkcs8KeyDer, UnixTime},
    server::danger::{ClientCertVerified, ClientCertVerifier},
    DigitallySignedStruct, DistinguishedName, Error, ServerConfig, SignatureScheme,
};
use std::sync::Arc;

type Allowed = Arc<dyn Fn(&[u8; 32]) -> bool + Send + Sync>;

struct Known {
    allowed: Allowed,
    provider: Arc<CryptoProvider>,
}

impl std::fmt::Debug for Known {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Known")
    }
}

impl ClientCertVerifier for Known {
    fn root_hint_subjects(&self) -> &[DistinguishedName] {
        &[]
    }

    fn verify_client_cert(
        &self,
        c: &CertificateDer<'_>,
        _: &[CertificateDer<'_>],
        _: UnixTime,
    ) -> Result<ClientCertVerified, Error> {
        if (self.allowed)(&sha256(c)) {
            Ok(ClientCertVerified::assertion())
        } else {
            Err(Error::General("this phone is not paired".into()))
        }
    }

    fn verify_tls12_signature(
        &self,
        _: &[u8],
        _: &CertificateDer<'_>,
        _: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        Err(Error::General("TLS 1.3 only".into()))
    }

    /// The phone proves here that it holds the private key, not just a copy of the certificate.
    fn verify_tls13_signature(
        &self,
        m: &[u8],
        c: &CertificateDer<'_>,
        s: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        verify_tls13_signature(m, c, s, &self.provider.signature_verification_algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.provider.signature_verification_algorithms.supported_schemes()
    }
}

pub fn config(me: &Identity, allowed: Allowed) -> Result<Arc<ServerConfig>> {
    #[allow(deprecated)]
    let provider = Arc::new(ring::default_provider());
    let mut c = ServerConfig::builder_with_provider(provider.clone())
        .with_protocol_versions(&[&rustls::version::TLS13])?
        .with_client_cert_verifier(Arc::new(Known { allowed, provider }))
        .with_single_cert(
            vec![CertificateDer::from(me.cert.clone())],
            PrivatePkcs8KeyDer::from(me.key.clone()).into(),
        )?;
    // No resumption: every link proves both keys again, so an unpaired phone can't come back on an old ticket.
    c.session_storage = Arc::new(rustls::server::NoServerSessionStorage {});
    c.send_tls13_tickets = 0;
    c.max_early_data_size = 0;
    Ok(Arc::new(c))
}
