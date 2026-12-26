#!/usr/bin/env bash
# Installs one CLI the way the app does, in the app's own Alpine under the app's own
# proot, and sees that it starts and still answers in the shapes the app reads.
# Nobody signs in. On 64-bit ARM only, as the phones.
#
#   HOST_BUILD=1 scripts/build-proot.sh
#   scripts/check-cli.sh claude|codex|gemini
#
# The last lines written to $CHECK_OUT (check-result.txt) are the version, or what failed.
set -uo pipefail

cli=${1:?claude, codex or gemini}
root=$(cd "$(dirname "$0")/.." && pwd)
src=$root/app/src/main
proot=$root/build/proot/host
work=$(mktemp -d)
rootfs=$work/rootfs
result=${CHECK_OUT:-check-result.txt}
trap 'chmod -R u+rwX "$work" 2>/dev/null; rm -rf "$work"' EXIT
: > "$result"

fail() {
  echo "$1" | tee -a "$result"
  # What a CLI prints goes into a public issue: kept short, and without what would call people or draw.
  tail -c 1500 "$work/log" 2>/dev/null | tr -d '\r\033`@<>' | tee -a "$result"
  exit 1
}

# As Guest.argv and Guest.env in the app.
home=/root
path=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
guest() { # seconds, command
  mkdir -p "$work/tmp"
  timeout -k 10 "$1" env -i HOME="$home" PATH="$path" TERM=xterm-256color LANG=C.UTF-8 SHELL=/bin/bash \
    CLAUDE_CONFIG_DIR=/root/.check DISABLE_AUTOUPDATER=1 \
    PROOT_TMP_DIR="$work/tmp" PROOT_LOADER="$proot/libproot-loader.so" \
    "$proot/libproot.so" -r "$rootfs" -0 --link2symlink --kill-on-exit -b /dev -b /proc -b /sys -w /root \
    /bin/busybox sh -c "$2" > "$work/log" 2>&1 < /dev/null
  local code=$?
  echo "\$ $2"; tail -25 "$work/log"
  return $code
}

says() { # what it is, pattern
  grep -qiE -- "$2" "$work/log" || fail "$1"
}

url=$(grep -o 'https://dl-cdn[^"]*' "$src/kotlin/dev/argos/spike/BaseSystem.kt")
sha=$(grep -o 'ROOTFS_SHA256 = "[0-9a-f]*' "$src/kotlin/dev/argos/spike/BaseSystem.kt" | cut -d'"' -f2)
curl -fsSL --retry 3 -o "$work/rootfs.tar.gz" "$url" || fail "Alpine could not be downloaded"
echo "$sha  $work/rootfs.tar.gz" | sha256sum -c - || fail "Alpine is not the file expected"
mkdir -p "$rootfs"
tar xzf "$work/rootfs.tar.gz" -C "$rootfs"
cp -L /etc/resolv.conf "$rootfs/etc/resolv.conf"

guest 600 "apk update && apk add nodejs git bash" || fail "Alpine's packages did not install"

case $cli in
  claude)
    cp "$src/assets/install-claude.mjs" "$rootfs/root/"
    guest 900 "node /root/install-claude.mjs" || fail "Claude Code did not install"
    path=/opt/argos/cli/claude/current:$path
    guest 120 "claude --version" || fail "Claude Code does not start"
    version=$(tail -1 "$work/log")
    guest 120 "claude auth status"
    says "claude auth status no longer says loggedIn" '"loggedIn"'
    # The conversation screen's own command (TalkTurn.kt). With no account it ends in an error, said in the same shapes.
    guest 180 "echo '{\"type\":\"user\",\"message\":{\"role\":\"user\",\"content\":\"hi\"}}' | claude -p --output-format stream-json --input-format stream-json --verbose --include-partial-messages --permission-prompt-tool stdio --permission-mode default"
    says "a conversation no longer ends in a result" '"type":"result"'
    ;;
  codex)
    home=/opt/argos/cli/codex
    path=$home/bin:$home/.local/bin:$path
    # As Cli.installer.
    guest 1200 "mkdir -p $home && apk add npm && npm install --global --no-fund --no-audit --prefix $home @openai/codex@latest" || fail "Codex did not install"
    guest 120 "codex --version" || fail "Codex does not start"
    version=$(tail -1 "$work/log")
    guest 120 "codex login status"
    says "codex login status no longer says that nobody is signed in" 'not logged in'
    guest 120 "codex exec --help"
    says "codex exec no longer has --json" '--json'
    ;;
  gemini)
    home=/opt/argos/cli/gemini
    path=$home/bin:$home/.local/bin:$path
    cp "$src/assets/install-antigravity.mjs" "$rootfs/root/"
    guest 900 "mkdir -p $home && node /root/install-antigravity.mjs" || fail "Antigravity did not install"
    guest 120 "agy --version" || fail "Antigravity does not start"
    version=$(tail -1 "$work/log")
    guest 120 "agy usage --json"
    says "agy usage no longer says that nobody is signed in" 'sign in'
    guest 120 "agy --help"
    says "agy no longer has --conversation" '--conversation'
    ;;
  *) echo "unknown CLI: $cli" >&2; exit 2 ;;
esac
echo "$version" | tr -d '\r\033`@<>' | tee -a "$result"
