# Argos for Android

Claude Code, Codex and Antigravity on your phone, with the accounts you already have.

Argos runs the official command-line tools on the phone itself, in a small Linux environment
of its own. There is no root, no Termux and no computer left on somewhere else. You write what
you want done, and see what it read, what it changed and what it asks to run.

<p>
  <img src="docs/pictures/page-chat.webp" width="24%" alt="A conversation in which Claude Code fixes a search and shows the code">
  <img src="docs/pictures/page-guide.webp" width="24%" alt="The first steps on Home: sign in with one of three accounts">
  <img src="docs/pictures/page-tasks.webp" width="24%" alt="The list of tasks, with their reminders">
  <img src="docs/pictures/page-servers.webp" width="24%" alt="The list of SSH servers">
</p>

It is young: until version 1.0.0, expect things to change and to break.

## What you need

- A phone or tablet with **Android 10 or later** and a 64-bit ARM processor (nearly all of the last years).
- About **1 GB free** while it installs. It keeps about 450 MB, and Codex and Antigravity take
  about 400 MB more each, if you want them.
- An account of **Claude**, **ChatGPT** or **Google**. What each one lets you do in its tool, and
  how much, is up to that company and your plan.

## Install

1. On the phone, open the [latest release](https://github.com/JoaoDiasLeite/argos-mobile/releases/latest)
   and download the file that ends in `.apk`.
2. Open it. Android asks once whether your browser may install apps: allow it, go back and
   tap **Install**. Google may warn that it does not know the app; it is not on the Play Store.
3. Open **Argos** and tap **Get started**, on Wi-Fi if you can. It takes a few minutes, and you can
   leave the app meanwhile.
4. Follow the first steps on Home: sign in, then ask for something.

After that the app tells you of new versions by itself. Android accepts an update only when it is
signed with the same key as the app you have.

## What it does

- **Conversations** with Claude Code, as in a chat app: it asks before it runs a command or
  changes a file, and shows it whole. Or the tool's own screen, in a real terminal.
- **Goes on in the background**, and a notification says when it ends or waits for you. You can answer from there.
- **Projects**, from a folder or a Git repository, with their files and what changed since the last commit. Home says which have work to commit.
- **Servers** over SSH, with a terminal, their files, their status, their containers and tunnels.
- **Tasks** with reminders, written as you would say them.
- **Several accounts** per tool, side by side, and one page with how much of each plan is used and whether it lasts until it renews.
- **Backups**, by hand or automatic, closed with a passphrase if you want.
- In **English and Portuguese**, light and dark, on phones and tablets.

Everything, in detail: [docs/FEATURES.md](docs/FEATURES.md).

## Privacy

Argos has no server and collects nothing. What you write goes from the phone to the company
whose tool you use. [PRIVACY.md](PRIVACY.md) says what the app connects to and what stays on the phone.

## When something goes wrong

**Settings, System, Report a problem** gathers the version, the phone and the last error, shows
you all of it, and opens it as an issue here if you agree. Or open an
[issue](https://github.com/JoaoDiasLeite/argos-mobile/issues) yourself.

## Not official

Argos is an independent project. It is not made, endorsed or supported by Anthropic, OpenAI or
Google. Claude and Claude Code, ChatGPT and Codex, Google, Gemini, Antigravity and Android are
names of their owners, used here only to say what the app works with. The tools are downloaded from
where their makers publish them, and used under their makers' terms.

## For who wants to work on it

- [Building, trying and releasing](docs/DEVELOPMENT.md)
- [The spikes](docs/SPIKES.md) that showed it could be done
- [Third-party code](NOTICE.md) in the app
- The desktop app: [Argos](https://github.com/JoaoDiasLeite/argos). This is its Android port, and
  the plan for it is there, in `docs/ANDROID_PORT_PLAN.md`.

Conventions are those of Argos: Conventional Commits in English, every commit signed off
(`git commit -s`), no tool attribution in commits or pull requests.

[MIT licence](LICENSE).
