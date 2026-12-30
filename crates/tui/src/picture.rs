use crate::{
    term,
    text::{Line, plain},
    view::{Block, Kind},
};
use base64::{Engine, prelude::BASE64_STANDARD};
use image::{DynamicImage, ImageDecoder, ImageReader, Limits, codecs::png::PngEncoder};
use std::{fmt::Write, io::Cursor, path::Path};

pub fn prepare(url: &str) -> Option<Block> {
    if !term::graphics() || url.len() > 28 * 1024 * 1024 {
        return None;
    }
    let (_, data) = url.strip_prefix("data:image/")?.split_once(";base64,")?;
    let (width, height, png) = thumbnail(BASE64_STANDARD.decode(data).ok()?)?;
    Some((Kind::Image(width, height), png))
}

pub fn file(dir: &Path, link: &str, room: usize) -> Option<Vec<Line>> {
    let (_, bytes) = well::image_file(dir, link)?;
    let (width, height, png) = thumbnail(bytes)?;
    Some(render(&png, width, height, room))
}

fn thumbnail(bytes: Vec<u8>) -> Option<(usize, usize, String)> {
    let mut reader = ImageReader::new(Cursor::new(bytes)).with_guessed_format().ok()?;
    let mut limits = Limits::default();
    limits.max_image_width = Some(16384);
    limits.max_image_height = Some(16384);
    limits.max_alloc = Some(128 * 1024 * 1024);
    reader.limits(limits.clone());
    let mut decoder = reader.into_decoder().ok()?;
    limits.reserve(decoder.total_bytes()).ok()?;
    if decoder.total_bytes() == 0 {
        return None;
    }
    let orientation = decoder.orientation().ok();
    let mut image = DynamicImage::from_decoder(decoder).ok()?;
    if let Some(orientation) = orientation {
        image.apply_orientation(orientation);
    }
    if image.width() > 1280 || image.height() > 720 {
        image = image.thumbnail(1280, 720);
    }
    let mut png = vec![];
    image.write_with_encoder(PngEncoder::new(&mut png)).ok()?;
    Some((image.width() as usize, image.height() as usize, BASE64_STANDARD.encode(png)))
}

pub fn render(mut data: &str, width: usize, height: usize, room: usize) -> Vec<Line> {
    let (cell_w, cell_h) = term::cell();
    let (cols, rows) = term::size();
    let cols = width.div_ceil(cell_w).min(room).min(cols.saturating_sub(4)).max(1);
    let max_rows = rows.saturating_sub(1).clamp(1, 18);
    let rows = (height * cols * cell_w).div_ceil(width * cell_h);
    let (size, rows) = if rows > max_rows { (format!("r={max_rows}"), max_rows) } else { (format!("c={cols}"), rows) };

    // Scroll the whole rectangle into view before placing the image without moving the cursor.
    let mut lines = vec![Line::default(); rows - 1];
    let mut command = String::with_capacity(data.len());
    if rows > 1 {
        write!(command, "\x1b[{}A", rows - 1).unwrap();
    }
    write!(command, "\x1b[5G\x1b_Ga=T,f=100,C=1,{size},").unwrap();
    while data.len() > 4096 {
        let (chunk, rest) = data.split_at(4096);
        write!(command, "q=2,m=1;{chunk}\x1b\\\x1b_G").unwrap();
        data = rest;
    }
    write!(command, "q=2,m=0;{data}\x1b\\").unwrap();
    if rows > 1 {
        write!(command, "\x1b[{}B", rows - 1).unwrap();
    }
    lines.push(Line::new(command, plain()));
    lines
}
