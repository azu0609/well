# well, well, well.

`well` is an agent that:
- Works well
- Caches well
- Unixes well

A session is a file. An agent is a process. There is no daemon.

## Install

```
nix build
```

This builds `well`, `well-tui` and `well-serve`, plus their man pages, into `./result`.
To hack on it, `nix develop` gives you a Rust toolchain.

## Use

```
export WELL_BASE_URL=https://api.openai.com/v1   # any Responses API endpoint
export WELL_API_KEY=...
export WELL_MODEL=...

well notes.well 'what is in this directory?'     # the reply goes to stdout
git diff | well review.well 'anything wrong here?'
well a.well 'describe @~/Pictures/whiteboard.jpg'

well-tui notes.well                              # the same session, on the terminal
```

## Tools are executables

A tool is any executable in `~/.config/well/tools.d/`. There is no plugin API, SDK or manifest. `well` ships exactly one tool, `bash`, and it is a bash script.

```sh
#!/bin/sh
# ~/.config/well/tools.d/fetch
if [ "$1" = describe ]; then
  echo '{"description":"Fetch a URL and print the body","strict":false,"parameters":{"type":"object","properties":{"url":{"type":"string"}},"required":["url"],"additionalProperties":false}}'
  exit
fi
curl -fsSL "$(jq -er .url)"
```

The contract:
- `tool describe` prints the description and JSON schema. Printing nothing means the tool isn't offered. `well` adds the name and type.
- A call runs the tool in the session's directory, with the arguments as JSON on stdin and `WELL_SESSION` set.
- stdout and stderr are the answer. Past 64 KiB it keeps the head and tail, and the whole output goes to a file in `~/.cache/well/output/`. The tool and everything it left running are killed when it exits or is stopped.
- To show the model a file, write its path to the file `$WELL_VIEW` names; the session's `exts` setting (or `WELL_EXTS`) lists the extensions it can view. The bundled `bash` tool turns that into a `view` function.
- Tools are found in `tools.d/` under `$XDG_CONFIG_HOME` first, then under each of `$XDG_DATA_DIRS`. Link a name to `/dev/null` to hide the tool behind it.

## Instructions are files and programs

There is no built-in prompt. Before its first reply, a runner builds instructions from:
1. every file in `~/.config/well/agents.d/`, in name order. An executable file is run in the session's directory and its output is used instead.
2. every `AGENTS.md` from `/` down to the session's directory.

That executable is how a directory gets its own context. This one gives sessions under `~/buddy` the date and an index of their notes:

```sh
#!/bin/sh
# ~/.config/well/agents.d/50-buddy
case $PWD in ~/buddy | ~/buddy/*) ;; *) exit 0 ;; esac
date
cat memory/index.md
```

A cloned repository can say things to the model through its `AGENTS.md`, but it can't run code just by being there.

## Aliases and completions are two files

In `well-tui`, `/name args` runs `name`'s command with bash, in the session's directory, with the terminal handed over and `WELL_SESSION` set. These are the built-ins, and `~/.config/well/aliases` can replace any of them:

```
new      well-open
resume   well-resume
tree     well-tree
model    well-model
copy     well-copy
quit     kill -TERM $PPID
```

`~/.config/well/completions` says where Tab gets its offers for the words after an alias. The command runs with the words before the cursor as its arguments, and prints one offer per line, optionally followed by a tab and a description:

```
resume   well-sessions
model    well-model --complete
```

`/resume<Tab>` lists sessions, newest first, each with its last message. `/model<Tab>` asks your endpoint for its models, then offers efforts, then context windows. Completion scripts are plain `sh`, `curl` and `jq`, and nothing typed is ever run as shell. `@` completes file mentions from `rg --files`.

All the helpers are in `libexec/`, they are short, and you can read them in one sitting: `well-set` switches the model, `well-copy` copies the last answer, `well-open` swaps the interface to another session.

## The session file is the API

It is append-only JSON Lines, so `jq` is the SDK:

```sh
jq -Rrn '[inputs | fromjson? | select(.role == "assistant")] | last | .content[].text' a.well
```

- Fork a session by copying a prefix of it.
- Watch one with `tail -F`.
- Send a message with `mv`: write it into the maildir inbox's `tmp/`, then rename it into `new/`.
- Stop a session by signalling the runner, which is whoever holds the `flock`. To find it, connect to the session's socket and read `SO_PEERCRED`.
- Run timers with `systemd-run --user --on-calendar=07:00 well ~/buddy/morning.well 'morning brief'`.
- Open `*.well` files from your file manager, because they have a MIME type and a `.desktop` entry.

## Works well, caches well

The session file is append-only and goes to the model verbatim, so each request starts with the previous one. Every reply records its token usage, cached tokens included, and `well-tui` shows how much came from cache and how full the context is. Messages sent mid-turn steer it, `Esc` stops it, and a turn a crashed runner left owed picks up on the next wake. `well-serve` exposes all of this over HTTP, including server-sent events, so a phone can be a client too. It doesn't authenticate, so bind it to an address only you can reach.

## Docs

| Page | What |
|---|---|
| `well(1)` | send messages, run sessions |
| `well-tui(1)` | the terminal interface, aliases and completion |
| `well-serve(8)` | the HTTP gateway |
| `well(5)` | session files, inbox, lock, socket, tools: the whole design |

## Safety

A runner acts with your full authority, and anything it reads can steer it. Confine it with `systemd-run -p` or a separate user. See *CAVEATS* in `well(5)`.

## License

MIT
