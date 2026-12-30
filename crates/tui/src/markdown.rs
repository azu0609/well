use crate::{
    picture, term,
    text::{ACCENT, Color, GRAY, Line, Span, Style, colored, plain, wrap},
};
use pulldown_cmark::{Alignment, Event, Options, Parser, Tag, TagEnd};
use std::{ops::Range, path::Path};

struct Table {
    range: Range<usize>,
    alignment: Vec<Alignment>,
    rows: Vec<Vec<Range<usize>>>,
}

struct Source<'a> {
    text: &'a str,
    styles: Vec<(Range<usize>, Style)>,
    images: Vec<(usize, String)>,
    cursor: usize,
}

impl Source<'_> {
    fn style_to(&mut self, end: usize, style: Style) {
        if end > self.cursor {
            self.styles.push((self.cursor..end, style));
            self.cursor = end;
        }
    }

    fn spans(&self, range: Range<usize>) -> Vec<Span> {
        let mut line = Line::default();
        let start = self.styles.partition_point(|(span, _)| span.end <= range.start);
        for (span, style) in self.styles[start..].iter().take_while(|(span, _)| span.start < range.end) {
            line.push(&self.text[span.start.max(range.start)..span.end.min(range.end)], *style);
        }
        line.spans
    }
}

fn parse(text: &str, style: Style) -> (Source<'_>, Vec<Table>) {
    let mut source = Source { text, styles: vec![], images: vec![], cursor: 0 };
    let (mut stack, mut tables, mut table) = (vec![], vec![], None::<Table>);
    for (event, range) in Parser::new_ext(text, Options::ENABLE_TABLES).into_offset_iter() {
        let (parent, base) = stack.last().copied().unwrap_or((TagEnd::Paragraph, style));
        let accent = base.with(ACCENT).bold();
        let lead = if parent == TagEnd::Item { accent } else { base };
        match event {
            Event::Start(tag) => {
                source.style_to(range.start, lead);
                let style = match &tag {
                    Tag::Heading { .. } | Tag::Strong | Tag::TableHead => accent,
                    Tag::BlockQuote(_) => base.with(ACCENT).italic(),
                    Tag::Emphasis => base.italic(),
                    Tag::Link { .. } | Tag::Image { .. } => base.with(ACCENT).underlined(),
                    Tag::CodeBlock(_) => colored(GRAY),
                    _ => base,
                };
                match (&tag, &mut table) {
                    // Nested tables stay as written so list and quote markers aren't lost.
                    (Tag::Table(alignment), _) if stack.is_empty() => {
                        table = Some(Table { range, alignment: alignment.clone(), rows: vec![] });
                    }
                    (Tag::Image { dest_url, .. }, table) => {
                        let end = table.as_ref().map_or(range.end, |table| table.range.end);
                        let at = text[..end].trim_end_matches('\n').len();
                        source.images.push((at, dest_url.to_string()));
                    }
                    (Tag::TableHead | Tag::TableRow, Some(table)) => table.rows.push(vec![]),
                    (Tag::TableCell, Some(table)) => table.rows.last_mut().unwrap().push(range),
                    _ => {}
                }
                stack.push((tag.to_end(), style));
            }
            Event::End(tag) => {
                source.style_to(range.end, base);
                stack.pop();
                if tag == TagEnd::Table {
                    tables.extend(table.take());
                }
            }
            event => {
                source.style_to(range.start, lead);
                let style = match event {
                    Event::Code(_) => base.with(Color::Yellow),
                    Event::Text(_) if parent == TagEnd::CodeBlock => colored(Color::Green),
                    _ => base,
                };
                source.style_to(range.end, style);
            }
        }
    }
    source.style_to(text.len(), style);
    (source, tables)
}

