well-tui(1)

# NAME

well-tui - open a well session on the terminal

# SYNOPSIS

*well-tui* [_session_]

# DESCRIPTION

well-tui shows _session_ and lets you talk in it, following the rules of
well(5). Without _session_, it creates a new one in .well/ under the current
directory once there is a message for it, named after the message's first
words. A _session_ not ending in .well gets it appended.

# INTERFACE

The interface draws the session file as it grows and what its runner is
streaming below it,
then a prompt and a status line. The status line shows the session's name, its
model and effort, the tokens it has used and how many came from cache, how
full its context is when the session knows its context window, and whether it
is running, here or elsewhere, or is owed with nobody running it, as after a
crash, until the next wake. Below each turn, the transcript shows when it ended.
A message from another session shows that session's path above it, both
marked in its color; see well(5). Whenever the session is unread and nobody is
running it, the interface marks it read with a well.seen line.

The transcript goes into the terminal's own scrollback. Replies and thoughts
are markdown, highlighted as written. A call shows with its tool's name and
arguments, with a spinner while it runs, then ✓ if its step says it exited
with 0, or ✗ if not, with the last lines of its output; until it runs, it
shows with $. A step shows once it is whole. When
the terminal's width changes, the transcript is drawn again from the start, at
the new width.

*Enter*
	Delivers what is typed and wakes the session.

*Esc*
	Stops the running command, if there is one; see *COMMANDS*. Otherwise
	stops the session's runner, whoever started it, and waits until it is
	gone. Queued messages then run.

*Ctrl-C*
	Clears what is typed; with nothing typed, stops what *Esc* would, and
	with nothing running, quits.

*Ctrl-D*
	With nothing typed, quits.

*Alt-Enter*, *Shift-Enter*, *Ctrl-J*
	Starts a new line.

*Ctrl-V*
	Pastes the image on the clipboard: saves it and mentions the file. This
	takes wl-paste or xclip, and a display for them. Text is pasted with
	the terminal's own key.

*Up*, *Down*
	Choose among the offers, if there are any; see *COMPLETION*. Otherwise
	move between the lines of what is typed, and past the first or last
	line, recall the messages of the session.

*Ctrl-Up*
	With nothing typed, takes the newest queued message back out of the inbox
	and into the prompt, unless a runner took it first.

*Tab*
	Takes the chosen offer; see *COMPLETION*.

*Ctrl-O*
	Shows commands' output in full, or again only its last lines.

*Ctrl-Z*, *Ctrl-L*
	Suspend well, and draw the screen again.

The interface is a client like any other. To wake a session, it starts *well*
_session_ as its own child, so quitting stops the runs it started and no
other. Messages typed while the session runs steer it: they wait in the inbox
until the runner takes them, between steps. Queued messages, whoever sent
them, are shown below the session until then; queued settings and context
resets show on the status line instead.

Messages show as typed. What they brought along shows after them, briefly:
a viewable file by its path, a text file by its path and length. On terminals
that support the kitty graphics protocol, images brought by messages or shown
by tools also appear inline, using the copies in the session file.

Markdown images in replies and thoughts, such as ![plot](plots/result.png),
show the file as it is when drawn. Paths are relative to the session's
directory. Absolute paths and file URLs work too, but the file must be
within that directory and at most 20 MiB. No network images are fetched.

# COMPLETION

While a word being typed starts with @, the interface offers what it could
mention. A path starting with /, ~/, ./ or ../ is completed from its
directory; anything else is matched loosely against the files under the
session's directory, as rg --files lists them, up to the first 8 MiB of
their list. Taking a file ends the mention
with a space; taking a directory leaves it open. A path with whitespace, " or
\\ in it is offered in quotes. While the message starts with / and the command
name is unfinished, it offers the commands.

The arrow starts on the first offer and stays first as offers change, unless
Up and Down move it, in which case it follows its offer. Tab takes the chosen
offer, and so does Enter, which then, in a message starting with /, runs the
command, so offers work as a menu. Esc hides the offers until what is typed, or
where, changes.

Past a command's name, the offers come from its namesake in completions.d/,
if any, run once each time a new word starts, with the words before it; see
*COMMANDS* in well(5). Esc gives up on it, and so does leaving the word.

# COMMANDS

A message starting with /_name_ runs a command, one at a time; see well(5). It
shows as typed, followed by the last lines of its output while it runs, then
by all of it, beside a bar that is green if it succeeded and red if it failed.
One that failed goes back in the prompt, if that is empty. Messages can be
typed and sent meanwhile; quitting stops it. The interface then does what the
command asked: it switches to another session in place, keeping the runs it
started, delivers inbox entries, fills the prompt, copies with
wl-copy or xclip if there is a display for them, and otherwise asks the
terminal to, or quits.

These ship with well:

*/new* [_session_]
	Switches to a new session, or to _session_.

*/resume* [_session_]
	Switches to _session_, or to the most recent other session. Tab offers
	sessions, newest first. Both keep to the sessions of the session's
	directory, the \*.well files in it and in its .well/, if it has any.

*/tree* [_name_:_step_]
	Shows the session's steps as a tree, along with those of every session
	beside it that shares its first message, as a fork does: messages,
	replies, and the calls they make, marked $, and answer, marked ✓ or ✗; ●
	marks where this session is. With a message's _name_:_step_, switches to
	the session as it was just before that message, with the message typed,
	to send again or rewrite. With any other step's, switches to the session
	as it was right after it. Either is the session that ends there, or else
	a fork of _name_ up to there: a copy of it in a new file beside it. Tab
	offers the steps, as a tree.

*/model* _model_ [_effort_|-] [_context_] [_exts_]
	Queues the settings at once. Without _effort_, or with -, the endpoint
	picks it. _context_ is a token count such as 200000, 128k or 1.5m;
	without it, the model's full context, if the endpoint lists it. _exts_ is
	a comma-separated list of the extensions the model can view, such as
	png,jpeg,wav; - clears it, and without it it stays. Tab offers the
	endpoint's models, then efforts, then context windows.

*/compact*
	Starts a fresh context without leaving the session. The transcript stays
	put. From its next reply on, the model sees only what follows the mark
	and a note to look back in its own session file. This does not ask for
	a reply by itself. The runner does the same automatically at 95% of the
	context window, if known.

*/sh* _command_
	Runs _command_ with bash in the session's directory, after loading
	whatever direnv(1) has for it. If it prints anything, the command and
	its output are saved in $XDG_CACHE_HOME/well/output/ and a mention of
	the file is left in the prompt. The session sees it only if you send it.

*/home* [demo|off|on|_request_]
	Without an argument or with a request, prepares a message to edit this
	host's Android home, with the authoring guide attached. Edit and send it
	as usual. *demo* installs an example, never replacing an existing home.
	*off* renames index.html to index.html.off to restore the greeting;
	*on* reverses it. See well-serve(8).

*/copy* [agent|user]
	Copies the last agent message, or with *user*, the last message you sent.
	Tab offers both.

*/quit*
	Quits the interface.

# SEE ALSO

well(1), well(5), well-serve(8)
