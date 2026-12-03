use std::collections::HashSet;

use rxing::common::HybridBinarizer;
use rxing::{
    BarcodeFormat, BinaryBitmap, DecodeHints, Luma8LuminanceSource, MultiFormatReader,
    MultiFormatWriter, RXingResult, Reader, Writer,
};

use crate::model::CodeFormat;
use crate::{Result, WalletError};

/// A rendered barcode as a grid of modules (1 = dark, 0 = light), including
/// its quiet zone. The app scales it up with nearest-neighbour filtering so the
/// bars stay razor sharp for the scanner at the till.
#[derive(uniffi::Record, Clone, Debug)]
pub struct BarcodeMatrix {
    pub width: u32,
    pub height: u32,
    pub modules: Vec<u8>,
}

/// What a scan found.
#[derive(uniffi::Record, Clone, Debug, PartialEq)]
pub struct ScanResult {
    pub number: String,
    pub format: CodeFormat,
}

fn to_rxing(format: CodeFormat) -> Option<BarcodeFormat> {
    Some(match format {
        CodeFormat::Ean13 => BarcodeFormat::EAN_13,
        CodeFormat::Ean8 => BarcodeFormat::EAN_8,
        CodeFormat::UpcA => BarcodeFormat::UPC_A,
        CodeFormat::UpcE => BarcodeFormat::UPC_E,
        CodeFormat::Code128 => BarcodeFormat::CODE_128,
        CodeFormat::Code39 => BarcodeFormat::CODE_39,
        CodeFormat::Code93 => BarcodeFormat::CODE_93,
        CodeFormat::Codabar => BarcodeFormat::CODABAR,
        CodeFormat::Itf => BarcodeFormat::ITF,
        CodeFormat::Qr => BarcodeFormat::QR_CODE,
        CodeFormat::Pdf417 => BarcodeFormat::PDF_417,
        CodeFormat::Aztec => BarcodeFormat::AZTEC,
        CodeFormat::DataMatrix => BarcodeFormat::DATA_MATRIX,
        CodeFormat::None => return None,
    })
}

fn from_rxing(format: &BarcodeFormat) -> Option<CodeFormat> {
    Some(match format {
        BarcodeFormat::EAN_13 => CodeFormat::Ean13,
        BarcodeFormat::EAN_8 => CodeFormat::Ean8,
        BarcodeFormat::UPC_A => CodeFormat::UpcA,
        BarcodeFormat::UPC_E => CodeFormat::UpcE,
        BarcodeFormat::CODE_128 => CodeFormat::Code128,
        BarcodeFormat::CODE_39 => CodeFormat::Code39,
        BarcodeFormat::CODE_93 => CodeFormat::Code93,
        BarcodeFormat::CODABAR => CodeFormat::Codabar,
        BarcodeFormat::ITF => CodeFormat::Itf,
        BarcodeFormat::QR_CODE => CodeFormat::Qr,
        BarcodeFormat::PDF_417 => CodeFormat::Pdf417,
        BarcodeFormat::AZTEC => CodeFormat::Aztec,
        BarcodeFormat::DATA_MATRIX => CodeFormat::DataMatrix,
        _ => return None,
    })
}

/// Clean up what the user typed: numeric symbologies don't allow spaces.
pub(crate) fn normalize_number(number: &str, format: CodeFormat) -> String {
    let trimmed = number.trim();
    match format {
        CodeFormat::Ean13
        | CodeFormat::Ean8
        | CodeFormat::UpcA
        | CodeFormat::UpcE
        | CodeFormat::Itf => trimmed.chars().filter(|c| !c.is_whitespace()).collect(),
        _ => trimmed.to_string(),
    }
}

