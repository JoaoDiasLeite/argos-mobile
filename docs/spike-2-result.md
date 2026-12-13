# Spike 2 result: PASS

## First half: the binary starts

Run on 2026-12-13 on the same Galaxy S23 (SM-S911B, Android 17, API 37), with the
build of the first `feat/spike-2` commit. That build targets API 37, and its step 1
needed the rootfs and Node again, so spike 1 also holds at the phone's own API level.

All six steps passed:

- **The official package installs unmodified.** `@anthropic-ai/claude-code-linux-arm64-musl`
  2.1.346: 156 MB downloaded, integrity equal to the registry's, 323 MB binary
  unpacked, 12.4 s in total.
- **The binary starts.** `claude --version` and `claude --help` each return in 0.1 s.
- **A full start works.** `claude -p` with no login brings the CLI all the way up and
  exits by itself with `Not logged in · Please run /login` in 0.7 s, peak memory
  about 130 MB, no signal.
- `claude auth status` answers with JSON (`"loggedIn": false`).

So the musl loader, the single-file runtime and its use of the kernel all work under
proot on this phone, with seccomp acceleration on.

## Second half: sign-in and a real turn, PASS

Run the same day with the build of commit `25d798d`.

- **Sign-in works on a pty.** `claude auth login` ran in the crude terminal, printed its
  link, took the pasted code and ended with `Login successful`, exit 0. The CLI then
  reports `"loggedIn": true`, `"authMethod": "claude.ai"`. The return from the browser
  was by pasted code; the automatic localhost return was not exercised.
- **A real turn completes with both tools.** The prompt asked for the SHA-256 of a
  random token through the Bash tool and a Grep of `/etc/os-release`. The answer held
  the right hash (checked independently) and `PRETTY_NAME="Alpine Linux v3.24"`.
  8.6 s wall clock, peak memory about 181 MB, exit 0.

Two things found on the way:

- **The CLI needs bash or zsh.** With only busybox `ash` the Bash tool fails with
  `No suitable shell found`. The rootfs must carry `bash`, and sessions must set
  `SHELL=/bin/bash`.
- **The first version of the check passed wrongly.** It looked for the words "Linux"
  and "Alpine", which the model's explanation of the failure also contained. The check
  now needs output the model cannot produce without running the command.

One line to watch: an earlier run printed
`[mcp-sdk] SEP-2352: stored OAuth credential has no 'issuer' stamp`. The turn went on
normally and the line did not appear in the passing run.

## Not covered

The interactive screen of the CLI in a proper terminal emulator (spike 5), long
sessions and background limits (spike 4), and the automatic return from the browser
at sign-in (spike 7).
