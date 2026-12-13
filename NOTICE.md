# Third-party code

Argos for Android is MIT licensed (see `LICENSE`). The APK also carries the pieces
below. Versions and hashes are pinned in `scripts/build-proot.sh` and
`app/build.gradle.kts`.

| Piece | Licence | How it is used |
|---|---|---|
| [proot](https://github.com/termux/proot) (Termux fork) and its loader | GPL-2.0-or-later | Built from unmodified source at the pinned commit and shipped as two separate executables (`libproot.so`, `libproot-loader.so`). The app starts them as processes; it does not link them. The exact source is that commit of that repository. Because talloc is linked in, the resulting binary is distributed under GPL-3.0 terms |
| [talloc](https://talloc.samba.org) 2.4.2 | LGPL-3.0-or-later | Statically linked into proot. `third_party/talloc-compat/replace.h` is our own stand-in for Samba's build configuration header |
| `app/src/main/c/pty.c` | MIT (ours) | The pty helper, loaded through JNI |
| [termlib](https://github.com/connectbot/termlib) 0.4.0 (ConnectBot) | Apache-2.0 | The terminal emulator view, linked into the app. It carries [libvterm](https://www.leonerd.org.uk/code/libvterm/) (MIT) as native code |
| Jetpack Compose, AndroidX | Apache-2.0 | The user interface toolkit, linked into the app |
| Apache Commons Compress | Apache-2.0 | Linked into the app to unpack the rootfs archive |

Not in the APK: the Alpine Linux rootfs and the packages installed into it are
downloaded on the device from Alpine's own mirrors.
