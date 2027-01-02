# What Argos for Android does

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
  Below it: what needs you, what is running, which projects have changes to commit, where you left
  off. The changes are those of the twelve projects used last, each with its files, its lines and its
  branch, and a tap lists them. Git is asked when Home opens and each minute while a chat works.
  A chat that ends its turn while you are elsewhere is there, and in a notification with its name and why, until
  you open it: a question, a permission, the answer ready or an error. In a terminal the
  three CLIs report this themselves; an older version of Claude Code or Codex is followed by
  its title, and the notification then only says that it waits. A question left unanswered
  on the screen notifies when you leave the chat.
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
  open terminals and one row of the keys a phone keyboard lacks. In a chat they are those of its
  CLI, called by what they do (send now, change mode, show the details), then Ctrl, Alt, paste and
  a file of the phone, with the arrows always in sight beside them. In a shell or on a server they
  are the saved commands, paste, a file of the phone, Ctrl, Esc, the arrows and the window keys of tmux; a CLI started by
  hand in a shell of the phone is noticed, and the row changes to its keys until it ends. While the
  keyboard is away the row has an Enter, except in a server's shell. The last button of the bar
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
  Antigravity asks for none, so a tap in the message being written walks its cursor there.
  Tapping
  the terminal's name brings its options, a message box for a long text among them. Chats keep running in the background, with a
  notification and the processor kept awake while any session is open, screen off included (Settings can let
  the phone sleep once they have been quiet for 5, 15 or 30 minutes), and an earlier chat is resumed by its CLI. In the lists, a chat slid to the right is
  archived (closed, and kept among the earlier ones) and a row slid to the left is deleted.
  The earlier ones are all those the CLIs have on the phone: also one started by hand in the
  console, or begun inside a terminal (with `/clear`, say), goes in the list, under the project whose
  folder it ran in, and opens again in a terminal. It gets there once the terminal it runs in has
  ended, and one taken off the list does not come back. The list holds 400. Those on a server are not in it.
  A search over the lists looks at the chats' names, at their tags and at what was said, in
  conversations and in the terminals of the phone; what the tools answered is left out. Of
  Antigravity it may find only what you wrote. Holding a chat down shows where it was left without
  opening it, and gives it tags, which then stand over the lists to pick by.
- **Artifacts**: the pages Claude Code publishes on claude.ai. A conversation can make them, as a
  terminal can, with an account of claude.ai and not an API key. A project lists those its chats
  on this phone made or changed, read off Claude Code's own transcripts. Projects also leads to
  every artifact of the accounts, wherever it was made: that list is asked of Claude Code with one
  message on its smallest model, once a day at most when the page is opened or when asked to read
  it again, and it takes a little of the plan. It holds the 200 most recent of each account, and
  not those others shared. A tap opens one in the browser; its menu copies the link or goes to the
  chat. One deleted on claude.ai stays listed while the chat that made it is on the phone.
- **Projects**: one folder per project in the Linux environment, optionally cloned from a Git
  repository. A chat starts in its project's folder. A project's files are listed on a page of
  their own, reached from the project and from a chat's options; a text is read there and edited
  (undo, find, the colours of the code), and any other file opens in the phone's own apps or is
  shared. Saving keeps the file's line ends and asks first when something else, a chat perhaps,
  wrote to it after it was opened. A long text (over 100,000 characters or 4,000 lines) and one
  that is not in UTF-8 are only read. Next to it, the changes since the last commit, by file and
  line, to look at: a commit is made by asking for it in a chat. A project's menu also lists the
  MCP servers Claude Code has there, adds and removes them by its own commands, and edits what it
  may do in that project without asking, or not at all (the rules in the project's `.claude`
  folder). In a terminal, the clip of the key row brings a file of the phone in, an image above
  all, and writes its path for the CLI to read. Paste does the same with an image copied in
  another app, and so does Ctrl+V while a CLI is in the terminal. On a server the file is sent
  there first, over a connection of its own, to `~/.argos/attachments`, where only that user can
  read it and where it stays until you delete it. That needs the phone's key or a saved password,
  and does not reach inside a container.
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
  server to the phone alone. The containers are those of Docker or Podman and, on a Proxmox
  node, its own (LXC), which have a terminal and no log. Each can be started, stopped and
  restarted; a Proxmox one is asked to shut down, never cut off. Those of a Docker Compose
  project are listed under it, and are started, stopped and restarted together: by Compose, in
  its order, where the server has it. While the list is on screen, the CPU and the memory of each
  running container of Docker or Podman are read again every few seconds, over one connection that
  closes when you leave; those of a Proxmox container are not shown. A user who is not root needs
  sudo without a password for `/usr/sbin/pct`. Kept with tmux, a server's terminal is connected to again by
  itself when the network drops, with what ran in it.
  Its page also opens its files, over SFTP: go through the folders, send files of the phone there,
  save them on the phone or open them in another app, make, rename and remove, open a terminal in
  a folder, and edit a text in the same editor as a project's. What is sent takes the place of what
  was there only once it is whole, keeps its permissions, and is asked about first; a text is written
  in its own place, unless it changed on the server meanwhile, which is asked about too. Transfers go
  one after the other and carry on when the page is left. A folder is removed only when empty. It is
  all done as the user who signs in: there is no sudo here, and like the status it needs the phone's
  key or a saved password.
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
  opens it. What it reads in an account's folder are the conversations, to list and search them on
  the phone, and the one thing it writes there are those you import from the desktop.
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
- **Limits**: one page, opened from the dial on Home or from Settings, has the limits of Claude Code,
  Codex and Antigravity together, for every account: how much of each is used, when it renews, and
  whether it lasts until then at the pace so far. On top is the one that needs attention, and
  which of the others have room. The dial takes the colour of what is close. Each number is what the
  CLI itself says. Codex and Antigravity are asked, which spends nothing; Claude Code says it only
  along with an answer in a conversation, so its number is from the last one and says how old it is.
  Home and a conversation warn from 85%.
- **Storage and updates**: a page tells what Argos takes of the phone and clears what can go. The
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
  **Alpha** menu with a plain system console and the diagnostics ([the spikes](SPIKES.md)).
