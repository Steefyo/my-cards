//! Groups of cards. A card is in at most one group; deleting a group keeps
//! its cards (they become ungrouped).

use rusqlite::params;

use crate::model::{Card, CardGroup};
use crate::store::{Wallet, now_ms};
use crate::{Result, WalletError};

fn clean_name(name: &str) -> Result<String> {
    let name = name.trim();
    if name.is_empty() {
        return Err(WalletError::Storage {
            reason: "a group needs a name".into(),
        });
    }
    Ok(name.chars().take(40).collect())
}

impl Wallet {
    fn group_by_name(&self, name: &str) -> Result<Option<i64>> {
        use rusqlite::OptionalExtension;
        Ok(self
            .db()
            .query_row(
                "SELECT id FROM groups WHERE name = ?1 COLLATE NOCASE",
                [name],
                |r| r.get(0),
            )
            .optional()?)
    }
}

#[uniffi::export]
impl Wallet {
    /// All groups, alphabetical, with how many cards each holds.
    pub fn list_groups(&self) -> Result<Vec<CardGroup>> {
        let db = self.db();
        let mut stmt = db.prepare(
            "SELECT g.id, g.name, COUNT(c.id) FROM groups g
             LEFT JOIN cards c ON c.group_id = g.id
             GROUP BY g.id ORDER BY g.name COLLATE NOCASE, g.id",
        )?;
        let groups = stmt
            .query_map([], |r| {
                Ok(CardGroup {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    card_count: r.get::<_, i64>(2)? as u32,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(groups)
    }

    /// Create a group. If one with the same name (ignoring case) exists, that one is returned.
    pub fn add_group(&self, name: String) -> Result<CardGroup> {
        let name = clean_name(&name)?;
        let id = match self.group_by_name(&name)? {
            Some(id) => id,
            None => {
                let db = self.db();
                db.execute(
                    "INSERT INTO groups (name, created) VALUES (?1, ?2)",
                    params![name, now_ms()],
                )?;
                db.last_insert_rowid()
            }
        };
        self.list_groups()?
            .into_iter()
            .find(|g| g.id == id)
            .ok_or(WalletError::NotFound { id })
    }

    pub fn rename_group(&self, id: i64, name: String) -> Result<()> {
        let name = clean_name(&name)?;
        let changed = self.db().execute(
            "UPDATE groups SET name = ?1 WHERE id = ?2",
            params![name, id],
        )?;
        if changed == 0 {
            return Err(WalletError::NotFound { id });
        }
        Ok(())
    }

    /// Delete a group; its cards stay, without a group.
    pub fn delete_group(&self, id: i64) -> Result<()> {
        let db = self.db();
        db.execute("UPDATE cards SET group_id = NULL WHERE group_id = ?1", [id])?;
        db.execute("DELETE FROM groups WHERE id = ?1", [id])?;
        Ok(())
    }

    /// Cards in a group (same order as `list_cards`); `None` means all cards.
    pub fn list_cards_in_group(&self, group_id: Option<i64>) -> Result<Vec<Card>> {
        let cards = self.list_cards()?;
        Ok(match group_id {
            None => cards,
            Some(g) => cards
                .into_iter()
                .filter(|c| c.group_id == Some(g))
                .collect(),
        })
    }

    /// Move a card into a group (or out of all groups with `None`).
    pub fn set_card_group(&self, card_id: i64, group_id: Option<i64>) -> Result<()> {
        let group_id = match group_id {
            Some(g) if self.list_groups()?.iter().any(|x| x.id == g) => Some(g),
            Some(g) => return Err(WalletError::NotFound { id: g }),
            None => None,
        };
        let changed = self.db().execute(
            "UPDATE cards SET group_id = ?1 WHERE id = ?2",
            params![group_id, card_id],
        )?;
        if changed == 0 {
            return Err(WalletError::NotFound { id: card_id });
        }
        Ok(())
    }
}

/// Used by backups: find or create a group by name.
pub(crate) fn group_id_for_name(wallet: &Wallet, name: &str) -> Result<Option<i64>> {
    if name.trim().is_empty() {
        return Ok(None);
    }
    Ok(Some(wallet.add_group(name.to_string())?.id))
}

#[cfg(test)]
mod tests {
    use crate::model::{CardDraft, CodeFormat};
    use crate::store::Wallet;

    fn draft(name: &str, group_id: Option<i64>) -> CardDraft {
        CardDraft {
            name: name.into(),
            number: "4006381333931".into(),
            format: CodeFormat::Ean13,
            background_color: 0xFF00529B,
            background_image: None,
            background_source: None,
            crop_zoom: 1.0,
            crop_x: 0.5,
            crop_y: 0.5,
            show_name: true,
            note: String::new(),
            favorite: false,
            group_id,
        }
    }

    #[test]
    fn groups() {
        let dir = tempfile::tempdir().unwrap();
        let w = Wallet::open(dir.path().to_string_lossy().into()).unwrap();
        let food = w.add_group(" Groceries ".into()).unwrap();
        assert_eq!(food.name, "Groceries");
        assert_eq!(
            w.add_group("groceries".into()).unwrap().id,
            food.id,
            "no duplicates"
        );
        let diy = w.add_group("DIY".into()).unwrap();
        assert!(w.add_group("   ".into()).is_err());

        let a = w.add_card(draft("Bakery", Some(food.id))).unwrap();
        let b = w.add_card(draft("Hardware", Some(diy.id))).unwrap();
        let c = w.add_card(draft("Library", None)).unwrap();
        let ghost = w.add_card(draft("Ghost", Some(9999))).unwrap();
        assert_eq!(ghost.group_id, None, "unknown groups are dropped");

        let names: Vec<_> = w
            .list_groups()
            .unwrap()
            .into_iter()
            .map(|g| (g.name, g.card_count))
            .collect();
        assert_eq!(
            names,
            [("DIY".to_string(), 1), ("Groceries".to_string(), 1)]
        );
        assert_eq!(w.list_cards_in_group(Some(food.id)).unwrap()[0].id, a.id);
        assert_eq!(w.list_cards_in_group(None).unwrap().len(), 4);

        w.set_card_group(c.id, Some(food.id)).unwrap();
        assert_eq!(w.list_cards_in_group(Some(food.id)).unwrap().len(), 2);
        assert!(w.set_card_group(c.id, Some(4242)).is_err());

        w.rename_group(diy.id, "Home & garden".into()).unwrap();
        w.delete_group(diy.id).unwrap();
        assert_eq!(w.get_card(b.id).unwrap().unwrap().group_id, None);
        assert_eq!(w.list_groups().unwrap().len(), 1);
    }
}
