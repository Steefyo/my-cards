use serde::{Deserialize, Serialize};

/// Barcode symbologies the app can show and scan. `None` is for cards that
/// only have a number the cashier types in.
#[derive(uniffi::Enum, Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum CodeFormat {
    Ean13,
    Ean8,
    UpcA,
    UpcE,
    Code128,
    Code39,
    Code93,
    Codabar,
    Itf,
    Qr,
    Pdf417,
    Aztec,
    DataMatrix,
    None,
}

impl CodeFormat {
    pub const ALL: [CodeFormat; 14] = [
        CodeFormat::Ean13,
        CodeFormat::Ean8,
        CodeFormat::UpcA,
        CodeFormat::UpcE,
        CodeFormat::Code128,
        CodeFormat::Code39,
        CodeFormat::Code93,
        CodeFormat::Codabar,
        CodeFormat::Itf,
        CodeFormat::Qr,
        CodeFormat::Pdf417,
        CodeFormat::Aztec,
        CodeFormat::DataMatrix,
        CodeFormat::None,
    ];

    pub fn key(self) -> &'static str {
        match self {
            CodeFormat::Ean13 => "ean13",
            CodeFormat::Ean8 => "ean8",
            CodeFormat::UpcA => "upca",
            CodeFormat::UpcE => "upce",
            CodeFormat::Code128 => "code128",
            CodeFormat::Code39 => "code39",
            CodeFormat::Code93 => "code93",
            CodeFormat::Codabar => "codabar",
            CodeFormat::Itf => "itf",
            CodeFormat::Qr => "qr",
            CodeFormat::Pdf417 => "pdf417",
            CodeFormat::Aztec => "aztec",
            CodeFormat::DataMatrix => "datamatrix",
            CodeFormat::None => "none",
        }
    }

    pub fn from_key(key: &str) -> CodeFormat {
        CodeFormat::ALL
            .into_iter()
            .find(|f| f.key() == key)
            .unwrap_or(CodeFormat::Code128)
    }

    pub fn is_2d(self) -> bool {
        matches!(
            self,
            CodeFormat::Qr | CodeFormat::Aztec | CodeFormat::DataMatrix
        )
    }
}

/// Human-readable name for the format picker.
#[uniffi::export]
pub fn format_label(format: CodeFormat) -> String {
    match format {
        CodeFormat::Ean13 => "EAN-13",
        CodeFormat::Ean8 => "EAN-8",
        CodeFormat::UpcA => "UPC-A",
        CodeFormat::UpcE => "UPC-E",
        CodeFormat::Code128 => "Code 128",
        CodeFormat::Code39 => "Code 39",
        CodeFormat::Code93 => "Code 93",
        CodeFormat::Codabar => "Codabar",
        CodeFormat::Itf => "ITF",
        CodeFormat::Qr => "QR code",
        CodeFormat::Pdf417 => "PDF417",
        CodeFormat::Aztec => "Aztec",
        CodeFormat::DataMatrix => "Data Matrix",
        CodeFormat::None => "Number only",
    }
    .to_string()
}

#[uniffi::export]
pub fn all_formats() -> Vec<CodeFormat> {
    CodeFormat::ALL.to_vec()
}

/// Whether the format is a square 2D code (affects how the card screen lays it out).
#[uniffi::export]
pub fn format_is_2d(format: CodeFormat) -> bool {
    format.is_2d()
}

/// A stored card.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct Card {
    pub id: i64,
    pub name: String,
    /// The barcode content (usually the card number).
    pub number: String,
    pub format: CodeFormat,
    /// ARGB colour used when there is no background image (and as a fallback).
    pub background_color: u32,
    /// File name of the processed background inside the wallet's backgrounds folder.
    pub background_image: Option<String>,
    /// The original (uncropped) image, so the crop can be changed later.
    pub background_source: Option<String>,
    /// Crop used to make `background_image` from `background_source`.
    pub crop_zoom: f32,
    pub crop_x: f32,
    pub crop_y: f32,
    /// ARGB colour for text drawn on top of the background, picked for contrast.
    pub text_color: u32,
    /// Draw the name on the card face (off when the image already shows the logo).
    pub show_name: bool,
    pub note: String,
    pub favorite: bool,
    /// The group the card is in, if any.
    pub group_id: Option<i64>,
    pub use_count: i64,
    /// Unix milliseconds, 0 if never opened.
    pub last_used: i64,
    pub created: i64,
}

/// A group of cards ("Groceries", "DIY", ...).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct CardGroup {
    pub id: i64,
    pub name: String,
    pub card_count: u32,
}

/// What the user can edit when adding or changing a card.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct CardDraft {
    pub name: String,
    pub number: String,
    pub format: CodeFormat,
    pub background_color: u32,
    pub background_image: Option<String>,
    pub background_source: Option<String>,
    pub crop_zoom: f32,
    pub crop_x: f32,
    pub crop_y: f32,
    pub show_name: bool,
    pub note: String,
    pub favorite: bool,
    pub group_id: Option<i64>,
}

