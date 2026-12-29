Well's Android home replaces the new-session greeting on this host. Read the existing layout first. Edit `${XDG_CONFIG_HOME:-$HOME/.config}/well/home/index.html`, creating its directory if needed. Write a self-contained HTML fragment (style, markup, inline script), not an entire page. Publish by renaming a temporary file in the same directory. Keep each file under 1 MiB. No rebuild or restart needed.

Use responsive CSS, inline SVG, canvas or data images. No network, filesystem, external resources, navigation or native bridge. Prefer taps, not drag gestures. Compose owns the drawer, scrolling, margins, host/directory chips and composer. The body sizes the view: give it natural content height, not viewport units, fixed positioning or internal scrolling. Aim for a glanceable composition at 300–660 CSS px wide, graceful at smaller widths. Use the supplied .grid and .tile classes or your own styles.

CSS properties: --surface, --surface-container, --text, --muted, --accent, --on-accent, --line, --fill, --gap, --padding, --radius, --title-size, --body-size, --caption-size, --margin (already outside the view), --readable-width. System fonts and color-scheme follow the app.

window.well is available before your script runs. It contains host (display name), dir (selected directory), online, sessions (host-wide counts: total, running, unread ready to read), and data (the JSON value of data.json beside index.html, otherwise null). Read window.well afresh on each wellchange. Use textContent for untrusted data. For example:

```html
<section class="tile" id="status"></section>
<script>
  function render() {
    document.querySelector('#status').textContent = well.data?.message ?? `${well.sessions.running} running on ${well.host}`
  }
  addEventListener('wellchange', render)
  render()
</script>
```

The host can publish new data.json atomically from a script, hook or timer. Well watches the files; it doesn't run providers. Data updates and opening a conversation preserve local UI state. The page may pause while hidden; use timestamps for timers. Changing the HTML, switching hosts or closing the app can recreate it. Don't put secrets in either file. Ask before installing background jobs.