/// Render a card number as a barcode. Fails with a readable reason when the
/// number doesn't fit the format (wrong length, bad check digit, ...).
#[uniffi::export]
pub fn render_barcode(number: String, format: CodeFormat) -> Result<BarcodeMatrix> {
    let Some(rx) = to_rxing(format) else {
        return Err(WalletError::Barcode {
            reason: "this card has no barcode".into(),
        });
    };
    let content = normalize_number(&number, format);
    if content.is_empty() {
        return Err(WalletError::Barcode {
            reason: "the number is empty".into(),
        });
    }
    let matrix =
        MultiFormatWriter
            .encode(&content, &rx, 0, 0)
            .map_err(|e| WalletError::Barcode {
                reason: e.to_string(),
            })?;
    let (w, h) = (matrix.getWidth(), matrix.getHeight());
    let mut modules = Vec::with_capacity((w * h) as usize);
    for y in 0..h {
        for x in 0..w {
            modules.push(matrix.get(x, y) as u8);
        }
    }
    Ok(BarcodeMatrix {
        width: w,
        height: h,
        modules,
    })
}

/// `None` when the number is valid for the format, otherwise why it isn't.
#[uniffi::export]
pub fn validate_number(number: String, format: CodeFormat) -> Option<String> {
    if number.trim().is_empty() {
        return Some("Enter the card number".into());
    }
    if format == CodeFormat::None {
        return None;
    }
    match render_barcode(number, format) {
        Ok(_) => None,
        Err(WalletError::Barcode { reason }) => Some(reason),
        Err(e) => Some(e.to_string()),
    }
}

fn hints(try_harder: bool) -> DecodeHints {
    let formats: HashSet<BarcodeFormat> = crate::model::CodeFormat::ALL
        .into_iter()
        .filter_map(to_rxing)
        .collect();
    DecodeHints {
        TryHarder: Some(try_harder),
        PossibleFormats: Some(formats),
        AlsoInverted: Some(true),
        ..Default::default()
    }
}

fn decode_once(luma: Vec<u8>, width: u32, height: u32, try_harder: bool) -> Option<RXingResult> {
    let mut reader = MultiFormatReader::default();
    let mut bitmap = BinaryBitmap::new(HybridBinarizer::new(Luma8LuminanceSource::new(
        luma, width, height,
    )));
    reader
        .decode_with_hints(&mut bitmap, &hints(try_harder))
        .ok()
}

/// Rotate a greyscale buffer 90° clockwise. Returns (buffer, new_width, new_height).
fn rotate90(src: &[u8], width: u32, height: u32) -> (Vec<u8>, u32, u32) {
    let (w, h) = (width as usize, height as usize);
    let mut dst = vec![0u8; w * h];
    for y in 0..h {
        for x in 0..w {
            dst[x * h + (h - 1 - y)] = src[y * w + x];
        }
    }
    (dst, height, width)
}

fn to_scan(result: RXingResult) -> Option<ScanResult> {
    let format = from_rxing(result.getBarcodeFormat())?;
    Some(ScanResult {
        number: result.getText().to_string(),
        format,
    })
}

fn decode_any_orientation(
    luma: Vec<u8>,
    width: u32,
    height: u32,
    try_harder: bool,
) -> Option<ScanResult> {
    if let Some(r) = decode_once(luma.clone(), width, height, try_harder).and_then(to_scan) {
        return Some(r);
    }
    // 1D barcodes need their bars to run vertically in the frame; a phone held
    // in portrait sees a horizontal card on its side, so try once rotated.
    let (rot, rw, rh) = rotate90(&luma, width, height);
    decode_once(rot, rw, rh, try_harder).and_then(to_scan)
}

fn downscale(luma: &[u8], width: u32, height: u32, factor: u32) -> (Vec<u8>, u32, u32) {
    let (w, h) = (width / factor, height / factor);
    let img =
        image::GrayImage::from_raw(width, height, luma.to_vec()).expect("buffer size checked");
    let small = image::imageops::resize(&img, w, h, image::imageops::FilterType::Triangle);
    (small.into_raw(), w, h)
}

/// Try a frame at several scales. Camera frames are usually slightly out of
/// focus; shrinking them sharpens the bar edges, so ½ scale goes first (it is
/// also the fastest), then full size for small barcodes, then ¼ for very blurry ones.
fn decode_multiscale(
    luma: Vec<u8>,
    width: u32,
    height: u32,
    try_harder: bool,
) -> Option<ScanResult> {
    if width >= 320 && height >= 320 {
        let (half, hw, hh) = downscale(&luma, width, height, 2);
        if let Some(r) = decode_any_orientation(half, hw, hh, try_harder) {
            return Some(r);
        }
    }
    if let Some(r) = decode_any_orientation(luma.clone(), width, height, try_harder) {
        return Some(r);
    }
    if width >= 640 && height >= 640 {
        let (quarter, qw, qh) = downscale(&luma, width, height, 4);
        return decode_any_orientation(quarter, qw, qh, try_harder);
    }
    None
}

