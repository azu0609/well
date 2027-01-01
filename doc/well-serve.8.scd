well-serve(8)

# NAME

well-serve - serve well sessions over HTTP

# SYNOPSIS

*well-serve* [_address_]

# DESCRIPTION

well-serve lets programs on other machines, such as a phone, use well sessions.
It turns their HTTP requests into what well(5) asks of any client: reading
session files, delivering to inboxes, waking sessions and stopping runners.
It runs no agent and keeps no state beyond a list of the deliveries it has
made and the commands it is running, so it can be stopped or restarted at any
time, and nothing but those commands notices whether it runs at all.

It listens on _address_, 127.0.0.1:7070 unless given, and neither
authenticates nor encrypts. Give it an address only you can reach.

A machine that is asleep answers nobody, so well-serve keeps it from suspending
for as long as it runs, the way a runner does; see *RUNNER* in well(5).

Below, _path_ is a session's canonical path, as in well(5), without its
leading slash. A session is served if it has an inbox. A POST to its inbox,
for a path that ends in .well in a directory that exists, creates the session
first. A _dir_ is an absolute path, or one starting with ~/, of a directory
that exists.

# REQUESTS

*GET /sessions*
	The session list as server-sent events. A summary of a session is a JSON
	object of its path, size, recency as "time", state as well(5) defines it, whether a
	runner holds it, whether it is unread, its "opening" and "last", the first
	500 characters of its first and last messages, and its directory's icon as
	in well(5), or null. The opening is null if the session's name was not
	made from it, so was chosen.
	The first event, *sessions*, is an array of the summaries of every session, newest first.
	Then *session* is a summary, of a session that is new or has changed, and
	*gone* the path of one that is no longer served. A comment every 15
	seconds keeps the connection honest.

*POST /sessions?dir=*_dir_
	Creates a session for the message in the body, as well-tui(1) does before
	sending it: in .well/ under _dir_, named after the message's first words.
	It delivers nothing, and answers with the new session's path.

*GET /mentions?dir=*_dir_*&q=*_query_
	What a mention starting with _query_ could be, in a session whose
	directory is _dir_, one path per line, found as the interface of well(1)
	finds them: the hundred likeliest. A query that is not a path is matched
	against the files under _dir_, and fails if their list passes 8 MiB.

*POST /mentions?dir=*_dir_[*&session=*_path_]
	What the message in the body would bring along, sent to a session whose
	directory is _dir_, one JSON object per line for each file it mentions
	that it brings: the path as written, as "path", the file, and its "kind",
	image, audio or text, with a text's "lines" and its first lines as
	"head"; see *MENTIONS* in well(5). The viewable extensions are those of
	the session at _path_, or else the environment's.

*GET /commands?dir=*_dir_[*&session=*_path_]*&q=*_text_
	What could complete _text_, a message starting with /, typed in the
	session at _path_, or before there is one, in _dir_: a JSON object of
	"typed", the end of _text_ the offers replace, and "offers", each with the
	"text" to put there, a "label" and a "desc". See *COMMANDS* in well(5).

*GET /commands?dir=*_dir_[*&session=*_path_]*&prefix=*_prefix_
	All candidates before filtering, one per line, optionally followed by a
	tab and a description. Send / for command names, or everything up to
	but not including the word being typed for argument completion. The
	client can filter and quote the results as that word changes.

*POST /commands?id=*_id_*&dir=*_dir_[*&session=*_path_]
	Starts the command the body invokes, there, and answers without waiting
	for it. _id_ is the client's own, as for an inbox, and names the command
	below; one already started is not started again.

*GET /commands/*_id_
	The command as server-sent events: *output*, a string, is more of its
	standard output, the first holding all there is so far. The last is
	*failed*, a string saying why, or *done*, a JSON object describing
	the files it left in WELL_CLIENT: "open",
	"input" and "clipboard" as strings or null, "inbox" as an array of
	entries and "quit" as a boolean. A nonempty "open" is made absolute and
	its session created. The client switches sessions before delivering the
	entries to the inbox, or keeps settings for the first message; see
	*COMMANDS* in well(5). A comment every 15 quiet seconds keeps the
	connection honest.

	Disconnecting leaves the command running, to be asked for again until
	an hour after it ends. Then, or once well-serve restarts, this fails
	with 404. Restarting its systemd unit also stops what it was running.

*DELETE /commands/*_id_
	Stops the command, which then ends as *failed*.

*POST /files?name=*_name_
	Stores the body in $XDG_CACHE_HOME/well/files/ under _name_, prefixed with
	the time, and answers with its path, for a message to mention.
	_name_ may hold no slash and not start with a dot.

*GET /models*
	One JSON object per line for every model the endpoint of well(5) lists:
	its name as "model", and as "context" the input tokens it takes, if the
	endpoint says. Fails with 502 if the endpoint cannot be asked.

*GET /home*
	The Android new-session home as server-sent events. The first event,
	*home*, is a JSON object with "html" and "data", the contents of
	index.html as a string and data.json as a JSON value, respectively.
	Missing, unreadable or invalid files give null, as does blank HTML.
	Another *home* replaces the document when index.html changes; a *data*
	event replaces just the JSON value when data.json changes. A comment
	every 15 seconds keeps the connection honest.

*GET /host*
	Who this host is, as a JSON object: its "hostname", its "name", which
	falls back to the hostname, and its "icon", an Iconify "name" such as
	solar:server-2-bold-duotone with an ARGB "tint", either of which may be
	absent or null, for clients to show the same host the same way.

*PUT /host*
	Changes the keys the body's JSON object holds, leaving the rest, and
	answers as *GET /host* does. A "name" is a line of up to 64 characters,
	empty to go back to the hostname; an "icon" is null or as above.

*PUT /icon?dir=*_dir_
	Makes the body the icon of _dir_, as in well(5), or removes it if the body
	is null.

*GET /session/*_path_
	The session as server-sent events; see *EVENTS*. A client resuming sends
	the last event id it saw in Last-Event-ID, or as ?from=; otherwise the
	stream starts at the beginning of the file.

*GET /session/*_path_*/image?src=*_link_
	The PNG, JPEG, GIF or WebP file a Markdown image links to, as bytes with
	its media type, or 404 if unavailable. The link is resolved relative to
	the session's directory and must stay within it, even through symlinks.
	Files larger than 20 MiB are not served.

