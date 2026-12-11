well(1)

# NAME

well - talk to an agent whose session is a file

# SYNOPSIS

*well* [_session_ [_message_...]]

# DESCRIPTION

well delivers messages to sessions and runs them, following the rules of
well(5). Without _session_, it creates a new one in .well/ under the current
directory, named after the message's first words, and prints its path on
standard error. A _session_ not ending in .well gets it appended. To open a
session on the terminal, see well-tui(1).

The message is what standard input carries, when it is not a terminal, then
the _message_ words joined by spaces, a blank line between the two. With
WELL_SESSION set, as it is inside another session, the message begins with
"[from _path_]".

well delivers it, then waits until a runner has taken it and the turn has
ended. Whenever nobody is running the session meanwhile, well starts *well*
_session_ as its own child to run it, and waits for that child to finish
before exiting. Then well prints the last assistant message that came after
its own; if the turn failed, well prints the error on standard error.

With nothing to deliver, well is the runner: it runs the session if nobody
else is, and otherwise exits at once. If it ran the session, it prints the
last assistant message of its run. This is how timers, well-serve(8),
well-tui(1) and well itself start runners.

A runner stops its run on SIGINT, SIGTERM or SIGHUP, and when the process
that started it dies. A well that waits on a session stops the runner it
started, if any, on the same signals, and leaves anyone else's alone.

Waiting on a session that is itself waiting, through bash, on yours, as when
a session sends to itself, lasts until that bash command times out.

# EXIT STATUS

*0*
	The turn ended, or someone else is running the session.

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