/// Decode a camera frame (the Y plane of a YUV image). `row_stride` may be
/// larger than `width`; padding is stripped here. `try_harder` is slower but
/// finds more; the app uses it every few frames and when you tap the shutter.
#[uniffi::export]
pub fn decode_luma(
    luma: Vec<u8>,
    width: u32,
    height: u32,
    row_stride: u32,
    try_harder: bool,
) -> Option<ScanResult> {
    if width == 0 || height == 0 || row_stride < width {
        return None;
    }
    let needed = (row_stride as usize) * (height as usize - 1) + width as usize;
    if luma.len() < needed {
        return None;
    }
    let packed = if row_stride == width {
        let mut l = luma;
        l.truncate((width * height) as usize);
        l
    } else {
        let mut p = Vec::with_capacity((width * height) as usize);
        for y in 0..height as usize {
            let start = y * row_stride as usize;
            p.extend_from_slice(&luma[start..start + width as usize]);
        }
        p
    };
    decode_multiscale(packed, width, height, try_harder)
}

/// Decode a barcode from a photo or screenshot (JPEG/PNG/WebP bytes).
#[uniffi::export]
pub fn decode_image(bytes: Vec<u8>) -> Result<Option<ScanResult>> {
    let img = image::load_from_memory(&bytes)?;
    let mut candidates = vec![img.clone()];
    // Big photos are slow and noisy; a downscaled copy often reads better.
    if img.width().max(img.height()) > 1600 {
        candidates.insert(0, img.thumbnail(1600, 1600));
    }
    for candidate in candidates {
        let luma = candidate.to_luma8();
        let (w, h) = luma.dimensions();
        if let Some(r) = decode_multiscale(luma.into_raw(), w, h, true) {
            return Ok(Some(r));
        }
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn matrix_to_png(m: &BarcodeMatrix, scale: u32) -> Vec<u8> {
        // Make a realistic "photo": scale up, add a white border.
        let (w, h) = (m.width * scale + 80, m.height.max(1) * scale.max(1) + 80);
        let bar_h = if m.height == 1 { 120 } else { m.height * scale };
        let h = if m.height == 1 { bar_h + 80 } else { h };
        let mut img = image::GrayImage::from_pixel(w, h, image::Luma([255]));
        for y in 0..(h - 80) {
            for x in 0..(m.width * scale) {
                let my = if m.height == 1 { 0 } else { y / scale };
                let mx = x / scale;
                if m.modules[(my * m.width + mx) as usize] == 1 {
                    img.put_pixel(x + 40, y + 40, image::Luma([0]));
                }
            }
        }
        let mut out = std::io::Cursor::new(Vec::new());
        img.write_to(&mut out, image::ImageFormat::Png).unwrap();
        out.into_inner()
    }

    #[test]
    fn roundtrip_common_formats() {
        let cases = [
            ("8710400000000", CodeFormat::Ean13), // AH-style EAN-13 (check digit computed below)
            ("2620123456789", CodeFormat::Ean13),
            ("96385074", CodeFormat::Ean8),
            ("BONUS-1234567", CodeFormat::Code128),
            ("https://example.com/card/42", CodeFormat::Qr),
            ("CARD 1234", CodeFormat::Aztec),
            ("CARD1234", CodeFormat::DataMatrix),
            ("CARD-1234", CodeFormat::Code39),
        ];
        for (number, format) in cases {
            // Let EAN take a 12-digit body and compute its own check digit.
            let number = if format == CodeFormat::Ean13 {
                &number[..12]
            } else {
                number
            };
            let m = render_barcode(number.to_string(), format)
                .unwrap_or_else(|e| panic!("{format:?} {number}: {e}"));
            let png = matrix_to_png(&m, 4);
            let found = decode_image(png)
                .unwrap()
                .unwrap_or_else(|| panic!("no decode for {format:?}"));
            assert_eq!(found.format, format);
            assert!(
                found.number.starts_with(number),
                "{} vs {}",
                found.number,
                number
            );
        }
    }

    #[test]
    fn rejects_bad_ean() {
        assert!(validate_number("12345".into(), CodeFormat::Ean13).is_some());
        assert!(validate_number("4006381333932".into(), CodeFormat::Ean13).is_some());
        assert!(validate_number("4006381333931".into(), CodeFormat::Ean13).is_none());
        assert!(validate_number("4006 3813 3393 1".into(), CodeFormat::Ean13).is_none());
        assert!(validate_number("anything".into(), CodeFormat::None).is_none());
    }

    #[test]
    fn decodes_rotated_frame_with_stride() {
        let m = render_barcode("400638133393".into(), CodeFormat::Ean13).unwrap();
        let png = matrix_to_png(&m, 3);
        let gray = image::load_from_memory(&png).unwrap().to_luma8();
        let (w, h) = gray.dimensions();
        let (rot, rw, rh) = rotate90(gray.as_raw(), w, h);
        // Pad each row by 16 bytes like a camera buffer would.
        let stride = rw + 16;
        let mut padded = Vec::new();
        for y in 0..rh as usize {
            padded.extend_from_slice(&rot[y * rw as usize..(y + 1) * rw as usize]);
            padded.extend(std::iter::repeat_n(255u8, 16));
        }
        let r = decode_luma(padded, rw, rh, stride, false).expect("decode rotated frame");
        assert_eq!(r.number, "4006381333931");
    }
}

#[cfg(test)]
mod camera_like {
    use super::*;

    /// A barcode as a phone camera sees it: small in a big frame, blurred,
    /// low contrast, noisy, rotated 90° (portrait phone, landscape sensor).
    pub(crate) fn camera_frame(
        number: &str,
        format: CodeFormat,
        module_px: u32,
        blur: f32,
    ) -> (Vec<u8>, u32, u32) {
        let m = render_barcode(number.into(), format).unwrap();
        let (fw, fh) = (1280u32, 720u32);
        let bar_h = if m.height == 1 {
            m.width * module_px / 3
        } else {
            m.height * module_px
        };
        let mut img = image::GrayImage::from_pixel(fw, fh, image::Luma([170]));
        let ox = (fw - m.width * module_px) / 2;
        let oy = (fh - bar_h) / 2;
        for y in 0..bar_h {
            for x in 0..m.width * module_px {
                let my = if m.height == 1 { 0 } else { y / module_px };
                let dark = m.modules[(my * m.width + x / module_px) as usize] == 1;
                img.put_pixel(ox + x, oy + y, image::Luma([if dark { 60 } else { 200 }]));
            }
        }
        let mut img = image::imageops::blur(&img, blur);
        let mut seed = 12345u32;
        for p in img.pixels_mut() {
            seed = seed.wrapping_mul(1103515245).wrapping_add(12345);
            let n = ((seed >> 16) % 31) as i32 - 15;
            p[0] = (p[0] as i32 + n).clamp(0, 255) as u8;
        }
        let (rot, rw, rh) = rotate90(img.as_raw(), fw, fh);
        (rot, rw, rh)
    }

    #[test]
    fn reads_blurry_camera_frames() {
        let mut fast_ok = 0;
        let mut total = 0;
        for (fmt, num) in [
            (CodeFormat::Ean13, "262012345678"),
            (CodeFormat::Code128, "1234567890123456"),
        ] {
            for module_px in [3u32, 5, 8] {
                for blur in [1.5f32, 2.5] {
                    let (f, w, h) = camera_frame(num, fmt, module_px, blur);
                    let fast = decode_luma(f.clone(), w, h, w, false).is_some();
                    let hard = decode_luma(f, w, h, w, true).is_some();
                    println!("{fmt:?} module={module_px}px blur={blur}: fast={fast} harder={hard}");
                    total += 1;
                    fast_ok += fast as u32;
                }
            }
        }
        // Before multi-scale decoding the fast path read 3 of these 12.
        assert!(fast_ok >= 9, "only {fast_ok}/{total} blurry frames decoded");
    }
}
