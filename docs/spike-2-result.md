# Spike 2 result, first half: PASS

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

## Still open: sign-in and a real turn

The plan's pass mark for spike 2 is a completed turn that uses a shell tool and a
search. The second build adds what that needs:

- **Sign in** opens a crude terminal on a real pty and runs `claude auth login`, the
  CLI's own flow. The app never sees or stores the credentials.
- **Real turn** then checks `claude auth status` and sends one small prompt that must
  run `uname -a` through the Bash tool and search `/etc/os-release` with Grep.

Not covered by either half: the interactive screen of the CLI in a proper terminal
emulator (spike 5), long sessions and background limits (spike 4).
