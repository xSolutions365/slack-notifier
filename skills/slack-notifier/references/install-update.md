# Install or update slack-notifier

## Contents

- Install or update the jar
- Launcher (first install only)
- Verify
- Roll back
- Update the agent skill

## Install or update the jar

Requires Java 21 or later (`java -version`). The same script installs or
updates. It downloads into a staging directory beside the installed jar,
verifies the checksum and smoke-tests the new jar, and only then keeps the
current jar as `slack-notifier.jar.previous` and renames the new one into place.
If any step fails, the installed jar is unchanged.

```bash
dir="$HOME/.local/share/slack-notifier"
base="https://github.com/xSolutions365/slack-notifier/releases/latest/download"
mkdir -p "$dir" &&
stage="$(mktemp -d "$dir/.update.XXXXXX")" &&
curl -fL "$base/slack-notifier.jar" -o "$stage/slack-notifier.jar" &&
curl -fL "$base/checksums.txt" -o "$stage/checksums.txt" &&
(cd "$stage" && shasum -a 256 -c checksums.txt) &&
java -jar "$stage/slack-notifier.jar" help --json >/dev/null &&
{ [ ! -f "$dir/slack-notifier.jar" ] || cp -p "$dir/slack-notifier.jar" "$dir/slack-notifier.jar.previous"; } &&
mv -f "$stage/checksums.txt" "$dir/checksums.txt" &&
mv -f "$stage/slack-notifier.jar" "$dir/slack-notifier.jar" &&
rmdir "$stage"
```

Use `sha256sum -c checksums.txt` where `shasum` is unavailable. After a failed
run, report the failing step; a leftover `.update.*` staging directory holds
only the unverified download.

Commands already running keep the jar they started with; the next invocation
uses the new one. Pause scheduled jobs first, so a sequence such as
login, whoami and send does not span two versions.

Never touch `~/.config/slack-notifier` (or `SLACK_NOTIFIER_CONFIG_DIR`) while
updating: stored credentials and the browser profile carry over.

## Launcher (first install only)

Skip this when `command -v slack-notifier` already resolves.

```bash
mkdir -p "$HOME/.local/bin" &&
cat > "$HOME/.local/bin/slack-notifier" <<'EOF' &&
#!/usr/bin/env bash
exec java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar" "$@"
EOF
chmod 755 "$HOME/.local/bin/slack-notifier"
```

Confirm `~/.local/bin` is on `PATH`. Aliases, functions and launchers that point
at `~/.local/share/slack-notifier/slack-notifier.jar` pick up updates without
changes. An executable elsewhere (another path or a source build) is not
updated by this script.

## Verify

Read-only; never send a test message to verify an update.

```bash
command -v slack-notifier
(cd "$HOME/.local/share/slack-notifier" && shasum -a 256 -c checksums.txt)
slack-notifier help --json
slack-notifier whoami --json --verbose
```

`help --json` must succeed through the same command agents use. On a whoami
failure, follow the skill's preflight table and bounded session recovery. A new
release can require credentials it did not previously store, so `Not signed in`
straight after an update usually means the session must be recaptured: if
authorized, run `slack-notifier login --headless --verbose` once, then whoami
again; otherwise ask the user to run `slack-notifier login --verbose`.

## Roll back

```bash
mv -f "$HOME/.local/share/slack-notifier/slack-notifier.jar.previous" \
  "$HOME/.local/share/slack-notifier/slack-notifier.jar"
```

The restored `checksums.txt` no longer matches the jar after a rollback. A newer
release may have saved credentials an older one cannot read; recapture with
login if whoami reports `Not signed in`.

## Update the agent skill

The installed skill is a separate copy. Update it with the same scope it was
installed with (`-g` for user-wide, `-p` for project):

```bash
npx skills update slack-notifier -g
```

If that does not find it, reinstall:
`npx skills add xSolutions365/slack-notifier --skill slack-notifier -g`.
