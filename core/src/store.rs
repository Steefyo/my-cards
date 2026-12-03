use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::{Connection, OptionalExtension, Row, params};

use crate::barcode::normalize_number;
use crate::imaging::{crop_to_card, encode_jpeg, text_color_for, text_color_for_image};
use crate::model::{Card, CardDraft, CodeFormat};
use crate::{Result, WalletError};

const SCHEMA_VERSION: i64 = 4;
/// Originals waiting in the cropper are kept up to this size, so a small
/// section of a screenshot or photo still makes a sharp card.
const SOURCE_MAX_SIDE: u32 = 4096;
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
    text_color, note, favorite, use_count, last_used, created, show_name, group_id";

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
        show_name: row.get(12)?,
        group_id: row.get(13)?,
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
        if version < 2 {
            conn.execute_batch(
                "ALTER TABLE cards ADD COLUMN show_name INTEGER NOT NULL DEFAULT 1;
                 ALTER TABLE cards ADD COLUMN background_source TEXT;
                 ALTER TABLE cards ADD COLUMN crop_zoom REAL NOT NULL DEFAULT 1.0;
                 ALTER TABLE cards ADD COLUMN crop_x REAL NOT NULL DEFAULT 0.5;
                 ALTER TABLE cards ADD COLUMN crop_y REAL NOT NULL DEFAULT 0.5;",
            )?;
        }
        if version < 3 {
            conn.execute_batch(
                "CREATE TABLE IF NOT EXISTS groups (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL,
                    created INTEGER NOT NULL DEFAULT 0
                 );
                 ALTER TABLE cards ADD COLUMN group_id INTEGER;",
            )?;
        }
        if version < 4 {
            // Originals are no longer kept once a card is saved (only the
            // cropped image is). Forget the stored ones; cleanup deletes the files.
            conn.execute_batch("UPDATE cards SET background_source = NULL;")?;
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
        let group_id = self.existing_group(draft.group_id)?;
        let id = {
            let db = self.db();
            db.execute(
                "INSERT INTO cards (name, number, format, background_color, background_image,
                    text_color, note, favorite, created, show_name, group_id)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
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
                    draft.show_name,
                    group_id,
                ],
            )?;
            db.last_insert_rowid()
        };
        self.get_card(id)?.ok_or(WalletError::NotFound { id })
    }

    /// The group id if that group still exists, otherwise `None`.
    fn existing_group(&self, group_id: Option<i64>) -> Result<Option<i64>> {
        let Some(gid) = group_id else { return Ok(None) };
        Ok(self
            .db()
            .query_row("SELECT id FROM groups WHERE id = ?1", [gid], |r| r.get(0))
            .optional()?)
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

    /// All cards: favourites first, then alphabetical (unnamed cards last).
    pub fn list_cards(&self) -> Result<Vec<Card>> {
        self.query_cards("favorite DESC, name = '', name COLLATE NOCASE, id")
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
        let group_id = self.existing_group(draft.group_id)?;
        let changed = self.db().execute(
            "UPDATE cards SET name = ?1, number = ?2, format = ?3, background_color = ?4,
                background_image = ?5, text_color = ?6, note = ?7, favorite = ?8,
                show_name = ?10, group_id = ?11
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
                draft.show_name,
                group_id,
            ],
        )?;
        if changed == 0 {
            return Err(WalletError::NotFound { id });
        }
        self.get_card(id)?.ok_or(WalletError::NotFound { id })
    }

    pub fn delete_card(&self, id: i64) -> Result<()> {
        self.db().execute("DELETE FROM cards WHERE id = ?1", [id])?;
        self.cleanup_backgrounds_older_than(std::time::Duration::ZERO)?;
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

    /// Store an original image (shrunk only if huge) so it can be cropped
    /// with `crop_source`. It is temporary: call `discard_background` once the
    /// card is saved; unsaved leftovers are removed by `cleanup_backgrounds`.
    pub fn save_source_image(&self, image_bytes: Vec<u8>) -> Result<String> {
        let img = image::load_from_memory(&image_bytes)?;
        let img = if img.width().max(img.height()) > SOURCE_MAX_SIDE {
            img.thumbnail(SOURCE_MAX_SIDE, SOURCE_MAX_SIDE)
        } else {
            img
        };
        self.write_background(&encode_jpeg(&img)?)
    }

    /// Make a card background from a stored original. Returns the new
    /// background's file name for `background_image`.
    pub fn crop_source(
        &self,
        source: String,
        zoom: f32,
        center_x: f32,
        center_y: f32,
    ) -> Result<String> {
        let path = self.background_path(source)?;
        let img = image::open(path)?;
        let card = crop_to_card(&img, zoom, center_x, center_y);
        self.write_background(&encode_jpeg(&card)?)
    }

    /// Delete a stored image that no card uses (e.g. an original after cropping).
    /// Images that a card still shows are left alone.
    pub fn discard_background(&self, name: String) -> Result<()> {
        let in_use: bool = self.db().query_row(
            "SELECT EXISTS(SELECT 1 FROM cards WHERE background_image = ?1)",
            [&name],
            |r| r.get(0),
        )?;
        if !in_use {
            let path = self.background_path(name)?;
            match std::fs::remove_file(path) {
                Ok(()) => {}
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
                Err(e) => return Err(e.into()),
            }
        }
        Ok(())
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
    /// Files from the last hour are left alone: they may belong to a card
    /// that is still being edited. Returns how many were removed.
    pub fn cleanup_backgrounds(&self) -> Result<u32> {
        self.cleanup_backgrounds_older_than(std::time::Duration::from_secs(3600))
    }
}

impl Wallet {
    pub(crate) fn cleanup_backgrounds_older_than(
        &self,
        min_age: std::time::Duration,
    ) -> Result<u32> {
        let used: std::collections::HashSet<String> = {
            let db = self.db();
            let mut stmt = db.prepare("SELECT background_image, background_source FROM cards")?;
            let rows = stmt
                .query_map([], |r| {
                    Ok((
                        r.get::<_, Option<String>>(0)?,
                        r.get::<_, Option<String>>(1)?,
                    ))
                })?
                .collect::<rusqlite::Result<Vec<_>>>()?;
            rows.into_iter()
                .flat_map(|(a, b)| [a, b])
                .flatten()
                .collect()
        };
        let mut removed = 0;
        for entry in std::fs::read_dir(self.backgrounds_dir())? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().into_owned();
            let age = entry
                .metadata()?
                .modified()
                .ok()
                .and_then(|m| m.elapsed().ok())
                .unwrap_or_default();
            if !used.contains(&name) && age >= min_age {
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
            show_name: true,
            note: String::new(),
            favorite: false,
            group_id: None,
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

    fn png_bytes(w: u32, h: u32) -> Vec<u8> {
        let img = image::RgbImage::from_pixel(w, h, image::Rgb([30, 60, 90]));
        let mut out = std::io::Cursor::new(Vec::new());
        image::DynamicImage::ImageRgb8(img)
            .write_to(&mut out, image::ImageFormat::Png)
            .unwrap();
        out.into_inner()
    }

    #[test]
    fn migrates_v1_database() {
        let dir = tempfile::tempdir().unwrap();
        {
            let conn = Connection::open(dir.path().join("wallet.db")).unwrap();
            conn.execute_batch(
                "CREATE TABLE cards (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,
                 number TEXT NOT NULL, format TEXT NOT NULL, background_color INTEGER NOT NULL,
                 background_image TEXT, text_color INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '',
                 favorite INTEGER NOT NULL DEFAULT 0, use_count INTEGER NOT NULL DEFAULT 0,
                 last_used INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL);
                 INSERT INTO cards (name, number, format, background_color, text_color, created)
                 VALUES ('Old', '123', 'code128', 4278190080, 4294967295, 1);
                 PRAGMA user_version = 1;",
            )
            .unwrap();
        }
        let w = Wallet::open(dir.path().to_string_lossy().into()).unwrap();
        let c = &w.list_cards().unwrap()[0];
        assert_eq!(c.name, "Old");
        assert!(c.show_name);
        assert_eq!(c.group_id, None);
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

        // A big original (like a phone screenshot) is kept at full size while
        // cropping, then thrown away: only the cropped card image stays.
        let source = w.save_source_image(png_bytes(1440, 3120)).unwrap();
        let src_path = w.background_path(source.clone()).unwrap();
        assert_eq!(
            image::image_dimensions(&src_path).unwrap(),
            (1440, 3120),
            "not shrunk"
        );
        let huge = w.save_source_image(png_bytes(6000, 3000)).unwrap();
        assert_eq!(
            image::image_dimensions(w.background_path(huge.clone()).unwrap()).unwrap(),
            (4096, 2048),
            "only huge images are shrunk"
        );
        w.discard_background(huge).unwrap();

        // 10x zoom into a corner of the screenshot.
        let cropped = w.crop_source(source.clone(), 10.0, 0.0, 1.0).unwrap();
        let mut d2 = draft("Logo only", "4006381333931");
        d2.name = String::new();
        d2.show_name = false;
        d2.background_image = Some(cropped.clone());
        let c2 = w.add_card(d2).unwrap();
        assert!(!c2.show_name);
        w.discard_background(source).unwrap();
        assert!(
            !Path::new(&src_path).exists(),
            "original deleted after saving"
        );
        // Discarding a file a card uses does nothing.
        w.discard_background(cropped.clone()).unwrap();
        assert!(Path::new(&w.background_path(cropped).unwrap()).exists());

        assert_eq!(w.cleanup_backgrounds().unwrap(), 0, "recent files are kept");
        assert_eq!(
            w.cleanup_backgrounds_older_than(std::time::Duration::ZERO)
                .unwrap(),
            1
        );
        assert!(!dir.path().join("backgrounds").join(abandoned).exists());
        w.delete_card(card.id).unwrap();
        assert!(!Path::new(&path).exists());
    }
}
