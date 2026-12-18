#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

use aes_gcm::aead::{Aead, KeyInit, OsRng};
use aes_gcm::{AeadCore, Aes256Gcm, Nonce};
use sha2::{Digest, Sha256};
use zeroize::Zeroizing;

use crate::error::{CoreError, CoreResult};

pub const AES_KEY_LEN: usize = 32;
pub const NONCE_LEN: usize = 12;
const MIN_SEALED_LEN: usize = NONCE_LEN + 16; // nonce + GCM tag

/// Encrypts `plain` with AES-256-GCM using a 32-byte key and a random 12-byte nonce.
/// Output layout: `[12-byte nonce][ciphertext + 16-byte authentication tag]`.
///
/// The `aes-gcm` crate is compiled with the `zeroize` feature so the expanded AES-256 key schedule
/// and GHASH subkey inside [`Aes256Gcm`] are cleared on drop alongside the caller key copy.
pub fn encrypt(master_key: &[u8], plain: &[u8]) -> CoreResult<Vec<u8>> {
    let key_buf = copy_and_validate_key(master_key)?;
    let cipher = Aes256Gcm::new_from_slice(&*key_buf).map_err(|_| CoreError::BadRequest {
        detail: "invalid AES-256 key length".to_owned(),
    })?;
    drop(key_buf);

    let nonce = Aes256Gcm::generate_nonce(&mut OsRng);
    let ciphertext = cipher
        .encrypt(&nonce, plain)
        .map_err(|_| CoreError::Internal {
            detail: "AES-256-GCM encryption failed".to_owned(),
        })?;

    let mut out = Vec::with_capacity(NONCE_LEN + ciphertext.len());
    out.extend_from_slice(&nonce);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// Decrypts payload produced by [`encrypt`]. Validates key length and authentication tag.
pub fn decrypt(master_key: &[u8], sealed: &[u8]) -> CoreResult<Vec<u8>> {
    if sealed.len() < MIN_SEALED_LEN {
        return Err(CoreError::BadRequest {
            detail: format!(
                "sealed payload too short: expected at least {MIN_SEALED_LEN} bytes, got {}",
                sealed.len()
            ),
        });
    }
    let key_buf = copy_and_validate_key(master_key)?;
    let cipher = Aes256Gcm::new_from_slice(&*key_buf).map_err(|_| CoreError::BadRequest {
        detail: "invalid AES-256 key length".to_owned(),
    })?;
    drop(key_buf);

    let (nonce_bytes, ciphertext) = sealed.split_at(NONCE_LEN);
    let nonce = Nonce::from_slice(nonce_bytes);
    cipher
        .decrypt(nonce, ciphertext)
        .map_err(|_| CoreError::BadRequest {
            detail: "decryption failed: invalid key or corrupted ciphertext".to_owned(),
        })
}

/// Returns lowercase hex-encoded SHA-256 digest.
pub fn sha256_hex(data: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(data);
    hex::encode(hasher.finalize())
}

fn copy_and_validate_key(key: &[u8]) -> CoreResult<Zeroizing<[u8; AES_KEY_LEN]>> {
    if key.len() != AES_KEY_LEN {
        return Err(CoreError::BadRequest {
            detail: format!(
                "master key must be {AES_KEY_LEN} bytes for AES-256-GCM, got {}",
                key.len()
            ),
        });
    }
    let mut buf = Zeroizing::new([0u8; AES_KEY_LEN]);
    buf.copy_from_slice(key);
    Ok(buf)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip_and_unique_nonces() {
        let key = [0x42u8; AES_KEY_LEN];
        let msg = b"secret api key payload with unicode \xF0\x9F\x9A\x80";
        let c1 = encrypt(&key, msg).unwrap();
        let c2 = encrypt(&key, msg).unwrap();
        assert_ne!(c1, c2);
        assert_eq!(c1.len(), NONCE_LEN + msg.len() + 16);
        assert_eq!(decrypt(&key, &c1).unwrap(), msg);
        assert_eq!(decrypt(&key, &c2).unwrap(), msg);
    }

    #[test]
    fn round_trip_empty_plaintext() {
        let key = [0x11u8; AES_KEY_LEN];
        let sealed = encrypt(&key, b"").unwrap();
        assert_eq!(sealed.len(), MIN_SEALED_LEN);
        assert!(decrypt(&key, &sealed).unwrap().is_empty());
    }

    #[test]
    fn rejects_wrong_key_and_tampered_data() {
        let key = [0x01u8; AES_KEY_LEN];
        let wrong = [0x02u8; AES_KEY_LEN];
        let mut sealed = encrypt(&key, b"hello").unwrap();

        assert!(matches!(
            decrypt(&wrong, &sealed),
            Err(CoreError::BadRequest { .. })
        ));

        let last = sealed.len() - 1;
        sealed[last] ^= 0xFF;
        assert!(matches!(
            decrypt(&key, &sealed),
            Err(CoreError::BadRequest { .. })
        ));

        sealed[last] ^= 0xFF;
        sealed[0] ^= 0x01; // tamper nonce
        assert!(matches!(
            decrypt(&key, &sealed),
            Err(CoreError::BadRequest { .. })
        ));
    }

    #[test]
    fn rejects_invalid_key_and_short_ciphertext() {
        assert!(matches!(
            encrypt(&[0u8; 16], b"x"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            encrypt(&[0u8; 64], b"x"),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            decrypt(&[0u8; 16], &[0u8; 32]),
            Err(CoreError::BadRequest { .. })
        ));
        assert!(matches!(
            decrypt(&[0u8; AES_KEY_LEN], &[0u8; MIN_SEALED_LEN - 1]),
            Err(CoreError::BadRequest { .. })
        ));
    }

    #[test]
    fn sha256_matches_known_vectors() {
        assert_eq!(
            sha256_hex(b""),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }
}