fn digits_check_ok(digits: &[u32]) -> bool {
    // GTIN check digit (EAN-8, UPC-A, EAN-13): weights 3,1,3,1... from the right, excluding the check digit.
    let (body, check) = digits.split_at(digits.len() - 1);
    let sum: u32 = body
        .iter()
        .rev()
        .enumerate()
        .map(|(i, d)| if i % 2 == 0 { d * 3 } else { *d })
        .sum();
    (10 - sum % 10) % 10 == check[0]
}

/// Best guess of the barcode type for a typed-in card number.
///
/// Scanning always reports the exact type; this is for manual entry.
#[uniffi::export]
pub fn guess_format(number: String) -> CodeFormat {
    let compact: String = number.chars().filter(|c| !c.is_whitespace()).collect();
    if compact.is_empty() {
        return CodeFormat::Ean13;
    }
    if compact.chars().all(|c| c.is_ascii_digit()) {
        let digits: Vec<u32> = compact.chars().filter_map(|c| c.to_digit(10)).collect();
        match digits.len() {
            13 if digits_check_ok(&digits) => return CodeFormat::Ean13,
            8 if digits_check_ok(&digits) => return CodeFormat::Ean8,
            12 if digits_check_ok(&digits) => return CodeFormat::UpcA,
            _ => {}
        }
        return CodeFormat::Code128;
    }
    let ascii = compact.is_ascii();
    if ascii && number.trim().len() <= 40 && !number.contains("://") {
        CodeFormat::Code128
    } else {
        CodeFormat::Qr
    }
}

/// A store you can pick while typing the card name (sets name and colour).
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct StoreSuggestion {
    pub name: String,
    pub color: u32,
}

const STORES: &[(&str, u32)] = &[
    ("Albert Heijn", 0xFF00A0E2),
    ("Jumbo", 0xFFFFD500),
    ("Lidl", 0xFF0050AA),
    ("Plus", 0xFF00943D),
    ("Dirk", 0xFFD6001C),
    ("Spar", 0xFF00843D),
    ("Kruidvat", 0xFFE30613),
    ("Etos", 0xFF6B2C91),
    ("HEMA", 0xFFE4002B),
    ("Action", 0xFF0071CE),
    ("IKEA Family", 0xFF0058A3),
    ("Decathlon", 0xFF0082C3),
    ("MediaMarkt", 0xFFDF0000),
    ("Hornbach", 0xFFF7931E),
    ("Praxis", 0xFFE30613),
    ("Gamma", 0xFF003F7D),
    ("Karwei", 0xFF7F2378),
    ("Douglas", 0xFF1D1D1B),
    ("ICI PARIS XL", 0xFF000000),
    ("Hunkemöller", 0xFFE5007E),
    ("Bol", 0xFF0000A4),
    ("Shell", 0xFFFBCE07),
    ("BP", 0xFF009900),
    ("Library", 0xFF1E3A5F),
    ("Gym", 0xFF212121),
];

/// Known stores whose name starts with (or contains) what was typed.
#[uniffi::export]
pub fn suggest_stores(query: String) -> Vec<StoreSuggestion> {
    let q = query.trim().to_lowercase();
    if q.is_empty() {
        return Vec::new();
    }
    let mut hits: Vec<(bool, &str, u32)> = STORES
        .iter()
        .filter_map(|(name, color)| {
            let lower = name.to_lowercase();
            if lower == q {
                None // already typed exactly
            } else if lower.starts_with(&q) {
                Some((true, *name, *color))
            } else if lower.contains(&q) {
                Some((false, *name, *color))
            } else {
                None
            }
        })
        .collect();
    hits.sort_by_key(|(prefix, name, _)| (!prefix, name.len()));
    hits.into_iter()
        .take(4)
        .map(|(_, name, color)| StoreSuggestion {
            name: name.to_string(),
            color,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guesses() {
        assert_eq!(guess_format("4006381333931".into()), CodeFormat::Ean13);
        assert_eq!(guess_format("4006 3813 3393 1".into()), CodeFormat::Ean13);
        assert_eq!(
            guess_format("4006381333932".into()),
            CodeFormat::Code128,
            "bad check digit"
        );
        assert_eq!(guess_format("96385074".into()), CodeFormat::Ean8);
        assert_eq!(guess_format("036000291452".into()), CodeFormat::UpcA);
        assert_eq!(guess_format("1234567890123456".into()), CodeFormat::Code128);
        assert_eq!(guess_format("LIB-0042".into()), CodeFormat::Code128);
        assert_eq!(
            guess_format("https://example.com/member/42".into()),
            CodeFormat::Qr
        );
    }

    #[test]
    fn stores() {
        let s = suggest_stores("al".into());
        assert_eq!(s[0].name, "Albert Heijn");
        assert!(suggest_stores("".into()).is_empty());
        assert!(
            suggest_stores("jumbo".into()).is_empty(),
            "exact match needs no suggestion"
        );
        assert!(
            suggest_stores("heijn".into())
                .iter()
                .any(|s| s.name == "Albert Heijn")
        );
    }
}
