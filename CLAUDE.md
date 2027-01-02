# CLAUDE.md

How work on this repository goes from a request to a published version. The steps are
the ones actually followed; where a step cannot be done from a cloud session, it says so.

## What can be checked, and where

- **There is no Android SDK in a cloud session.** Nothing is built or run locally. The
  **build** workflow (`.github/workflows/build.yml`) runs on every push to a branch and is
  the only compile check: it builds the debug APK and compiles the release Kotlin, in three to
  five minutes. A newer push cancels the run of the one before. It does not run on `main`, except
  through the **cache** workflow when a Gradle file changes, to renew the cache the branches read.
- **The screens open in an emulator**: the **screens** workflow (`scripts/screens.py`) starts
  the app with a made-up installation, goes through its screens and fails when one crashes.
  It runs on branches only, and skips one that changes nothing in the app but its version. Nothing
  checks the screens again after the merge, so read its result even when it ends after that.
  Its log says what each screen showed; the pictures are its `screens` artifact. There is no
  proot for the emulator, so no chat, terminal or connection is tried there.
- **The CLIs are installed and started every day** on 64-bit ARM: the **clis** workflow
  (`scripts/check-cli.sh`) opens an issue when one stops working. Nobody signs in there.
- **The page and the README have pictures** in `docs/pictures`, made by the screens workflow
  (`page-*`). On a branch it also writes them in its log, in base64, because a cloud session cannot
  download artifacts.
- **Nothing is run on a phone** unless the user does it. The debug APK of a commit is the
  `argos-dev-apk` artifact of its build run; it installs next to the released app.
- Say so plainly in every report and pull request: "Checked by the CI build only. Nothing
  here was run on a phone." List what the user should try first, most fragile first.

## Commits

Conventional Commits, in English:

```
<type>(<scope>): <description — lowercase, imperative, no trailing period>
```

- **type**: `feat`, `fix`, `chore`, `refactor`, `docs`, `style`, `test`, `perf`, `build`, `ci`.
- **scope**: optional, the area touched (`terminal`, `chat`, `release`, `build`).
- **body**: when the change needs explaining (why, what it trades off), wrapped at ~72.
- **Sign off every commit** (`git commit -s`), authored as the repository's owner.
- **Never** add a `Co-Authored-By:` trailer, a "Generated with Claude Code" line or any
  other Claude attribution, in commits or in pull request descriptions.

## From a change to `main`

1. Start the working branch from the latest `main`
   (`git fetch origin main && git checkout -B <branch> origin/main`). After a pull request
   is merged, the branch is started again from `main` under the same name.
2. Make the change, update `docs/FEATURES.md` where it describes what changed (and `README.md`,
   `PRIVACY.md` or the page in `docs/` when what they say is no longer so), add both
   `values/strings.xml` and `values-pt/strings.xml` for any new text.
3. Commit and push the branch. Wait for the **build** run of that commit and read its
   result: on a failure, the compiler's lines are in the job's log (`e: file://…`).
4. Report to the user: what changed, what is fragile, where the APK is. Open the pull
   request when they ask for it.
5. **One topic per pull request**, merged with **squash**, so the pull request's title
   becomes the commit on `main`. The body says what changed, how it is done where that
   is fragile, what is not in the change, and how it was checked.
6. Merge when the user asked for the merge and the build is green on the head commit.

## Releasing a version

A release is the merge of a version bump. No tag is pushed by hand.

1. With the work merged, bump `versionName` and `versionCode` in `app/build.gradle.kts`
   on a fresh branch from `main`. `0.X.Y` has the code `X * 100 + Y` (0.5.10 is 510).
2. Commit as `chore(release): X.Y.Z`, push, open a pull request with that title. Its body
   is one line on what the version brings, and "Merging this publishes the release."
3. When its build is green, squash-merge it.
4. The **release** workflow starts on that merge, because `app/build.gradle.kts` changed
   on `main` and the version has no release yet. It builds the signed APK, creates the
   `vX.Y.Z` tag and **publishes** the release. Nothing stands between the merge and the
   update reaching installed copies (within six hours, or at once from the icon next to
   the version in Settings).
5. Confirm it: the release run succeeded, and the latest release is `vX.Y.Z`, not a
   draft, with `argos-X.Y.Z.apk` attached. Report the three.

The release workflow also runs on a `vX.Y.Z` tag pushed on `main` and on a manual run, and
skips a version that already has a release. It has no Gradle cache on purpose: a signed
build fetches everything itself.

## What a cloud session cannot do

- **Re-run a failed job.** Ask the user: the pull request's Checks tab, "Re-run failed
  jobs". A build that fails in under twenty seconds on
  `Plugin [id: 'org.jetbrains.kotlin.plugin.compose' …] was not found` is a failed
  download, not the change; the build workflow caches Gradle's downloads to make it rare.
- **Start a workflow by hand**, or **create, edit or publish a release**.
- **Turn on auto-merge**: the repository does not allow it. Merge through the API when
  the user asked and the build is green.

## The terminal: what the library does not give

The terminal view is [termlib](https://github.com/connectbot/termlib), used as published.
Several things on the terminal screen work around what it keeps to itself; each is
commented where it lives, and each is a place to look first when something breaks.

- Its own long press, its selection buttons and its keyboard editor are switched off or
  hidden, and replaced (`TerminalTouch.kt`, `TerminalKeys.kt`).
- It does not say whether something is drawn at a place, which mouse modes the program asked for, or whether
  the program is on its other screen. Those are read from a patch of the window and off
  the program's output (`TerminalTouch.kt`, `PtySession.kt`).
- What the screen holds and where its cursor is, for the tap that moves Antigravity's cursor
  (`PromptCursor.kt`), is read from inside termlib by the one Java file (`TerminalCells.java`):
  a new version of termlib may stop the build there. Checked with Antigravity 1.6.7.
- Whether a CLI works, asks, is done or failed is what it reports itself (OSC 7501,
  `TerminalSignals.kt`). Claude Code and Antigravity report only once the terminal says that
  it takes this, which termlib does not: Argos answers, before the emulator answers anything
  else (`PtySession.kt`). Checked with Claude Code 2.1.358 and Codex 0.180.0 against a
  made-up model, and Antigravity 1.6.6 signed out. An older version is followed by its title:
  a turning sign in front of it while it works. The same says whether a quiet chat may let
  the phone sleep: Claude Code keeps drawing while it waits (`KeepAlive.kt`).
- The key row of a chat holds the CLI's own shortcuts (`AgentKeys.kt`), checked with Claude Code
  2.1.358, Codex 0.180.0 and Antigravity 1.6.6. A CLI started by hand in a shell of the phone is
  found by the group of processes in front on the terminal, in `/proc` (`RunningAgent.kt`).
- A change of the terminal's size makes the program draw its whole screen again. The
  room under the terminal is therefore held steady while the keyboard is in use
  (`TerminalScreen.kt`).
