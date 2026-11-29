mod agent;
mod bash;
mod model;
mod process;
mod session;
mod window;

use gtk::{gio, glib, prelude::*};
use std::{cell::RefCell, collections::HashMap, env, fs, path::PathBuf, rc::Rc};
use window::View;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

fn session() -> Result<PathBuf> {
    let mut args = env::args_os().skip(1);
    let path = match args.next() {
        Some(path) => PathBuf::from(path),
        None => glib::DateTime::now_local()?.format("%F-%H%M%S.well")?.as_str().into(),
    };
    let prompt = args.map(|arg| arg.to_string_lossy().into_owned()).collect::<Vec<_>>().join(" ");
    if prompt.is_empty() {
        fs::OpenOptions::new().create(true).append(true).open(&path)?;
    } else {
        session::append(&path, &session::user(&prompt))?;
    }
    Ok(path.canonicalize()?)
}

fn main() -> glib::ExitCode {
    let path = match session() {
        Ok(path) => path,
        Err(error) => {
            eprintln!("well: {error}");
            return glib::ExitCode::FAILURE;
        }
    };
    let app = gtk::Application::new(Some("dev.well"), gio::ApplicationFlags::HANDLES_OPEN);
    let views: Rc<RefCell<HashMap<PathBuf, Rc<View>>>> = Rc::default();
    app.connect_open(move |app, files, _| {
        for path in files.iter().filter_map(|file| file.path()) {
            if let Some(view) = views.borrow().get(&path) {
                view.window.present();
                continue;
            }
            let view = View::open(app, path.clone());
            let open = views.clone();
            let closing = path.clone();
            view.window.connect_close_request(move |_| {
                open.borrow_mut().remove(&closing).inspect(|view| view.stop());
                glib::Propagation::Proceed
            });
            views.borrow_mut().insert(path, view);
        }
    });
    app.connect_activate(|app| {
        if let Some(window) = app.active_window() {
            window.present();
        }
    });
    app.connect_shutdown(|_| process::kill_all());
    app.run_with_args(&["well".into(), path.to_string_lossy()])
}
