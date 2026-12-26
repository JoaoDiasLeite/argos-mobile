# Argos for Android

The Android port of [Argos](https://github.com/JoaoDiasLeite/argos). The plan is in
the Argos repository, `docs/ANDROID_PORT_PLAN.md`.

Argos runs the official Claude Code, Codex and Antigravity on the phone itself, in a small Linux
environment (Alpine under proot): no Termux, no computer left on somewhere else.
It is an early development build.

## The app

A phone port of the desktop [Argos](https://github.com/JoaoDiasLeite/argos): the same
colours and palettes, type scale and components, with the rail along the bottom edge.

- **First use**: the welcome says what the app needs before anything is downloaded, warns when the
  phone is short of room and asks first on a network paid by the megabyte. An installation that
  stops for want of network or room says so in plain words. Then Home has the first steps on top:
  sign in with one of the accounts (Codex and Antigravity can be installed from there), and three
  examples to start with. They go away with the first chat, or with Skip.
- **Home**: write what to do, pick the project, the CLI and the account, and start.
  Files of the phone go along with the clip, and what another app shares with Argos (text,
  links, images, files) waits there for you to pick where it goes.
  Below it: what needs you, what is running, where you left off. A chat that ends its turn
  while you are elsewhere is there, and in a notification with its name and why, until
  you open it. In a terminal this is read off the title the CLI gives it, which Claude Code
  and Codex change when they stop, to ask something or because they are done.
  A conversation can be answered from its notification, and a command it asks to run allowed
  or refused there when it is short enough to be read whole; a locked phone asks for its lock
  first, and with the app's own lock on none of this is offered.
  A long press on the app's icon offers a new chat, the last projects and a favourite server.
- **Chat**: the open chats and the earlier ones, in one of two forms. With Claude Code
  a chat is by default a **conversation**: messages and answers as in a chat app, with
  Claude Code run behind it once per message (`claude -p`, resumed by session id), on
  the account's own sign-in. Its Markdown is drawn, with code to copy and links to open
  and the pictures of the project it points at (one of the web stays a link, never fetched by
  itself), and files of the phone go along with a message, copied into the project.
  It reads and answers, and asks in the conversation before anything else: the command or
  the change is shown whole, to allow, to refuse, or to allow for as long as the conversation
  is open. Its questions are answered there too. Over the message box sit what it may do
  (ask first, change files, only plan), the model and the effort. A message written while an
  answer arrives waits its turn, and one that failed can be sent again or put right.
  The other form, and the only
  one for the other CLIs, is the CLI's own screen in a real terminal
  ([termlib](https://github.com/connectbot/termlib)) with the phone keyboard typing
  straight into it. The terminal takes the whole screen; under it sit a bar with the
  open terminals and one row of the keys a phone keyboard lacks (the saved commands,
  paste, Ctrl, Esc, the arrows, the window keys of tmux). The last button of the bar
  trades the keyboard for a panel with the rest of the keys, the commands you saved and
  the terminal's text size and colours; with the keyboard put away, from the panel or
  with Back, the bars rest on the bottom edge and the same button brings it back. The terminal
  keeps one size between the keyboard, its layouts and the panel, so the program in it does not
  draw its screen again; with the keyboard put away it takes the whole room. A long
  press on text selects the word under the finger, with copy, paste and select all under
  the selection; on an empty place it offers paste and select all; held and dragged, it
  moves the cursor with the arrow keys. The keyboard is asked for its visible-password
  layout, which most keyboards draw with a row of numbers. The panel's appearance tab trades that
  for the keyboard's suggestions. The + of the bar opens a small
  menu that follows the terminal it is on: the accounts to start a new chat with, or, on a
  server, the way to the list of servers. A tap on the terminal is a click of the mouse
  for a program that asked for one, which is how the options of a CLI's question are
  picked, and a drag scrolls a program that draws its own screen, as Claude Code does.
  Tapping
  the terminal's name brings its options, a message box for a long text among them. Chats keep running in the background, with a
  notification and the processor kept awake while any session is open, screen off included (Settings can let
  the phone sleep once they have been quiet for 5, 15 or 30 minutes), and an earlier chat is resumed by its CLI. In the lists, a chat slid to the right is
  archived (closed, and kept among the earlier ones) and a row slid to the left is deleted.
  A search over the lists looks at the chats' names, at their tags and at what was said in
  conversations. Holding a chat down shows where it was left without opening it, and gives it
  tags, which then stand over the lists to pick by.
- **Projects**: one folder per project in the Linux environment, optionally cloned from
  a Git repository. A chat starts in its project's folder. A project's files are listed
  on a page of their own, reached from the project and from a chat's options; a text is read
  there, and any other file opens in the phone's own apps or is shared. Next to it, the
  changes since the last commit, by file and line, to look at: a commit is made by asking for
  it in a chat. A project's menu also lists the MCP servers Claude Code has there, adds and removes
  them by its own commands, and edits what it may do in that project without asking, or not at
  all (the rules in the project's `.claude` folder). In a terminal, the clip of the key row brings a
  file of the phone in, an image above all, and writes its path for the CLI to read.
- **Servers**: SSH servers, opened in a terminal, with or without a CLI on the far
  side. The terminals open on servers are listed here and have a bar of their own,
  apart from the chats. The phone has one ed25519 key. For a server that takes a password,
  SSH asks for it, or it signs in with the one you chose to save: encrypted with a key of
  the phone's Keystore, and typed only at that server's own prompt. On the first connection
  to a server you send it yourself. That first time the server's key is shown, to compare and
  accept; a server whose key changes is refused, with the old and the new side by side. Servers
  can be in groups, share a login kept once, be reached through another of them (a gateway),
  and start in a folder of their own. One marked as production asks before it is opened, and
  again before root. When a connection fails, what ssh said is explained under the terminal.
  A server's page reads its status (load, memory, disks, services) and its containers over SSH,
  with a terminal or the log of each container, and holds tunnels that bring a port of the
  server to the phone alone. Kept with tmux, a server's terminal is connected to again by
  itself when the network drops, with what ran in it.
  A server on the local network needs a permission from Android 17 on, asked for when connecting.
  While a server asks for a password, a bar over the open terminals sends it;
  for a prompt the app does not recognise, the menu on the tab's name sends it too. The
  shield in the bar above types the server's `sudo -i` (or `sudo su -`, `su -`) and
  answers it.
- **Import from the desktop**: Settings reads a `.argos` file exported by the desktop
  Argos and brings its servers, with their groups and shared logins, and, on request, the
  appearance. The servers' passwords come too if you give the file's passphrase; no key and
  no account does.
  It can also bring the Claude Code conversations of the projects you pick, to go on with here:
  each is written where Claude Code keeps its own, in the folder of the account you choose, and
  never over one that is there. The projects' files do not come along, and one conversation
  over 24 MB stays behind.
- **Backup**: Settings writes the projects, the conversations and the servers to one
  `.tar.gz`, with the projects' files if you want them (all but `node_modules`), and puts
  one back: it adds what the phone does not have and replaces nothing. Accounts, passwords,
  the SSH key, terminal chats and the CLIs' own memory of a conversation are not in it. It can be
  closed with a passphrase (AES-256-GCM, the key by scrypt), without which nothing opens it.
  It can also make itself every day or every week, into a folder you choose once (one that a
  cloud app keeps in step will do); the last five are kept, and when one fails a notification
  says so. Android picks the hour. Its passphrase stays on the phone, encrypted by the Keystore.
- **Settings**: appearance (mode, density, the desktop app's thirty palettes), language,
  accounts, which CLIs are on, installation and updates. Several accounts per CLI live
  side by side, each in its own folder; sign-in is the CLI's own flow, and Argos never
  opens the files in an account's folder. The one thing it writes there are the conversations
  you import from the desktop.
- **Codex in a conversation**: off until Settings turns it on. Unlike Claude Code it cannot ask
  there before it acts, so it only reads unless the conversation is set to let it do anything.
- **Around the phone**: the projects are a place in the phone's own file picker (not while the
  lock is on), "New chat" can go among the quick settings, a widget on the home screen shows the
  chats that wait, run or were left last and the next task (with the lock on, only how many), and a page served inside the phone
  opens from its project. When Android ends the app with chats running, Home says which.
- **Tasks**: what to do, with a reminder when the day or the hour is written with it, in
  Portuguese or English ("call Ana tomorrow at 9:30", "todos os dias às 9h"). A task can repeat, and
  be taken to a new chat. A reminder may come a few minutes late: Android decides, when the
  phone sleeps.
- **Limits, storage and updates**: how much of each account's plan is used, as its CLI says it
  (Claude Code says it along with an answer, so its number is from the last conversation), with
  a warning from 85%. A page tells what Argos takes of the phone and clears what can go. The
  CLIs' updates wait for the chats to end; one that does not run is undone, and Claude Code can
  go back a version. Large downloads wait for Wi-Fi unless Settings says otherwise.
- **For who does not see the screen well**: switches, tabs and choices say their state to a
  screen reader, coloured dots say what the colour means, headings can be jumped between, and
  what sliding a row does is also in the row's actions. The text of every palette is checked
  for contrast (WCAG AA) by a test. The terminal's own screen is not covered by this.
- **Tablet**: from 720 dp of width on, the tabs stay at the left and what is opened from them
  stands at the right. A terminal still takes the whole screen.
- **Lock**: Settings can put the app behind the phone's own lock (finger, face or code), asked
  for after a minute away. What runs goes on running. The forms with passwords are never in a
  screenshot or among the recent apps.
- **Report a problem** (Settings, or Home after the app closed by an error): the version, the phone
  and the last error, shown whole to be read and changed, then opened as an issue on GitHub,
  shared or copied. What looks like a key, an address or a project's name is taken out. Nothing is
  sent by itself.
- **Antigravity** needs glibc, which Alpine does not have, and Google's installer refuses Alpine.
  Argos downloads the same program from Google, checks its SHA-512, and puts glibc from Ubuntu's
  package beside Alpine's own library. Google does not support this arrangement.
- **Developer mode** (seven taps on the version in Settings): the full key row, and the
  **Alpha** menu with a plain system console and the diagnostics (the spikes below).

## The spikes

Run on a phone to prove the approach before the app was written; kept as diagnostics.

| Spike | Question | Result |
|---|---|---|
| 1 | Do downloaded Linux binaries run under proot? | PASS on a Galaxy S23, Android 17 (`docs/spike-1-result.md`) |
| 2 | Does the official Claude Code binary start there, unmodified? | PASS, including sign-in and a real turn with a shell tool and a search (`docs/spike-2-result.md`) |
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

## Run it

1. Open the latest run of the **build** workflow under Actions and download the
   `argos-dev-apk` artifact. It is a test build: it installs next to the released app,
   as a separate app with its own data, and does not update itself.
2. Unzip it and install `app-debug.apk` on the phone (allow installs from the app you
   open it with).
3. On Wi-Fi, open **Argos**, go to **System** and tap **Install**.
4. In **Accounts**, sign in. Then start a conversation.

For the spikes, open **System**, then **Diagnostics**; **Share** or **Copy log** gives
the whole log, including the device lines at the top.

**Reset + spike 1** deletes the rootfs first. Builds are signed with the debug key in
the repository (`spike-debug.keystore`), so a newer build installs over an older one
and keeps the rootfs and the sign-in.

## Releases and updates

Released builds update themselves: the app asks GitHub for the latest published release
of this repository, downloads its APK and hands it to Android, which only accepts it
when it is signed with the same key as the installed app. The first update asks for
confirmation (and for permission to install apps); later ones may go through without
asking.

Cutting a release:

1. Bump `versionName` and `versionCode` in `app/build.gradle.kts` and merge that to
   `main` through a pull request.
2. The **release** workflow starts on that merge: a `versionName` with no release yet
   gets the signed APK built and a release published with it, which creates the
   `vX.Y.Z` tag. No tag is pushed by hand; a `vX.Y.Z` tag pushed on `main`, or a manual
   run of the workflow, does the same. When the workflow cannot publish, it leaves a
   draft to publish by hand.
3. Installed copies see the release within six hours, or at once with **Check for
   updates** in System. Nothing stands between the merge and the update: what is
   merged with a new version goes out.

The workflow needs four repository secrets, set once. Create the key on your own
computer and keep a copy somewhere safe: without it no update can ever be installed
over a released copy.

Without a computer: in the app, **System**, **Shell**, then `apk add openssl github-cli`,
`gh auth login` and `scripts/make-release-key.sh`, which creates the key and stores the
four secrets.

```
keytool -genkeypair -v -keystore argos-release.jks -alias argos \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 argos-release.jks    # the value of RELEASE_KEYSTORE_BASE64
```

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | the keystore file, base64 encoded |
| `RELEASE_KEYSTORE_PASSWORD` | the keystore password |
| `RELEASE_KEY_ALIAS` | `argos` |
| `RELEASE_KEY_PASSWORD` | the key password (the same as the keystore's, by default) |

## Build it yourself

Linux with the Android SDK and NDK:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/build-proot.sh
./gradlew assembleDebug
```

`HOST_BUILD=1 scripts/build-proot.sh` builds proot for the local machine instead, to
try the proot invocation without a phone.

## See the screens

The **screens** workflow opens the app in an emulator, on a phone, with large text and on a
tablet, and keeps a picture of every screen (`scripts/screens.py`). With an emulator of your own
running: `./gradlew -Pargos.emulator assembleDebug`, then
`scripts/screens.py app/build/outputs/apk/debug/app-debug.apk pictures`.

## See that the CLIs still install

The **clis** workflow installs Claude Code, Codex and Antigravity every day on 64-bit ARM, in the
app's own Alpine and under its own proot, and sees that each starts and answers in the shapes the
app reads (`scripts/check-cli.sh`). When one stops working it opens an issue, and closes it when
it works again. Nobody signs in there, so a chat is not tried.

## Conventions

Same as Argos: Conventional Commits in English, every commit signed off
(`git commit -s`), no tool attribution in commits or pull requests.
