//! Backups: a single JSON file with all cards and their background images
//! (base64), so it survives a phone reset or a move to a new phone.

use base64::Engine;
use base64::engine::general_purpose::STANDARD as B64;
use serde::{Deserialize, Serialize};

use crate::model::{CardDraft, CodeFormat};
use crate::store::Wallet;
use crate::{Result, WalletError};

const BACKUP_VERSION: u32 = 1;

#[derive(Serialize, Deserialize)]
struct BackupFile {
    app: String,
    version: u32,
    cards: Vec<BackupCard>,
}

#[derive(Serialize, Deserialize)]
struct BackupCard {
    name: String,
    number: String,
    format: CodeFormat,
    background_color: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    background_jpeg: Option<String>,
    #[serde(default)]
    note: String,
    #[serde(default)]
    favorite: bool,
    #[serde(default)]
    created: i64,
    #[serde(default = "yes")]
    show_name: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    group: Option<String>,
}

fn yes() -> bool {
    true
}

fn backup_err(e: impl std::fmt::Display) -> WalletError {
    WalletError::Backup {
        reason: e.to_string(),
    }
}

#[uniffi::export]
impl Wallet {
    /// Serialize every card (with images) into a backup file.
    pub fn export_backup(&self) -> Result<Vec<u8>> {
        let groups: std::collections::HashMap<i64, String> = self
            .list_groups()?
            .into_iter()
            .map(|g| (g.id, g.name))
            .collect();
        let mut cards = Vec::new();
        for card in self.list_cards()? {
            let background_jpeg = match &card.background_image {
                Some(name) => {
                    let path = self.background_path(name.clone())?;
                    std::fs::read(path).ok().map(|b| B64.encode(b))
                }
                None => None,
            };
            cards.push(BackupCard {
                name: card.name,
                number: card.number,
                format: card.format,
                background_color: card.background_color,
                background_jpeg,
                note: card.note,
                favorite: card.favorite,
                created: card.created,
                show_name: card.show_name,
                group: card.group_id.and_then(|g| groups.get(&g).cloned()),
            });
        }
        let file = BackupFile {
            app: "my-cards".into(),
            version: BACKUP_VERSION,
            cards,
        };
        serde_json::to_vec_pretty(&file).map_err(backup_err)
    }

    /// Add the cards from a backup. Cards already in the wallet (same number
    /// and format) are skipped. Returns how many were added.
    pub fn import_backup(&self, data: Vec<u8>) -> Result<u32> {
        let file: BackupFile = serde_json::from_slice(&data).map_err(backup_err)?;
        if file.version > BACKUP_VERSION {
            return Err(backup_err(
                "this backup was made by a newer version of the app",
            ));
        }
        let existing: std::collections::HashSet<(String, CodeFormat)> = self
            .list_cards()?
            .into_iter()
            .map(|c| (c.number, c.format))
            .collect();
        let mut added = 0;
        for c in file.cards {
            if existing.contains(&(c.number.clone(), c.format)) {
                continue;
            }
            let background_image = match c.background_jpeg {
                Some(b64) => {
                    let bytes = B64.decode(b64).map_err(backup_err)?;
                    // Re-encode to make sure it's a real image before storing it.
                    let img = image::load_from_memory(&bytes)?;
                    Some(self.write_background(&crate::imaging::encode_jpeg(&img)?)?)
                }
                None => None,
            };
            let draft = CardDraft {
                name: c.name,
                number: c.number,
                format: c.format,
                background_color: c.background_color,
                background_image,
                // Originals aren't in backups (to keep them small), so the
                // imported card can't be re-cropped; picking the image again can.
                background_source: None,
                crop_zoom: 1.0,
                crop_x: 0.5,
                crop_y: 0.5,
                show_name: c.show_name,
                note: c.note,
                favorite: c.favorite,
                group_id: match &c.group {
                    Some(name) => crate::groups::group_id_for_name(self, name)?,
                    None => None,
                },
            };
            let created = if c.created > 0 {
                c.created
            } else {
                crate::store::now_ms()
            };
            self.insert_card(&draft, created)?;
            added += 1;
        }
        Ok(added)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn export_import_roundtrip() {
        let a = tempfile::tempdir().unwrap();
        let w = Wallet::open(a.path().to_string_lossy().into()).unwrap();
        let img = image::RgbImage::from_pixel(800, 600, image::Rgb([10, 20, 30]));
        let mut png = std::io::Cursor::new(Vec::new());
        image::DynamicImage::ImageRgb8(img)
            .write_to(&mut png, image::ImageFormat::Png)
            .unwrap();
        let bg = w
            .import_background(png.into_inner(), 1.0, 0.5, 0.5)
            .unwrap();
        w.add_card(CardDraft {
            name: "Library".into(),
            number: "LIB-0042".into(),
            format: CodeFormat::Code128,
            background_color: 0xFF336699,
            background_image: Some(bg),
            background_source: None,
            crop_zoom: 1.0,
            crop_x: 0.5,
            crop_y: 0.5,
            show_name: false,
            note: "pin 1234 at the desk".into(),
            favorite: true,
            group_id: Some(w.add_group("Culture".into()).unwrap().id),
        })
        .unwrap();
        let backup = w.export_backup().unwrap();

        let b = tempfile::tempdir().unwrap();
        let w2 = Wallet::open(b.path().to_string_lossy().into()).unwrap();
        assert_eq!(w2.import_backup(backup.clone()).unwrap(), 1);
        assert_eq!(w2.import_backup(backup).unwrap(), 0, "duplicates skipped");
        let cards = w2.list_cards().unwrap();
        assert_eq!(cards[0].name, "Library");
        assert!(cards[0].favorite);
        assert!(!cards[0].show_name);
        let groups = w2.list_groups().unwrap();
        assert_eq!(groups[0].name, "Culture");
        assert_eq!(cards[0].group_id, Some(groups[0].id));
        assert_eq!(cards[0].text_color, 0xFFFFFFFF);
        let path = w2
            .background_path(cards[0].background_image.clone().unwrap())
            .unwrap();
        assert!(std::path::Path::new(&path).exists());

        assert!(w2.import_backup(b"not json".to_vec()).is_err());
    }
}
