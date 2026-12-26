# The spikes

Run on a phone to prove the approach before the app was written; kept as diagnostics.

| Spike | Question | Result |
|---|---|---|
| 1 | Do downloaded Linux binaries run under proot? | PASS on a Galaxy S23, Android 17 (`spike-1-result.md`) |
| 2 | Does the official Claude Code binary start there, unmodified? | PASS, including sign-in and a real turn with a shell tool and a search (`spike-2-result.md`) |
| 5 | Is the CLI's own screen usable in a real terminal on the phone? | Draws and takes input on the same phone; not yet tested in full |

## Spike 1: do downloaded Linux binaries run under proot?

The whole port rests on one assumption: an app that targets the current Android SDK
can run Linux binaries it downloaded, through proot, with no root and no developer
options. This app tests that on a real phone and prints PASS or FAIL per step.

| Step | What it shows |
|---|---|
| 1 | proot starts from the app's native library folder |
| 2, 3 | The Alpine 3.24.4 minirootfs downloads, matches its pinned SHA-256 and unpacks |
| 4 | A downloaded binary (`busybox`) runs inside proot. Retries once without seccomp |
| 5 | The guest looks like Alpine (`/bin/sh`, `/etc/alpine-release`, uid 0) |
| 6 | `apk add nodejs git` works: network, DNS, package signatures, file writes |
| 7, 8 | Node reports `linux arm64`; git runs |
| 9 | Node reaches the npm registry over HTTPS |
| 10 | Node starts child processes |

Between 5 and 6 it also tries to run the same binary directly, without proot. That is
a control, expected to fail, and is not counted.

## Spike 2: does the official Claude Code binary start?

Needs spike 1 to have run. It downloads the official
`@anthropic-ai/claude-code-linux-arm64-musl` package from the npm registry (about
160 MB, about 330 MB unpacked), checks it against the registry's integrity hash and
unpacks it without changing it. Then:

| Step | What it shows |
|---|---|
| 1 | The rootfs and Node from spike 1 are there |
| 2 | The package downloads, verifies and unpacks |
| 3, 4 | `claude --version` runs, first and second start, timed |
| 5 | `claude --help` runs |
| 6 | A full start (`claude -p`) with no login comes up and exits by itself. An error message about not being signed in is the expected output; the step fails only if the process is killed by a signal or hangs. Reports peak memory |

The second half needs your Claude account:

1. **Sign in** opens a crude terminal and runs `claude auth login`, the CLI's own
   sign-in. Tap the link it prints, finish in the browser and come back. If it asks for
   a code, paste it in the text field and tap **Send**. The app does not read or keep
   the credentials; the CLI stores them in its own folder inside the guest.
2. **Real turn** sends one small prompt on your plan and passes when the CLI runs a
   shell command and a search and answers.

## Run them

For the spikes, open **System**, then **Diagnostics**; **Share** or **Copy log** gives
the whole log, including the device lines at the top.

**Reset + spike 1** deletes the rootfs first. Builds are signed with the debug key in
the repository (`spike-debug.keystore`), so a newer build installs over an older one
and keeps the rootfs and the sign-in.