fn table_lines(source: &Source, table: &Table, width: usize) -> Option<Vec<Line>> {
    let columns = table.alignment.len();
    if columns == 0 || columns * 2 + (columns - 1) * 3 > width {
        return None;
    }
    let cell = |range: &Range<usize>| {
        let text = &source.text[range.clone()];
        let start = range.start + text.len() - text.trim_start().len();
        let mut spans = source.spans(start..start + text.trim().len());
        // GFM table escapes aren't part of the displayed cell, even in code spans.
        spans.iter_mut().for_each(|span| span.text = span.text.replace("\\|", "|"));
        Line { spans }
    };
    let rows: Vec<Vec<Line>> = table.rows.iter().map(|row| row.iter().map(cell).collect()).collect();
    let available = width - (columns - 1) * 3;
    let mut sizes: Vec<_> = (0..columns)
        .map(|col| rows.iter().filter_map(|row| row.get(col)).map(Line::width).max().unwrap_or(0).clamp(2, available))
        .collect();
    while sizes.iter().sum::<usize>() > available {
        *sizes.iter_mut().max().unwrap() -= 1;
    }
    let mut lines = vec![];
    for (index, cells) in rows.iter().enumerate() {
        let base = if index == 0 { colored(ACCENT).bold() } else { plain() };
        let cells: Vec<_> = sizes
            .iter()
            .enumerate()
            .map(|(col, &size)| cells.get(col).map_or(vec![], |cell| wrap(cell, size)))
            .collect();
        for part in 0..cells.iter().map(Vec::len).max().unwrap_or(1).max(1) {
            let mut line = Line::default();
            for (col, &size) in sizes.iter().enumerate() {
                if col > 0 {
                    line.push(" │ ", colored(GRAY));
                }
                let cell = cells[col].get(part).cloned().unwrap_or_default();
                let padding = size - cell.width();
                let left = match table.alignment[col] {
                    Alignment::None | Alignment::Left => 0,
                    Alignment::Center => padding / 2,
                    Alignment::Right => padding,
                };
                line = line.and(" ".repeat(left), base).append(cell).and(" ".repeat(padding - left), base);
            }
            lines.push(line);
        }
        if index == 0 {
            let rule = sizes.iter().map(|&size| "─".repeat(size)).collect::<Vec<_>>().join("─┼─");
            lines.push(Line::new(rule, colored(GRAY)));
        }
    }
    Some(lines)
}

fn section(source: &Source, tables: &[Table], range: Range<usize>, width: usize) -> Vec<Line> {
    let mut output = Line::default();
    let mut cursor = range.start;
    for table in tables.iter().filter(|table| range.contains(&table.range.start)) {
        let Some(lines) = table_lines(source, table, width) else { continue };
        let start = source.text[..table.range.start].rfind('\n').map_or(0, |i| i + 1);
        output.spans.extend(source.spans(cursor..start));
        for (i, line) in lines.into_iter().enumerate() {
            output = if i > 0 { output.and("\n", plain()) } else { output }.append(line);
        }
        cursor = table.range.end.min(range.end);
        if source.text[table.range.start..cursor].ends_with('\n') {
            output.push("\n", plain());
        }
    }
    output.spans.extend(source.spans(cursor..range.end));
    wrap(&output, width)
}

pub fn render(text: &str, style: Style, width: usize, dir: Option<&Path>) -> Vec<Line> {
    let (source, tables) = parse(text, style);
    let mut lines = vec![];
    let mut start = 0;
    if let Some(dir) = dir.filter(|_| term::graphics()) {
        for &(at, ref link) in &source.images {
            let Some(image) = picture::file(dir, link, width.saturating_sub(2)) else { continue };
            if at > start {
                let end = text[at..].find('\n').map_or(text.len(), |i| at + i);
                lines.extend(section(&source, &tables, start..end, width));
                start = end + 1;
            }
            lines.extend(image);
        }
    }
    if start < text.len() {
        lines.extend(section(&source, &tables, start..text.len(), width));
    }
    lines
}
