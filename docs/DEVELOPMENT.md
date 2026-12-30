# Building, trying and releasing Argos for Android

## Try a build before it is released

1. Open the run of the **build** workflow for the branch under Actions (it does not run on
   `main`, but can be started there by hand) and download the
   `argos-dev-apk` artifact. It is a test build: it installs next to the released app,
   as a separate app with its own data, and does not update itself.
2. Unzip it and install `app-debug.apk` on the phone (allow installs from the app you
   open it with).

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

## The page

`docs/index.html` and `docs/pt.html`, with `docs/style.css` and no build step. GitHub Pages can serve
them as they are: Settings, Pages, "Deploy from a branch", `main` and `/docs`. The pictures come from
the **screens** workflow (`page-*`), with content made up for them; what one page says, the other says too.

## See that the CLIs still install

The **clis** workflow installs Claude Code, Codex and Antigravity every day on 64-bit ARM, in the
app's own Alpine and under its own proot, and sees that each starts and answers in the shapes the
app reads (`scripts/check-cli.sh`). When one stops working it opens an issue, and closes it when
it works again. Nobody signs in there, so a chat is not tried.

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
