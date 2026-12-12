# Argos for Android

The Android port of [Argos](https://github.com/JoaoDiasLeite/argos). The plan is in
the Argos repository, `docs/ANDROID_PORT_PLAN.md`. This repository currently holds
**spike 1** only: a throwaway test app, not the product.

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

## Run it

1. Open the latest run of the **build** workflow under Actions and download the
   `argos-spike-1-apk` artifact.
2. Unzip it and install `app-debug.apk` on the phone (allow installs from the app you
   open it with).
3. On Wi-Fi, open **Argos spike 1** and tap **Run**. It downloads about 4 MB, then
   some tens of MB of packages, and takes a few minutes.
4. Tap **Share** or **Copy log** and keep the whole log, including the device lines at
   the top.

**Reset and run** deletes the rootfs first. Each CI build is signed with a new debug
key, so uninstall the old copy before installing a newer build.

## Build it yourself

Linux with the Android SDK and NDK:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/build-proot.sh
./gradlew assembleDebug
```

`HOST_BUILD=1 scripts/build-proot.sh` builds proot for the local machine instead, to
try the proot invocation without a phone.

## Conventions

Same as Argos: Conventional Commits in English, every commit signed off
(`git commit -s`), no tool attribution in commits or pull requests.
