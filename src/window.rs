use crate::{
    agent::{self, Event},
    model::Live,
    session::{self, Kind, Next},
};
use gtk::{gdk, glib, pango, prelude::*};
use serde_json::Value;
use std::{
    cell::RefCell,
    fs,
    path::PathBuf,
    rc::Rc,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    thread,
    time::{Duration, SystemTime},
};

const PREVIEW_LINES: usize = 12;

pub struct View {
    pub window: gtk::ApplicationWindow,
    path: PathBuf,
    scroll: gtk::ScrolledWindow,
    transcript: gtk::TextView,
    input: gtk::TextView,
    tx: async_channel::Sender<Event>,
    state: RefCell<State>,
}

#[derive(Default)]
struct State {
    seen: Option<(u64, SystemTime)>,
    cancel: Option<Arc<AtomicBool>>,
    live: Vec<(Kind, String)>,
}

fn tag(kind: Kind) -> gtk::TextTag {
    let dim = gdk::RGBA::new(0.5, 0.5, 0.5, 1.0);
    let tag = gtk::TextTag::builder().name(format!("{kind:?}"));
    match kind {
        Kind::User => tag.weight(700),
        Kind::Thought => tag.style(pango::Style::Italic).foreground_rgba(&dim),
        Kind::Agent => tag,
        Kind::Call => tag.family("monospace").weight(700),
        Kind::Output => tag.family("monospace").foreground_rgba(&dim),
        Kind::Error => tag.foreground("#e01b24"),
    }
    .build()
}

fn shown(kind: Kind, text: &str) -> String {
    let text = text.trim_matches('\n').trim_end();
    let lines: Vec<_> = text.lines().collect();
    if kind != Kind::Output || lines.len() <= PREVIEW_LINES {
        return text.into();
    }
    format!("{}\n… {} more lines", lines[..PREVIEW_LINES].join("\n"), lines.len() - PREVIEW_LINES)
}

impl View {
    pub fn open(app: &gtk::Application, path: PathBuf) -> Rc<Self> {
        let margins = |view: gtk::TextView| {
            view.set_left_margin(18);
            view.set_right_margin(18);
            view.set_top_margin(14);
            view.set_bottom_margin(14);
            view.set_wrap_mode(gtk::WrapMode::WordChar);
            view
        };
        let transcript = margins(gtk::TextView::builder().editable(false).cursor_visible(false).build());
        let buffer = transcript.buffer();
        for kind in [Kind::User, Kind::Thought, Kind::Agent, Kind::Call, Kind::Output, Kind::Error] {
            buffer.tag_table().add(&tag(kind));
        }
        buffer.create_mark(Some("end"), &buffer.end_iter(), false);
        let input = margins(gtk::TextView::builder().accepts_tab(false).build());
        let scroll = gtk::ScrolledWindow::builder().child(&transcript).vexpand(true).build();
        let entry =
            gtk::ScrolledWindow::builder().child(&input).max_content_height(240).propagate_natural_height(true).build();
        for scrolled in [&scroll, &entry] {
            scrolled.set_hscrollbar_policy(gtk::PolicyType::Never);
        }
        let column = gtk::Box::new(gtk::Orientation::Vertical, 0);
        column.append(&scroll);
        column.append(&gtk::Separator::new(gtk::Orientation::Horizontal));
        column.append(&entry);
        let window = gtk::ApplicationWindow::builder()
            .application(app)
            .default_width(760)
            .default_height(860)
            .child(&column)
            .build();
        let (tx, rx) = async_channel::unbounded();
        let view = Rc::new(View { window, path, scroll, transcript, input, tx, state: RefCell::default() });

        let keys = gtk::EventControllerKey::new();
        let weak = Rc::downgrade(&view);
        keys.connect_key_pressed(move |_, key, _, modifiers| {
            let enter = matches!(key, gdk::Key::Return | gdk::Key::KP_Enter);
            if !enter || modifiers.contains(gdk::ModifierType::SHIFT_MASK) {
                return glib::Propagation::Proceed;
            }
            weak.upgrade().inspect(|view| view.submit());
            glib::Propagation::Stop
        });
        view.input.add_controller(keys);

        let escape = gtk::EventControllerKey::new();
        let weak = Rc::downgrade(&view);
        escape.connect_key_pressed(move |_, key, _, _| {
            if key != gdk::Key::Escape {
                return glib::Propagation::Proceed;
            }
            weak.upgrade().inspect(|view| view.stop());
            glib::Propagation::Stop
        });
        view.window.add_controller(escape);

        let weak = Rc::downgrade(&view);
        glib::timeout_add_local(Duration::from_secs(1), move || match weak.upgrade() {
            Some(view) => {
                view.refresh();
                glib::ControlFlow::Continue
            }
            None => glib::ControlFlow::Break,
        });

        let weak = Rc::downgrade(&view);
        glib::spawn_future_local(async move {
            while let Ok(event) = rx.recv().await {
                let Some(view) = weak.upgrade() else { break };
                view.handle(event);
            }
        });

        view.title();
        view.refresh();
        view.window.present();
        view.input.grab_focus();
        view
    }

