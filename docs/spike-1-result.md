# Spike 1 result: PASS

Run on 2026-12-13 with the build of commit `d23b575` (targetSdk 36).

```
Device: samsung SM-S911B
Android 17 (API 37), patch 2026-11-05
Build: CP2A.260605.016.S911BXXSAGZK4
App targetSdk: 36
Page size: 4096
```

All ten steps passed. What that establishes:

- **proot runs from the native library folder**, with both accelerators
  (`process_vm = yes, seccomp_filter = yes`). The no-seccomp fallback was not needed.
- **Downloaded Linux binaries run through it.** The control shows the block proot gets
  around: the same `busybox`, exec'd directly from app storage, fails with
  `error=13, Permission denied`.
- **The guest is a working Alpine 3.24.4**: `apk add nodejs git` installed 22 packages
  (81.4 MiB) in 3.5 s; Node reports `linux arm64 v24.24.0`; git 2.54.1 runs.
- **Network works from the guest**: DNS and TLS to the npm registry, HTTP 200.
- **Child processes work**: Node ran a shell that ran git.

Timings: proot start 0.1 s, rootfs download 0.4 s, unpack 0.3 s (83 files, 335
symlinks), Node start 0.2 s.

Limits of this result:

- The phone runs API 37 and the app targeted 36, so this was not yet the strictest
  rule set the phone can apply. The spike 2 build targets 37 and reruns spike 1.
- One device, one Android build. It says nothing about other vendors or later updates.
- Short commands only. Long sessions, many child processes and background limits are
  spike 4.
