use image::{DynamicImage, GenericImageView, imageops::FilterType};

use crate::Result;

/// ISO/IEC 7810 ID-1 (bank card) proportions: 85.60 × 53.98 mm.
pub const CARD_ASPECT: f32 = 85.60 / 53.98;
pub const CARD_WIDTH: u32 = 1012;
pub const CARD_HEIGHT: u32 = 638;

const DARK_TEXT: u32 = 0xFF1B1B1F;
const LIGHT_TEXT: u32 = 0xFFFFFFFF;

fn relative_luminance(r: u8, g: u8, b: u8) -> f32 {
    fn lin(c: u8) -> f32 {
        let c = c as f32 / 255.0;
        if c <= 0.03928 {
            c / 12.92
        } else {
            ((c + 0.055) / 1.055).powf(2.4)
        }
    }
    0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
}

fn text_for_luminance(l: f32) -> u32 {
    // Pick whichever of dark/white text has the higher WCAG contrast ratio.
    let dark = relative_luminance(0x1B, 0x1B, 0x1F);
    let contrast_dark = (l + 0.05) / (dark + 0.05);
    let contrast_white = 1.05 / (l + 0.05);
    if contrast_dark >= contrast_white {
        DARK_TEXT
    } else {
        LIGHT_TEXT
    }
}

/// Readable text colour (ARGB) on top of a solid background colour (ARGB).
#[uniffi::export]
pub fn text_color_for(argb: u32) -> u32 {
    let r = (argb >> 16) as u8;
    let g = (argb >> 8) as u8;
    let b = argb as u8;
    text_for_luminance(relative_luminance(r, g, b))
}

/// Text colour for an image, judged on the bottom strip where the card name sits.
pub(crate) fn text_color_for_image(img: &DynamicImage) -> u32 {
    let small = img.thumbnail(128, 128).to_rgb8();
    let (w, h) = small.dimensions();
    let start = h * 6 / 10;
    let mut sum = 0.0f32;
    let mut n = 0u32;
    for y in start..h {
        for x in 0..w {
            let p = small.get_pixel(x, y);
            sum += relative_luminance(p[0], p[1], p[2]);
            n += 1;
        }
    }
    text_for_luminance(if n == 0 { 0.0 } else { sum / n as f32 })
}

/// Crop an image to card proportions and scale it to a fixed size.
///
/// * `zoom` ≥ 1 zooms in (1 = largest crop that fits).
/// * `center_x` / `center_y` in 0..=1 pick which part of the image is kept.
pub(crate) fn crop_to_card(
    img: &DynamicImage,
    zoom: f32,
    center_x: f32,
    center_y: f32,
) -> DynamicImage {
    let (w, h) = img.dimensions();
    let (w_f, h_f) = (w as f32, h as f32);
    let (mut cw, mut ch) = if w_f / h_f > CARD_ASPECT {
        (h_f * CARD_ASPECT, h_f)
    } else {
        (w_f, w_f / CARD_ASPECT)
    };
    let zoom = zoom.clamp(1.0, 10.0);
    cw /= zoom;
    ch /= zoom;
    let x = ((w_f - cw) * center_x.clamp(0.0, 1.0)).round() as u32;
    let y = ((h_f - ch) * center_y.clamp(0.0, 1.0)).round() as u32;
    let cw = (cw.round() as u32).clamp(1, w - x);
    let ch = (ch.round() as u32).clamp(1, h - y);
    img.crop_imm(x, y, cw, ch)
        .resize_exact(CARD_WIDTH, CARD_HEIGHT, FilterType::CatmullRom)
}

pub(crate) fn encode_jpeg(img: &DynamicImage) -> Result<Vec<u8>> {
    let mut out = Vec::new();
    let enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 88);
    img.to_rgb8().write_with_encoder(enc)?;
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn contrast_choice() {
        assert_eq!(text_color_for(0xFFFFFFFF), DARK_TEXT);
        assert_eq!(text_color_for(0xFFFFD54F), DARK_TEXT); // amber
        assert_eq!(text_color_for(0xFF000000), LIGHT_TEXT);
        assert_eq!(text_color_for(0xFF00529B), LIGHT_TEXT); // AH-ish blue
    }

    #[test]
    fn crops_to_card_shape() {
        let img = DynamicImage::new_rgb8(4000, 3000);
        let out = crop_to_card(&img, 1.0, 0.5, 0.5);
        assert_eq!(out.dimensions(), (CARD_WIDTH, CARD_HEIGHT));
        let tall = DynamicImage::new_rgb8(1000, 3000);
        let out = crop_to_card(&tall, 2.5, 0.0, 1.0);
        assert_eq!(out.dimensions(), (CARD_WIDTH, CARD_HEIGHT));
    }
}