    pub fn stop(&self) {
        if let Some(cancel) = &self.state.borrow().cancel {
            cancel.store(true, Ordering::Relaxed);
        }
    }

    fn running(&self) -> bool {
        self.state.borrow().cancel.is_some()
    }

    fn title(&self) {
        let name = self.path.file_stem().unwrap_or_default().to_string_lossy();
        self.window.set_title(Some(&if self.running() { format!("{name} · running") } else { name.into() }));
    }

    fn handle(&self, event: Event) {
        match event {
            Event::Live(Live::Start(kind)) => self.state.borrow_mut().live.push((kind, String::new())),
            Event::Live(Live::Text(text)) => {
                let Some((kind, first)) = self.state.borrow_mut().live.last_mut().map(|(kind, live)| {
                    let first = live.is_empty();
                    live.push_str(&text);
                    (*kind, first)
                }) else {
                    return;
                };
                self.write(kind, &text, first);
            }
            Event::Saved => {
                let mut state = self.state.borrow_mut();
                state.live.clear();
                state.seen = None;
                drop(state);
                self.refresh();
            }
            Event::Failed(error) => {
                self.state.borrow_mut().live.push((Kind::Error, error.clone()));
                self.write(Kind::Error, &error, true);
            }
            Event::Done { finished } => {
                self.state.borrow_mut().cancel = None;
                self.title();
                if !self.window.is_active() {
                    self.window.present();
                }
                if finished {
                    self.resume();
                }
            }
        }
    }

    fn refresh(&self) {
        let seen = fs::metadata(&self.path).ok().and_then(|meta| Some((meta.len(), meta.modified().ok()?)));
        if seen.is_some() && seen == self.state.borrow().seen {
            return;
        }
        self.state.borrow_mut().seen = seen;
        match session::load(&self.path) {
            Ok(items) => {
                self.render(&items);
                if !self.running() && !matches!(session::next(&items), Next::Idle) {
                    self.start();
                }
            }
            Err(error) => {
                self.render(&[]);
                self.write(Kind::Error, &error.to_string(), true);
            }
        }
    }

    fn resume(&self) {
        if let Ok(items) = session::load(&self.path)
            && !matches!(session::next(&items), Next::Idle)
            && !self.running()
        {
            self.start();
        }
    }

    fn start(&self) {
        let cancel = Arc::new(AtomicBool::new(false));
        self.state.borrow_mut().cancel = Some(cancel.clone());
        let (path, tx) = (self.path.clone(), self.tx.clone());
        thread::spawn(move || {
            agent::run(&path, &cancel, |event| {
                let _ = tx.send_blocking(event);
            })
        });
        self.title();
    }

    fn submit(&self) {
        let buffer = self.input.buffer();
        let text = buffer.text(&buffer.start_iter(), &buffer.end_iter(), false).trim().to_owned();
        if text.is_empty() {
            return self.resume();
        }
        match session::append(&self.path, &session::user(&text)) {
            Ok(()) => {
                buffer.set_text("");
                self.refresh();
            }
            Err(error) => self.write(Kind::Error, &error.to_string(), true),
        }
    }

    fn render(&self, items: &[Value]) {
        let follow = self.at_bottom();
        self.transcript.buffer().set_text("");
        for (kind, text) in session::blocks(items) {
            self.write(kind, &shown(kind, &text), true);
        }
        for (kind, text) in self.state.borrow().live.iter() {
            self.write(*kind, text, true);
        }
        if follow {
            self.follow();
        }
    }

    fn write(&self, kind: Kind, text: &str, new_block: bool) {
        if text.is_empty() {
            return;
        }
        let follow = self.at_bottom();
        let buffer = self.transcript.buffer();
        let name = format!("{kind:?}");
        let mut end = buffer.end_iter();
        if new_block && buffer.char_count() > 0 {
            buffer.insert(&mut end, "\n\n");
        }
        if new_block && kind == Kind::Call {
            buffer.insert_with_tags_by_name(&mut end, "$ ", &[&name]);
        }
        buffer.insert_with_tags_by_name(&mut end, text, &[&name]);
        if follow {
            self.follow();
        }
    }

    fn at_bottom(&self) -> bool {
        let adjustment = self.scroll.vadjustment();
        adjustment.value() + adjustment.page_size() >= adjustment.upper() - 32.0
    }

    fn follow(&self) {
        let end = self.transcript.buffer().mark("end").unwrap();
        self.transcript.scroll_to_mark(&end, 0.0, false, 0.0, 1.0);
    }
}
