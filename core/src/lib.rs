//! Core logic for My Cards.
//!
//! Everything that isn't Android-specific lives here: the card model, SQLite
//! storage, barcode rendering and scanning, card background processing and
//! backups. The Android app talks to it through UniFFI-generated Kotlin.

mod backup;
mod barcode;
mod groups;
mod imaging;
mod model;
mod store;

pub use barcode::{BarcodeMatrix, ScanResult, decode_image, decode_luma, render_barcode};
pub use imaging::text_color_for;
pub use model::{
    Card, CardDraft, CardGroup, CodeFormat, StoreSuggestion, guess_format, suggest_stores,
};
pub use store::Wallet;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum WalletError {
    #[error("storage error: {reason}")]
    Storage { reason: String },
    #[error("image error: {reason}")]
    Image { reason: String },
    #[error("barcode error: {reason}")]
    Barcode { reason: String },
    #[error("backup error: {reason}")]
    Backup { reason: String },
    #[error("card {id} not found")]
    NotFound { id: i64 },
}

impl From<rusqlite::Error> for WalletError {
    fn from(e: rusqlite::Error) -> Self {
        WalletError::Storage {
            reason: e.to_string(),
        }
    }
}

impl From<std::io::Error> for WalletError {
    fn from(e: std::io::Error) -> Self {
        WalletError::Storage {
            reason: e.to_string(),
        }
    }
}

impl From<image::ImageError> for WalletError {
    fn from(e: image::ImageError) -> Self {
        WalletError::Image {
            reason: e.to_string(),
        }
    }
}

pub type Result<T> = std::result::Result<T, WalletError>;
