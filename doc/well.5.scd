well(5)

# NAME

well - session files and the conventions around them

# SYNOPSIS

_name_.well

_directory_/.well/icon.json

$XDG_STATE_HOME/well/inbox/_path_/{tmp,new,cur}/

$XDG_STATE_HOME/well/sessions/_hash_

$XDG_CACHE_HOME/well/{files,output}/

$XDG_CONFIG_HOME/well/tools.d/_name_

$XDG_CONFIG_HOME/well/commands.d/_name_

$XDG_CONFIG_HOME/well/completions.d/_name_

$XDG_RUNTIME_DIR/well/_hash_

# DESCRIPTION

A session is a file. Everything well does is four rules around it:

- the *session file* holds the conversation and is the only durable state;
- the *inbox* is how a message gets into a session;
- the *lock* decides who runs it;
- the *socket* says whether anyone does, and what is streaming.

Any program that follows these rules is a client: well(1), well-tui(1),
a timer, a shell script, a network gateway. There is no
daemon, and no client is special.

Below, _path_ stands for the session file's canonical path, so the inbox of
/home/u/notes/a.well is $XDG_STATE_HOME/well/inbox/home/u/notes/a.well/.

# SESSION FILE

A session file's name ends in .well. Its content is UTF-8 JSON Lines: one
object per line, each ending in a newline. A last line without its newline is
still being written; readers ignore it.

A session's _directory_ is the one above the nearest directory named .well
that its file is in, or else the one its file is in.

A session's _children_ are the sessions in the directory named after it,
without .well, beside its file, as review/ beside .well/review.well; for a
session in no .well directory, such as notes.well, in .well/notes/ beside it.
Either way they share its directory. Being a child means nothing else: it
says where a session was started, so people can find it.

A session started without a name goes in .well/ under the directory it is
started from, or, from inside another session, among that session's
children. A .well directory is created with a .gitignore that ignores
everything in it.

The file is append-only. It is never rewritten, truncated or reordered, so a
reader that has consumed _n_ bytes only ever needs what comes after byte _n_.
The one exception is a last line left without its newline by a runner that
died writing it: the next runner cuts it off, and no reader has read it.
To fork a session, copy a prefix of it into a new file. A reader that sees the
file shrink or change inode starts over.

Only the runner appends to a session file. Nothing else writes to it, ever.

Each line is one of:

*Responses API items*
	User, developer and assistant messages, reasoning, function_call and
	function_call_output, exactly as the API produced or accepts them. A
	message's content is always an array of parts. These are sent to the model
	verbatim, except that a user or developer message appearing between a
	function_call and its output is sent after the output. What a message
	mentions is inline, viewable files base64-encoded, so a session file is
	self-contained.

*{"type":"well.set","model":*_m_*,"effort":*_e_*,"context":*_n_*,"exts":*_x_*}*
	Changes the session's settings; see *SETTINGS*.

*{"type":"well.step","time":*_t_*}*
	Ends a step, at _t_ seconds since the Unix epoch; see *STEPS*.

*{"type":"well.seen"}*
	Someone has read the session up to here; see *STATE*.

*{"type":"well.compact"}*
	Starts a fresh context in the same session. The model gets only the
	items after the last well.compact, preceded by a developer message
	pointing it to its own session file for what came before. Nothing is
	summarised or removed. The session keeps its settings and its state.

Lines whose type begins with "well." are never sent to the model.

# STEPS

Every item belongs to a step: the items since the well.step before it, up to
the well.step that ends them. A runner prepares the whole step before
appending it; see *CAVEATS*. A step is one of:

*a message*
	The user message a runner took from the inbox. A message from another
	session comes after a developer message telling the model so, and its
	well.step names the sender's _path_ as "from". When the message brings
	files along, "brought" lists them in the order of their parts, each with
	its "path" as the message wrote it, its "kind", one of "image", "audio" and
	"text", and, for text, its number of "lines"; see *MENTIONS*.

*a model reply*
	The items of the reply. Its well.step names the model that gave it, as
	"model", and what it used, as "input_tokens", "output_tokens" and, when
	the API says how many input tokens came from cache, "cached_tokens".

*a function call*
	The function_call_output answering one call. Its well.step has the exit
	code of the tool as "code", or "error":_text_ if it could not run or was
	interrupted.

A well.step with "stopped":true ends a step that was stopped, and one with
"failed":_text_ a step that failed, such as a model reply the API refused.
Either may end a step with no items.

Items after the last well.step are a step not yet whole: readers leave them
for when it is.

# STATE

