use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::{Connection, OptionalExtension, Row, params};

use crate::barcode::normalize_number;
use crate::imaging::{crop_to_card, encode_jpeg, text_color_for, text_color_for_image};
use crate::model::{Card, CardDraft, CodeFormat};
use crate::{Result, WalletError};

const SCHEMA_VERSION: i64 = 1;
const BACKGROUNDS: &str = "backgrounds";

pub(crate) fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// The card wallet: one SQLite database plus a folder of background images.
#[derive(uniffi::Object)]
pub struct Wallet {
    pub(crate) conn: Mutex<Connection>,
    pub(crate) dir: PathBuf,
    counter: AtomicU64,
}

const CARD_COLUMNS: &str = "id, name, number, format, background_color, background_image, \
    text_color, note, favorite, use_count, last_used, created";

fn card_from_row(row: &Row) -> rusqlite::Result<Card> {
    Ok(Card {
        id: row.get(0)?,
        name: row.get(1)?,
        number: row.get(2)?,
        format: CodeFormat::from_key(&row.get::<_, String>(3)?),
        background_color: row.get::<_, i64>(4)? as u32,
        background_image: row.get(5)?,
        text_color: row.get::<_, i64>(6)? as u32,
        note: row.get(7)?,
        favorite: row.get(8)?,
        use_count: row.get(9)?,
        last_used: row.get(10)?,
        created: row.get(11)?,
    })
}

impl Wallet {
    pub(crate) fn db(&self) -> MutexGuard<'_, Connection> {
        // A panic while holding the lock can't leave SQLite half-written, so
        // recovering from poisoning is safe.
        self.conn.lock().unwrap_or_else(|p| p.into_inner())
    }

    pub(crate) fn backgrounds_dir(&self) -> PathBuf {
        self.dir.join(BACKGROUNDS)
    }

    fn safe_name(name: &str) -> Result<&str> {
        let ok = !name.is_empty()
            && name
                .chars()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | '.'))
            && !name.starts_with('.');
        if ok {
            Ok(name)
        } else {
            Err(WalletError::Image {
                reason: format!("invalid background name {name:?}"),
            })
        }
    }

    pub(crate) fn new_background_name(&self) -> String {
        let n = self.counter.fetch_add(1, Ordering::Relaxed);
        format!("bg-{}-{}.jpg", now_ms(), n)
    }

    pub(crate) fn write_background(&self, jpeg: &[u8]) -> Result<String> {
        let name = self.new_background_name();
        std::fs::write(self.backgrounds_dir().join(&name), jpeg)?;
        Ok(name)
    }

    fn compute_text_color(&self, draft: &CardDraft) -> u32 {
        if let Some(name) = &draft.background_image
            && let Ok(c) = self.background_text_color(name.clone())
        {
            return c;
        }
        text_color_for(draft.background_color)
    }

    fn migrate(conn: &Connection) -> Result<()> {
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version < 1 {
            conn.execute_batch(
                "CREATE TABLE IF NOT EXISTS cards (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL,
                    number TEXT NOT NULL,
                    format TEXT NOT NULL,
                    background_color INTEGER NOT NULL,
                    background_image TEXT,
                    text_color INTEGER NOT NULL,
                    note TEXT NOT NULL DEFAULT '',
                    favorite INTEGER NOT NULL DEFAULT 0,
                    use_count INTEGER NOT NULL DEFAULT 0,
                    last_used INTEGER NOT NULL DEFAULT 0,
                    created INTEGER NOT NULL
                );",
            )?;
        }
        conn.pragma_update(None, "user_version", SCHEMA_VERSION)?;
        Ok(())
    }

    fn query_cards(&self, order: &str) -> Result<Vec<Card>> {
        let db = self.db();
        let mut stmt = db.prepare(&format!(
            "SELECT {CARD_COLUMNS} FROM cards ORDER BY {order}"
        ))?;
        let cards = stmt
            .query_map([], card_from_row)?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(cards)
    }

    pub(crate) fn insert_card(&self, draft: &CardDraft, created: i64) -> Result<Card> {
        let text_color = self.compute_text_color(draft);
        let id = {
            let db = self.db();
            db.execute(
                "INSERT INTO cards (name, number, format, background_color, background_image,
                    text_color, note, favorite, created)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                params![
                    draft.name.trim(),
                    normalize_number(&draft.number, draft.format),
                    draft.format.key(),
                    draft.background_color as i64,
                    draft.background_image,
                    text_color as i64,
                    draft.note,
                    draft.favorite,
                    created,
                ],
            )?;
            db.last_insert_rowid()
        };
        self.get_card(id)?.ok_or(WalletError::NotFound { id })
    }

    pub(crate) fn open_at(dir: &Path) -> Result<Arc<Self>> {
        std::fs::create_dir_all(dir.join(BACKGROUNDS))?;
        let conn = Connection::open(dir.join("wallet.db"))?;
        conn.pragma_update(None, "journal_mode", "WAL")?;
        Self::migrate(&conn)?;
        Ok(Arc::new(Wallet {
            conn: Mutex::new(conn),
            dir: dir.to_path_buf(),
            counter: AtomicU64::new(0),
        }))
    }
}

