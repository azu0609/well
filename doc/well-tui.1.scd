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
	Stops the session's runner, whoever started it. Until the runner is gone,
	the status line says so, and what you deliver waits for it.

*Ctrl-C*
	Clears what is typed; with nothing typed, stops the runner, and with no
	runner, quits.

*Ctrl-D*
	With nothing typed, quits.

*Alt-Enter*, *Shift-Enter*, *Ctrl-J*
	Starts a new line.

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
_session_ as its own child, so quitting stops the run it started and no
other. Messages typed while the session runs steer it: they wait in the inbox
until the runner takes them, between steps. Queued messages, whoever sent
them, are shown below the session until then; queued settings are not
messages, and show on the status line instead.

Messages show as typed. What they brought along shows after them, briefly:
a viewable file by its path, a text file by its path and length.

# COMPLETION

While a word being typed starts with @, the interface offers what it could
mention. A path starting with /, ~/, ./ or ../ is completed from its
directory; anything else is matched loosely against the files under the
session's directory, as rg --files lists them, up to the first 8 MiB of
their list. Taking a file ends the mention
with a space; taking a directory leaves it open. A path with whitespace, " or
\\ in it is offered in quotes. While the message starts with / and the alias
name is unfinished, it offers the aliases.

The arrow starts on the first offer and stays first as offers change, unless
Up and Down move it, in which case it follows its offer. Tab takes the chosen
offer, and so does Enter, which then, in a message starting with /, runs the
alias, so offers work as a menu. Esc hides the offers until what is typed, or
where, changes.

Past an alias's name, the offers come from the command
$XDG_CONFIG_HOME/well/completions gives for it. That file is like the aliases
file. Its command runs with bash once each time a new word starts, with the
words before it as its arguments, never as part of the command line, so
nothing typed is run as shell. It runs in the session's directory, with
WELL_SESSION set, for at most 10 seconds; Esc gives up on it, and so does
leaving the word. Each line it prints
is an offer, optionally followed by a tab and a description, and the offers
are narrowed down to the word as it is typed, matched against the offer, or else
its description, and otherwise kept in the order printed.

# ALIASES

Each line of $XDG_CONFIG_HOME/well/aliases holds a name and a command; lines
starting with # are ignored. Typing /_name_ followed by anything runs the
command with that appended, with bash, in the session's directory, with
WELL_SESSION set, well's own helpers, such as well-set, first on PATH, and the
terminal handed over but for its stderr. Once it is done, it shows as typed,
followed by its stderr, beside a bar that is green if it succeeded and red if it
failed. The file is read again after each alias runs. A _name_ may be cut short to what only one alias starts
with. A message starting with a /_name_ that is no alias is
not sent, and stays in the prompt; one starting with a path such as /etc/hosts
is.

An alias switches the interface to another session by writing its path, or
nothing for a new one, to the file WELL_OPEN names. The interface then becomes
*well-tui* run with it in the session's directory, keeping the runs it
started. What an alias writes to the file WELL_INPUT names replaces what is
typed, in that session or this one.

Before the interface has a session, an alias has no WELL_SESSION, and queues
settings for the session the first message will create by appending well.set
lines to the file WELL_DRAFT names instead, as well-set does. The status line
shows them, and they are delivered before that message.

Lines also come from well/aliases under each of $XDG_DATA_DIRS,
/usr/local/share:/usr/share unless set, and the first line naming an alias, in
that order, is the one. These ship with well:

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

*/copy* [agent|user]
	Copies the last agent message, or with *user*, the last message you sent.
	Tab offers both.

*/quit*
	Quits.

# SEE ALSO

well(1), well(5), well-serve(8)