A session's state is derived from its whole steps, never stored. When the last
well.step says the step was stopped or failed, the session is *stopped* or
*failed*. Otherwise, when some function_call has no output, or the last item is
a user message or a function_call_output, the session is *owed*: the model is
owed a reply, or a call an answer. A runner is working on it, or the next one
will. Otherwise, the session is *idle*. An empty session is idle.

A session is *unread* when a well.step follows its last well.seen, or, having
none, when it has any well.step. A client that shows a session to
someone delivers a well.seen once nobody is running it, the session is not
owed and no well.seen is queued; one that merely sends, like well(1), does not.

A *turn* is the steps from a message to the first step after which the session
is no longer owed. Nothing carries on a turn that was stopped or failed. To
retry or resume one, send another message.

# SETTINGS

A session's model, effort, context window and viewable extensions are each
the latest value a well.set line gives it. A well.set line may give any of
the four; one it leaves out keeps its value, and one it gives as null leaves
the session without it.

When the runner takes the first message, it writes a well.set just before
it for any settings no well.set has given yet. It takes these from WELL_MODEL,
WELL_EFFORT, WELL_CONTEXT and WELL_EXTS, using null for each absent value.
A setting already given, even as null, is left alone.

The runner reads the settings before every model reply. A session keeps them
whoever wakes it, and a change reaches whichever runner the session has from
its next reply on.

The context window is never sent to the model. A client measures how full
it is by the input_tokens of the latest model reply since the last
well.compact, or zero if there has been none. At 95% or more, the runner
appends a well.compact before taking new messages, once all calls have
answers. It checks again when the window changes. Without a window, or with
one of zero, only an explicit well.compact starts a fresh context.

The viewable extensions are a comma-separated list of the file extensions the
model can see, such as png,jpeg,wav, matched against what a file is rather
than what it is named. Without them the model is shown no images or audio.

# INBOX

To send a message, write it into _inbox_/tmp/, then rename it into
_inbox_/new/, where _inbox_ is $XDG_STATE_HOME/well/inbox/_path_. The rename is the
delivery, so a half-written message is never seen.

Whoever needs the inbox and finds it missing creates it.

A message is a file holding its text; see *MENTIONS* for what else it can
bring. An empty message is discarded.

An entry whose name ends in .json holds one JSON object: a message as
{"text":_text_,"from":_path_}, "from" being optional, or a single well.set,
well.seen or well.compact line, appended as it is. One holding anything else
is discarded.

Names in new/ sort in delivery order: the time in nanoseconds, a dot, then
anything making it unique.

A message sent from inside another session names it as "from".

A message can be recalled by deleting it from new/ before a runner takes it.

After delivering, the sender wakes the session. Delivering without waking is
allowed; the entry waits for the next run.

# MENTIONS

A message mentions a file with @ at its start or after whitespace, followed by
a path up to the next whitespace, or by a path in double quotes, where \\" and
\\\\ stand for " and \\. A path is relative to the receiving session's
directory, unless it starts with / or ~/.

The runner reads what a message mentions when it takes the message from the
inbox, and appends a user message whose first part is the text as written,
followed by one part for each file mentioned, once each:

- a PNG, JPEG, GIF, WebP, WAV, MP3, OGG, M4A or WebM file whose kind is
  among the session's viewable extensions (see *SETTINGS*), of up to 20 MiB,
  as a text part "Image: _path_" or "Audio: _path_" followed by the file, at
  most 8 to a message;
- UTF-8 text of up to 1 MiB, as text beginning with a line "File: _path_",
  up to 4 MiB in all.

_path_ is the path as the message wrote it.

A mention of anything else, or of nothing, stays mere text; a message is never
refused for what it mentions.

$XDG_CACHE_HOME/well/files/ is where clients put files for a message to
mention, such as uploads. It belongs to no session: once taken, what a message
mentions is in the session file, and the path is mere text.

# RUNNER

The runner is the process holding an exclusive flock(2) on the session file.
There is at most one per session.

Only runners take the lock. A client must never lock a session file to look at
it: a runner arriving at that moment would find it taken and leave, and the
message that woke it would wait unseen. To learn whether a session is running,
and by which process, connect to its socket; see *SOCKET*.

To *wake* a session is to start a runner for it. If the lock is taken, the new
runner exits at once; the one running will see the inbox.

A runner:

. takes the lock, or exits, cuts off a last line without its newline, and
  binds the socket;
. finishes what a runner that died left: ends a step not yet whole with a
  well.step of its own, then answers every function_call without output
  with "[interrupted]" and the error "interrupted". If the session was
  stopped, it finishes cancelling the calls instead, leaving the session
  stopped. A call is only ever run by the runner whose model reply asked
  for it;