#[uniffi::export]
impl Wallet {
    /// Open (or create) the wallet stored in `data_dir`.
    #[uniffi::constructor]
    pub fn open(data_dir: String) -> Result<Arc<Self>> {
        Self::open_at(Path::new(&data_dir))
    }

    /// All cards: favourites first, then alphabetical.
    pub fn list_cards(&self) -> Result<Vec<Card>> {
        self.query_cards("favorite DESC, name COLLATE NOCASE, id")
    }

    /// Cards ordered by how often/recently they're opened (for shortcuts).
    pub fn most_used_cards(&self, limit: u32) -> Result<Vec<Card>> {
        let mut cards = self.query_cards("use_count DESC, last_used DESC, id")?;
        cards.truncate(limit as usize);
        Ok(cards)
    }

    pub fn get_card(&self, id: i64) -> Result<Option<Card>> {
        let db = self.db();
        Ok(db
            .query_row(
                &format!("SELECT {CARD_COLUMNS} FROM cards WHERE id = ?1"),
                [id],
                card_from_row,
            )
            .optional()?)
    }

    pub fn add_card(&self, draft: CardDraft) -> Result<Card> {
        self.insert_card(&draft, now_ms())
    }

    pub fn update_card(&self, id: i64, draft: CardDraft) -> Result<Card> {
        let text_color = self.compute_text_color(&draft);
        let changed = self.db().execute(
            "UPDATE cards SET name = ?1, number = ?2, format = ?3, background_color = ?4,
                background_image = ?5, text_color = ?6, note = ?7, favorite = ?8
             WHERE id = ?9",
            params![
                draft.name.trim(),
                normalize_number(&draft.number, draft.format),
                draft.format.key(),
                draft.background_color as i64,
                draft.background_image,
                text_color as i64,
                draft.note,
                draft.favorite,
                id,
            ],
        )?;
        if changed == 0 {
            return Err(WalletError::NotFound { id });
        }
        self.get_card(id)?.ok_or(WalletError::NotFound { id })
    }

    pub fn delete_card(&self, id: i64) -> Result<()> {
        self.db().execute("DELETE FROM cards WHERE id = ?1", [id])?;
        self.cleanup_backgrounds()?;
        Ok(())
    }

    pub fn set_favorite(&self, id: i64, favorite: bool) -> Result<()> {
        self.db().execute(
            "UPDATE cards SET favorite = ?1 WHERE id = ?2",
            params![favorite, id],
        )?;
        Ok(())
    }

    /// Record that the card was shown at the till.
    pub fn mark_used(&self, id: i64) -> Result<()> {
        self.db().execute(
            "UPDATE cards SET use_count = use_count + 1, last_used = ?1 WHERE id = ?2",
            params![now_ms(), id],
        )?;
        Ok(())
    }

    /// Crop an image to card shape, store it, and return its file name to put
    /// in `CardDraft::background_image`. See `crop_to_card` for the parameters.
    pub fn import_background(
        &self,
        image_bytes: Vec<u8>,
        zoom: f32,
        center_x: f32,
        center_y: f32,
    ) -> Result<String> {
        let img = image::load_from_memory(&image_bytes)?;
        let card = crop_to_card(&img, zoom, center_x, center_y);
        self.write_background(&encode_jpeg(&card)?)
    }

    /// Absolute path of a stored background image.
    pub fn background_path(&self, name: String) -> Result<String> {
        let name = Self::safe_name(&name)?;
        Ok(self
            .backgrounds_dir()
            .join(name)
            .to_string_lossy()
            .into_owned())
    }

    /// Readable text colour for a stored background image.
    pub fn background_text_color(&self, name: String) -> Result<u32> {
        let path = self.background_path(name)?;
        let img = image::open(path)?;
        Ok(text_color_for_image(&img))
    }