*DELETE /session/*_path_
	Deletes the session and its children, as in well(5), stopping whichever
	are running, and answers once they are gone.

*POST /session/*_path_*/inbox?id=*_id_
	Delivers the body to the session's inbox, then wakes it.
	application/json is one JSON inbox entry as in well(5); anything else
	is a message's text.

	_id_ is the client's own, of letters, digits, - and \_, and makes the
	request safe to repeat: an _id_ already delivered to the session is
	answered as if it had just been, without delivering it again.

*GET /session/*_path_*/tree*
	The session's steps, and those of every session beside it that shares
	its first step, one JSON object per line, parents before children: the
	index of its parent line, its step number, the byte offset where it
	ends, whether it is a message, what it says (the message, the reply,
	or else the calls it makes or answers, as $ or ✓ and ✗ and the command),
	the sessions that hold it, and the sessions that end with it.

*POST /session/*_path_*/fork?end=*_end_
	Copies the session up to _end_, where one of its steps ends, into a new
	session beside it, and answers with the new session's path.

*DELETE /session/*_path_*/inbox/*_name_
	Recalls a queued entry a runner has not taken yet, by its name in new/.
	Fails with 409 if one has.

*POST /session/*_path_*/stop*
	Stops the runner, and answers once it is gone, waking the session again
	if anything is still in its inbox. Fails with 409 if there is no runner.

# EVENTS

Every event's data is one JSON value.

*line*
	One line of the session file, verbatim. Its id is the byte offset just past
	the line, so resuming from an id never repeats or skips a line. Only
	complete lines are sent.

*live*
	An array of {"kind":_kind_,"id":_id_,"name":_name_,"text":_text_}: the items the runner
	is streaming, as its socket says, whenever that changes; each leaves it as
	soon as its line is sent. It has no id, so it
	never moves where a client resumes from.

*inbox*
	An array of {"name":_name_,"text":_text_} for a message, with "from":_path_
	when another session sent it, and
	{"name":_name_,"line":_line_} for a well.set, well.seen or well.compact:
	what is queued and not yet in the session file, whenever that changes,
	entries in cur/ first, then those in new/, each by name.

*running*
	true or false, whenever that changes.

*reset*
	null, with an empty id line, so the client forgets the last one. The file
	shrank, changed inode, or the client's offset is past its end or not at
	the end of a line; the client drops what it has, and the stream starts
	over from the beginning.

On connecting, a client gets every line after its offset, then whether the
session is running, what is streaming, if anything, and what is queued. A
comment every 15 seconds keeps the connection honest.

# WAKING

well-serve wakes a session with:

```
systemd-run --user --collect --quiet well path
```

so a runner belongs to systemd, not to well-serve or the request that caused
it; restarting well-serve kills nothing. The runner gets the environment of
systemd --user, see environment.d(5), plus every WELL\_ and OPENAI\_ variable
well-serve itself has.

# NAMES

An inbox entry well-serve delivers is named _ns_.serve-_id_: well-serve's own
clock, so the order of deliveries never depends on a phone's clock, then
serve- and the client's _id_, by which a client finds its own entries.
well-serve remembers the last thousand ids it delivered to each session.

# FILES

$XDG_CONFIG_HOME/well/home/index.html, $XDG_CONFIG_HOME/well/home/data.json
	Optional home layout and live data, each up to 1 MiB of UTF-8. Publish
	by renaming into place. Anyone who can reach the server can read both.
	See */home* in well-tui(1).

$XDG_CONFIG_HOME/well/host.json
	What *PUT /host* stored.

$XDG_STATE_HOME/well-serve/_path_/delivered
	The ids well-serve has delivered to a session, one per line, newest last.

# EXAMPLES

Run it for your user on the LAN:

```
systemd-run --user --unit well-serve well-serve 192.168.1.2:7070
```

Follow a session from another machine:

```
curl -N http://192.168.1.2:7070/session/home/u/notes/a.well
```

Send it a message:

```
curl -d 'how did it go?' \\
  'http://192.168.1.2:7070/session/home/u/notes/a.well/inbox?id=1'
```

# CAVEATS

Anyone who reaches _address_ can drive every session you have, and run every
command you have installed, */sh* among them, with arguments of their choosing. Keep it on a
network only you are on.

A request repeated after a thousand other deliveries to the same session is
delivered again.

# OPEN QUESTIONS

- Telling a phone that is asleep about something needs a push service; the
  wake command is where a notifier would hook in.

# SEE ALSO

well(5), systemd-run(1), environment.d(5)