. drains the inbox: moves each entry in new/, in name order, into cur/,
  appends what it carries, and deletes it. Entries already in cur/ were left
  by a runner that died, and go first. A well.seen on a session already read
  is discarded, as is a well.compact on an empty context. A well.set,
  well.seen or well.compact line alone never begins a turn;
. while the session is owed, gets a model reply, or else runs every open
  function call at once, appending each answer as its own step the moment
  it is done, and then drains the inbox again. A step that fails is appended
  as a failed well.step;
. removes the socket and stops accepting on it, releases the lock, then
  closes the connections it still has. It checks again: if the inbox is not
  empty, it starts over; otherwise it exits.

While the session is owed, the runner keeps the machine from suspending, with
systemd-inhibit(1) where there is one that lets it. Closing a laptop's lid
still suspends it, unless logind.conf(5) says otherwise.

To steer a running session, deliver to it: the runner takes the message
after the reply or calls under way, and the model's next reply sees it.

To stop one, send its runner SIGINT, SIGTERM or SIGHUP. The runner kills the
process group of every step under way, answers open function calls with "[cancelled by
user]" in stopped steps, or else, if the session is still owed, appends a
stopped well.step, then releases the lock and exits. What is still in
the inbox stays there, and can still be recalled, until the next wake.

A stop is done only once the lock is released, which a client connected to
the socket sees as the connection closing. A client that stops a session waits
for that, then wakes it if anything is in the inbox, so what was queued, even
during the stop, runs next. One that merely quits does not.

A runner belongs to whoever started it, and stops when that process dies.
Closing a terminal stops the runner that terminal started, and no other. A runner started by a timer, a gateway,
systemd-run(1) or a session sending to another lives until the inbox is
empty. Viewing a session never makes
anyone its owner; any client may signal its runner.

well-tui(1) is a client like any other.

# SOCKET

While it holds the lock, the runner listens on a Unix socket at
$XDG_RUNTIME_DIR/well/_hash_, or ~/.cache/well/_hash_ without XDG_RUNTIME_DIR,
where _hash_ is the 64-bit FNV-1a hash of _path_ in 16 lowercase hex digits.

A session whose socket accepts a connection is running, and SO_PEERCRED on
that connection names its runner. A socket that refuses is stale.

The runner writes to every connection, one JSON value per line, what it is
streaming:

*{"start":{"kind":*_kind_*,"id":*_id_*,"name":*_name_*,"text":*_text_*}}*
	A new item started streaming after those before it; _kind_ is thought,
	agent, call or output. _id_ is the id of the line it becomes, or for
	output the call_id of the call it answers. _name_ is the tool's name
	for call and output, and empty otherwise.

*{"push":{"id":*_id_*,"text":*_text_*}}*
	More text arrived for the item _id_.

*"clear"*
	Nothing is streaming; what was is in the session file, unless it failed.

An item is in the session file once the step holding it is whole, which may be
before the clear. Reading the socket before the file therefore never shows an item
twice, nor an item missing. A new connection first gets each item streaming as a
start with its text so far. A connection that does not keep up is closed;
connect again. What the socket says, the session file will hold; nothing the runner
writes is ever read back.

# INSTRUCTIONS

Before its first model reply, after the inbox has been drained, a runner
builds the model's instructions from the files in $XDG_CONFIG_HOME/well/agents.d/
in name order, skipping dot files. There is no built-in prompt.

An executable file is run in the session's directory with a 10 second limit,
with WELL_SESSION and the session's settings as WELL_MODEL, WELL_EFFORT,
WELL_CONTEXT and WELL_EXTS in its environment. Its output is used instead of
its contents; if it fails, so does the reply.

To tell the model the working directory and session path, for example, make
_agents.d/90-context_ executable with these contents:

```
#!/bin/sh
printf 'cwd:%s\\n\\nsession:%s\\n' "$PWD" "$WELL_SESSION"
```

A directory gets hooks of its own through a program
in agents.d that tells sessions apart by where it runs. Nothing found in a
session's directory is ever run by itself, so a cloned repository can say
things to the model but cannot run code by being there.

# TOOLS

A tool is an executable named after it, in $XDG_CONFIG_HOME/well/tools.d/
or in well/tools.d/ under one of $XDG_DATA_DIRS, /usr/local/share:/usr/share
unless set. The first file of a name, in that order, is the one; dot files are
skipped, and one that is not an executable file, such as a link to /dev/null,
hides the tools of that name behind it. well ships *bash*.

