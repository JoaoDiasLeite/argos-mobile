# Privacy

Argos for Android has no server, no account of its own, no ads and no statistics. Whoever makes
it receives nothing from your phone.

## What stays on the phone

- Your projects, conversations, tasks and servers, in the app's private folder. Android's
  cloud backup is off for Argos.
- The sign-in of each tool, in a folder that the tool itself writes and reads. Argos does not open
  the credentials in it. It reads the conversations the tools keep there, to list them, to search
  them and for the links of the artifacts your chats made, and sends them nowhere. It keeps the
  titles and links of the artifacts your account lists.
- Server passwords you choose to save, encrypted with a key of the phone's Keystore, and the
  phone's SSH key.

Removing the app removes all of it. Backups are files you make, where you choose to put them.

## What the phone connects to, and why

| Who | When | What for |
|---|---|---|
| Anthropic, OpenAI or Google | When you use Claude Code, Codex or Antigravity | What you write, and what the tool reads in the project to answer, goes to the company that makes the tool. Their terms and privacy policies apply, and so do the tools' own settings about usage data |
| GitHub | Every six hours or so while the app is used, and when you update | To see whether there is a new version, and to download it |
| Alpine Linux and npm | On installation and updates | The Linux environment, Claude Code and Codex |
| Google and Ubuntu | If you install Antigravity | The tool, and a system library it needs |
| Cloudflare and Google (1.1.1.1 and 8.8.8.8) | Whenever a tool uses the network | They turn the names of servers into addresses for the Linux environment, so they see those names |
| Your servers | When you connect to them | SSH, straight from the phone. An image or a file you paste or attach in a server's terminal is copied to that server, and so are the files you send to one of its folders. A file of a server that you open in another app or share is kept on the phone for about a day |

A tool can also open pages or run commands that use the network, as part of what you asked for.
In a conversation, Claude Code asks before it runs a command, unless you allow it not to.

As with any connection, these services see the phone's network address.

## Reporting a problem

Nothing is sent by itself. The app gathers its version, the phone's model and the last error, takes
out what looks like a key, an address or a project's name, and shows you the text. If you open it as
an issue on GitHub, it is public.