    /// Delete background files no card refers to (e.g. abandoned edits).
    /// Returns how many were removed.
    pub fn cleanup_backgrounds(&self) -> Result<u32> {
        let used: std::collections::HashSet<String> = {
            let db = self.db();
            let mut stmt = db
                .prepare("SELECT background_image FROM cards WHERE background_image IS NOT NULL")?;
            stmt.query_map([], |r| r.get::<_, String>(0))?
                .collect::<rusqlite::Result<_>>()?
        };
        let mut removed = 0;
        for entry in std::fs::read_dir(self.backgrounds_dir())? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().into_owned();
            if !used.contains(&name) {
                std::fs::remove_file(entry.path())?;
                removed += 1;
            }
        }
        Ok(removed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    pub(crate) fn draft(name: &str, number: &str) -> CardDraft {
        CardDraft {
            name: name.into(),
            number: number.into(),
            format: CodeFormat::Ean13,
            background_color: 0xFF00529B,
            background_image: None,
            note: String::new(),
            favorite: false,
        }
    }

    #[test]
    fn crud_and_ordering() {
        let dir = tempfile::tempdir().unwrap();
        let w = Wallet::open(dir.path().to_string_lossy().into()).unwrap();
        let a = w.add_card(draft("Kruidvat", "4006 3813 3393 1")).unwrap();
        assert_eq!(a.number, "4006381333931");
        assert_eq!(a.text_color, 0xFFFFFFFF);
        let b = w.add_card(draft("albert heijn", "4006381333931")).unwrap();
        let c = w.add_card(draft("Jumbo", "4006381333931")).unwrap();
        let names: Vec<_> = w
            .list_cards()
            .unwrap()
            .into_iter()
            .map(|c| c.name)
            .collect();
        assert_eq!(names, ["albert heijn", "Jumbo", "Kruidvat"]);

        w.set_favorite(c.id, true).unwrap();
        assert_eq!(w.list_cards().unwrap()[0].id, c.id);

        w.mark_used(b.id).unwrap();
        w.mark_used(b.id).unwrap();
        w.mark_used(a.id).unwrap();
        let used: Vec<_> = w
            .most_used_cards(2)
            .unwrap()
            .into_iter()
            .map(|c| c.id)
            .collect();
        assert_eq!(used, [b.id, a.id]);

        let mut d = draft("Albert Heijn", "4006381333931");
        d.background_color = 0xFFFFFFFF;
        let b2 = w.update_card(b.id, d).unwrap();
        assert_eq!(b2.name, "Albert Heijn");
        assert_eq!(b2.use_count, 2);
        assert_ne!(b2.text_color, 0xFFFFFFFF);

        w.delete_card(a.id).unwrap();
        assert!(w.get_card(a.id).unwrap().is_none());
        assert!(matches!(
            w.update_card(a.id, draft("x", "1")),
            Err(WalletError::NotFound { .. })
        ));

        // Reopening keeps data.
        drop(w);
        let w = Wallet::open(dir.path().to_string_lossy().into()).unwrap();
        assert_eq!(w.list_cards().unwrap().len(), 2);
    }

    #[test]
    fn backgrounds() {
        let dir = tempfile::tempdir().unwrap();
        let w = Wallet::open(dir.path().to_string_lossy().into()).unwrap();
        let img = image::RgbImage::from_pixel(1200, 900, image::Rgb([250, 240, 200]));
        let mut png = std::io::Cursor::new(Vec::new());
        image::DynamicImage::ImageRgb8(img)
            .write_to(&mut png, image::ImageFormat::Png)
            .unwrap();
        let png = png.into_inner();

        let name = w.import_background(png.clone(), 1.0, 0.5, 0.5).unwrap();
        let abandoned = w.import_background(png, 1.3, 0.2, 0.8).unwrap();
        let mut d = draft("Bakker", "4006381333931");
        d.background_image = Some(name.clone());
        let card = w.add_card(d).unwrap();
        assert_eq!(card.text_color, 0xFF1B1B1F, "light image gets dark text");

        let path = w.background_path(name.clone()).unwrap();
        assert_eq!(image::image_dimensions(&path).unwrap(), (1012, 638));
        assert!(w.background_path("../wallet.db".into()).is_err());

        assert_eq!(w.cleanup_backgrounds().unwrap(), 1);
        assert!(!dir.path().join("backgrounds").join(abandoned).exists());
        w.delete_card(card.id).unwrap();
        assert!(!Path::new(&path).exists());
    }
}