Before its first model reply, a runner asks each tool for its definition by
running it with the argument _describe_, as it runs an agents.d program. It
prints a JSON object with the tool's description and parameters, as the
Responses API takes them, and the runner adds its type and name; a tool that
prints nothing is not offered this run. If one fails, so does the reply.

To answer a call, the runner runs the tool with the call's arguments on
standard input, in the session's directory, with WELL_SESSION, WELL_VIEW and
WELL_EXTS set, TERM=dumb and NO_COLOR=1. The calls of one reply run at once, each with a
WELL_VIEW of its own. When the tool exits, what it left running in its
process group is killed. A call to a tool not offered is answered "[unknown
tool: _name_]".

The output is standard output and error together. Past 64 KiB, only the first
and last 32 KiB are kept, with a note of how much was left out between them and
of where all of it is: a new file in $XDG_CACHE_HOME/well/output/. A
non-zero exit or a stop is noted at the end.

A tool shows the model files by writing their paths, one per line, to the
file WELL_VIEW names. Each file of up to 20 MiB whose kind is among the
session's viewable extensions, at most 8, follows the output in the
function_call_output, which then is a list: the output as text, then the
text "Image: _path_" or "Audio: _path_" and the file for each. Anything else
is noted at the end of the output.

*bash* takes a command and, optionally, timeoutMs. It runs the command with
bash, after loading whatever direnv(1) has for it, with standard input empty.
Once timeoutMs is up, two minutes unless given, it kills the command. In it,
*view* _path_... shows the model files, _path_ made absolute; the tool's
description lists the session's viewable extensions, and *well*, which tells
the model how to talk to other sessions with --help.

# COMMANDS

A command is for whoever uses a client, never the model. It is an executable
in commands.d/, found as a tool is in tools.d/. well-tui(1) runs commands, and
well-serve(8) runs them for its clients, always on the host.

A message starting with /_name_ invokes the command of that name, or the only
one it starts; another is an error, never sent. A first word with another /
in it, such as /etc/hosts, is no command. The words after it are its
arguments, split at whitespace; double quotes keep one together, with \\" and
\\\\ inside them for " and \\. No shell sees them. All that follows the name is
also its standard input, as typed.

It runs in the session's directory with WELL_SESSION set, or before there is a
session, in the directory where it would be, without. It runs until it exits or
the user stops it, which kills its process group. Standard output must be
UTF-8 and is shown as it comes. A non-zero exit shows standard error after it
and puts the command back in the prompt if it is empty. No special output
is required: a link to uptime(1) in commands.d/ makes /uptime work.

To ask something of the client, a command writes files in $WELL_CLIENT, a
private, empty directory for this invocation. The client reads them only on
success and removes the directory either way. The files are regular files of
UTF-8 text. Output and files together are limited to 8 MiB.

*open*
	Switch to this session, relative to the directory, or, with an empty
	file, to a new one. A trailing newline is ignored.

*inbox*
	Deliver these entries, one JSON object per line as in *INBOX*, to the
	session switched to, or else this one, in order. The client wakes it as
	usual. Before there is a session, only well.set lines are accepted; the
	client keeps them for the first message.

*input*
	Put this text in the prompt, unsent, after whatever was typed there
	while the command ran.

*clipboard*
	Copy this text on the client, even when the command ran elsewhere.

*quit*
	Quit the client. The file's presence is enough.

An executable of the same name in completions.d/, found independently in
just the same way, completes the command's arguments. It gets the words
before the one being typed, in the same directory and environment but
without WELL_CLIENT, with standard input empty and for at most 10 seconds,
and must have no side effects. It prints one offer per
line, optionally followed by a tab and a description. The client matches the
word against each offer or its description, keeps them otherwise in the order
printed, and quotes them. With no such executable there are no offers. The
command itself is never run for completion.

well ships */new*, */resume*, */tree*, */model*, */compact*, */sh*, */home*, */copy* and
*/quit*; see well-tui(1). For example, commands.d/effort could be:

```
#!/bin/sh
jq -nc --arg effort "$1" '{type: "well.set", effort: $effort}' >>"$WELL_CLIENT/inbox"
```

And completions.d/effort:

```
#!/bin/sh
[ $# -eq 0 ] || exit 0
printf '%s\\n' low medium high
```

# SESSIONS

Whoever creates or runs a session links it as
$XDG_STATE_HOME/well/sessions/_hash_, with _hash_ as for its socket, so that
directory is the list of sessions. A link whose session file is gone is
skipped, and can be removed at any time. A session's recency is the time
of its last well.step, so reading it does not renew it, or, having none, its
file's mtime.

