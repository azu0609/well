well(1)

# NAME

well - talk to an agent whose session is a file

# SYNOPSIS

*well* [_session_ [_message_...]]

*well* --help

# DESCRIPTION

well delivers messages to sessions and runs them, following the rules of
well(5). Without _session_, it creates a new one named after the message's
first words, in .well/ under the current directory or, inside another
session, among that session's children, and gives its path on standard
error. A _session_ not ending in .well gets it appended. To open a
session on the terminal, see well-tui(1).

The message is what standard input carries, when it is not a terminal, then
the _message_ words joined by spaces, a blank line between the two.

With WELL_SESSION set, as it is inside another session, well sends the
message from that session: it delivers it, wakes _session_, says so on
standard error and exits, waiting for nothing. The runner it starts belongs to nobody and runs until the inbox
is empty. Nothing comes back by itself; a session that wants to answer sends
a message of its own, the same way.

Otherwise, well delivers it, then waits until a runner has taken it and the turn has
ended. Whenever nobody is running the session meanwhile, well starts *well*
_session_ as its own child to run it, and waits for that child to finish
before exiting. Then well prints the last assistant message that came after
its own; if the turn failed, well prints the error on standard error.

With nothing to deliver, well is the runner: it runs the session if nobody
else is, and otherwise exits at once. If it ran the session, it prints the
last assistant message of its run. This is how timers, well-serve(8),
well-tui(1) and well itself start runners.

A runner stops its run on SIGINT, SIGTERM or SIGHUP, and, when a well waiting
on it started it, when that well dies. A well that waits on a session stops the runner it
started, if any, on the same signals, and leaves anyone else's alone.

*well --help* explains well to whoever runs it: with WELL_SESSION set, to the
model of that session, as how to talk to other sessions.

# SESSION UTILITIES

These programs are also available to shell scripts and commands; see well(5).

*well-send* [_session_]
	Reads inbox entries from standard input, one JSON object per line,
	delivers them to _session_ and wakes it without waiting. Without an
	argument it uses WELL_SESSION, except inside a command, where it appends
	them to $WELL_CLIENT/inbox for the client to deliver on success.

*well-sessions*
	Lists other sessions in this directory, newest first, or all other
	sessions if none are here. Each line is the path and a preview of the
	last message, separated by a tab. WELL_SESSION is left out.

*well-models*
	Lists the endpoint's models, one per line, each name followed by a tab
	and the context window, or 0 if unknown.

*well-tree* [*--tsv*] _session_
	Prints the session's tree as */tree* in well-tui(1) does. With *--tsv*,
	a tab separates each _name_:_step_ from its description.

*well-tree* _session_ _name_:_step_
	Prints that step as JSON, with its text, whether it is a user message,
	its end byte offset, the files that contain it, the tips that end there,
	and its parent step, if any.

*well-fork* _session_ _end_
	Copies the session through the step ending at byte offset _end_ to a
	new session beside it and prints its path.

# EXIT STATUS

*0*
	The turn ended, the message was sent from a session, or someone else is
	running the session.

*1*
	The turn failed, or well could not run.

*130*
	The session was stopped.

# EXAMPLES

Review a diff in a session of its own:

```
git diff | well review.well 'anything wrong here?'
```

Use the answer in a script:

```
summary=$(well ~/notes/today.well 'summarise what we did')
```

Ask about a picture:

```
well a.well 'describe @~/Pictures/whiteboard.jpg'
```

From inside a session, start one of its own on a task; it answers, if it
does, with a message back:

```
echo 'look for races in src/sync' | well
```

Start every morning with a fresh session:

```
systemd-run --user --on-calendar=07:00 \\
  sh -c 'well ~/buddy/$(date +%F).well "morning brief"'
```

# CAVEATS

A relative mention is relative to the session's directory, not the current
one: "well ~/notes/a.well @src/main.rs" mentions ~/notes/src/main.rs.

# SEE ALSO

well(5), well-tui(1), well-serve(8)