An inbox holds nothing but what is queued, so it can be removed whenever the
session is not running and nothing is queued, and a stale one, whose session
file is gone, at any time. Removing it discards whatever was still queued.

To delete a session, stop its runner and those of its children, then remove
their files, links and inboxes, and the directory its children are in.

A session's _color_, for clients that tell sessions apart, is base16 color
1 + _h_ mod 6, where _h_ is the 64-bit FNV-1a hash of _path_: one of red, green,
yellow, blue, magenta and cyan, as the terminal or theme has them.

A directory's _icon_, for clients that tell directories apart, is a JSON object
in .well/icon.json under it: an Iconify "name" such as
solar:waterdrops-bold-duotone and, optionally, an ARGB "tint" as a number.

# ENVIRONMENT

*WELL_MODEL*, *WELL_EFFORT*, *WELL_CONTEXT*, *WELL_EXTS*
	Defaults for the first message of a session; see *SETTINGS*.

*WELL_BASE_URL*, *WELL_API_KEY*
	Where the Responses API is, and the key to it. WELL_BASE_URL has no
	default; a reply without it, or without a model, fails.

*WELL_SESSION*
	Set to _path_ for tools, agents.d programs, commands and completions
	when there is a session.

Each of these but WELL_SESSION falls back to its OPENAI\_ counterpart, and
may be given instead as a file named by the variable with \_FILE appended.

A runner gets these from whoever started it. One started by a timer or
systemd-run(1) gets the environment of systemd --user, which environment.d(5)
sets, so they belong there as much as in your shell. well-serve(8) passes on
its own.

XDG_CONFIG_HOME, XDG_STATE_HOME and XDG_CACHE_HOME default to ~/.config,
~/.local/state and ~/.cache.

# EXAMPLES

List sessions, last written first:

```
find ~/.local/state/well/sessions -type l -printf '%l\\n' |
  xargs -rd '\\n' ls -dt -- 2>/dev/null
```

Send a message without the well command, then wake the session:

```
inbox=~/.local/state/well/inbox$(realpath a.well)
mkdir -p "$inbox/tmp" "$inbox/new"
name=$(date +%s%N).$$
printf '%s' 'how did it go?' > "$inbox/tmp/$name"
mv "$inbox/tmp/$name" "$inbox/new/"
well a.well < /dev/null
```

Ask about a photo, using the same inbox:

```
name=$(date +%s%N).$$
printf '%s' 'what is this? @~/photo.jpg' > "$inbox/tmp/$name"
mv "$inbox/tmp/$name" "$inbox/new/"
```

Switch the model, from the next reply on, whoever runs it:

```
name=$(date +%s%N).$$.json
printf '%s\\n' '{"type":"well.set","model":"gpt-x"}' > "$inbox/tmp/$name"
mv "$inbox/tmp/$name" "$inbox/new/"
well a.well < /dev/null
```

Watch a session as it happens:

```
tail -n +1 -F a.well
```

Give sessions under ~/buddy the date and an index of their notes:

```
#!/bin/sh
case $PWD in ~/buddy | ~/buddy/*) ;; *) exit 0 ;; esac
date
cat memory/index.md
```

Load every AGENTS.md from / down to the session's directory:

```
#!/bin/sh
d=$PWD
while :; do
  set -- "$d/AGENTS.md" "$@"
  [ / = "$d" ] && break
  d=$(dirname "$d")
done
cat "$@" 2>/dev/null
```

Follow up on a session in two hours:

```
systemd-run --user --on-active=2h well "$WELL_SESSION" 'check whether CI passed'
```

# CAVEATS

Renaming a session leaves its inbox behind, along with anything queued in it,
and its link dangling; the renamed session is listed once it next runs. Rename
one that is neither running nor waiting for a message, and move its children
along.

If a write stops after one or more items but before their well.step, the
next runner keeps the complete lines and ends the step with a well.step of
its own. A reply can therefore end a turn even if only its reasoning made
it to disk.

Delivery is at least once: a runner killed between appending a message and
deleting it from cur/ appends it again next time.

A mentioned file is read when the runner takes the message, not when it was
sent, so a message that waits sees the file as it is by then.

The inbox is only drained between model replies, after every call of one
has been answered, so a long reply or command delays a steering message. Stopping does not wait: what is queued runs next.

A runner acts with your full authority, and anything it reads can steer it: a
web page, a cloned repository's AGENTS.md, whatever a timer feeds it. Confining
a runner is the job of whoever starts it, for instance with systemd-run -p or
a separate user.

# SEE ALSO

well(1), well-tui(1), well-serve(8), flock(2), maildir(5), environment.d(5), systemd-run(1), systemd-inhibit(1)
