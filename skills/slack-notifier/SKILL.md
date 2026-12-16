---
name: slack-notifier
description: Post a message or notification to a named Slack channel with the slack-notifier CLI. Use when asked to send or post to Slack, notify #alerts or #general, announce a result, alert a team, or pipe build, test or deploy output into Slack. Also use for login, whoami, logout, troubleshooting authentication or HTTP 403 failures, expired dbd cookies, dbsc_cookie_invalid, and gathering safe verbose diagnostics without duplicate posts or credential disclosure.
---

# slack-notifier

Require Java 21 or later. Treat exit `0` as success and exit `1` as failure.

## Always confirm before posting

Before the first send of a task, show the user:

- the channel, exactly as it will be passed
- the full message text, verbatim

Wait for explicit approval, even unattended. Further sends in that approved
run to the same channel need no new approval; failed sends must not be rerun.

## Preflight

Run this read-only check first; local credential problems can fail before HTTP:

```bash
slack-notifier whoami --json --verbose
```

| Result | Meaning | Do this |
| --- | --- | --- |
| exit `0`, JSON on stdout | Verified | Check the expected account/workspace before proceeding |
| `command not found` | Not installed | See *If the command is missing* |
| `Not signed in` | No usable credentials; config may be absent, malformed or incompatible | Ask for interactive login; never dump or edit config |
| `dbd_cookie_expired` | Local cookie expiry; no request sent | Follow bounded session recovery below |
| `dbsc_cookie_invalid` | Slack rejected device-bound cookies | Follow bounded session recovery below |
| `invalid_auth`, `token_expired`, `token_revoked`, `not_authed` | Slack refused credentials | Follow bounded session recovery below |
| `account_inactive` | Deactivated account | Ask the user/workspace administrator to restore access; do not loop login |
| HTTP `401`/`403` | Session or access-policy refusal, not proof of expiry | Inspect response format/request ID; follow recovery once, then check browser access and VPN/proxy policies |
| Network error, HTTP `5xx`, unreadable response | Connectivity, server or response failure | Check connectivity/Slack availability and access requirements; do not assume expiry |

Failures exit `1`, leave stdout empty, and put errors/verbose metadata on stderr;
do not parse failure stdout as JSON. Read `slack-notifier help whoami --json`
for `errors` entries and their `fix` instructions.

## Bounded session recovery

If session refresh is authorized, run this sequence **at most once**:

```bash
slack-notifier login --headless --verbose
slack-notifier whoami --json --verbose
```

Only verify after login succeeds. Preserve a known workspace with `--workspace`.
Headless login reuses the dedicated signed-in browser profile; it cannot finish
interactive sign-in or MFA. If it fails, ask the user to run
`slack-notifier login --verbose` interactively; never launch it unattended.
If verification still fails, stop and investigate; do not loop or silently switch workspaces.
Login recaptures `d`, any matching `dbd` cookie and the actual browser User-Agent;
failed validation does not replace stored credentials. API calls remain browser-free.
Do not delete the browser profile or run logout as troubleshooting.

Use the same executable throughout: a source build does not update an installed
jar. If `--verbose` is unrecognized, inspect its help and request an upgrade.
Use only reviewed metadata as evidence: elapsed time, capture stage, credential
presence, API host/method, HTTP status, JSON vs HTML, bounded error code, request
ID and retry delay. Hosts/IDs can identify an organisation or request. Never
collect raw responses, CDP frames, tokens, cookies, config contents or message bodies.

## Sending

```bash
slack-notifier send --channel "#alerts" --message "Deploy finished" --json
```

Always pass `--json`; quote the successful result's `channel`, `ts` and `permalink` back to the user.

- Quote any channel starting with `#`, or the shell treats it as a comment.
- Accept a bare name, channel ID or Slack archive link with `--channel`;
  prefer a provided ID to skip name resolution.
- Omit `--message` to read stdin:

```bash
./run-build.sh 2>&1 | tail -20 | slack-notifier send -c "#alerts" --json
```

Keep messages short; summarize long output with a link instead of pasting it.

## Never retry a failed send

If a send fails with a server or network error, the message may still have been
posted. Re-running risks double-posting. Report the failure to the user
instead. Never rerun it just to add verbosity; diagnose with
`slack-notifier whoami --json --verbose`. A successful refresh does not authorize
resending. The CLI does not retry writes on network/server errors; it only
retries HTTP `429`, where Slack explicitly rejected the request.

## Everything else

Read the CLI's options, JSON shapes and known errors/fixes rather than guessing:

```bash
slack-notifier help --json        # the whole CLI as data
slack-notifier send --help        # the same, human-readable
```

When a command fails with a Slack error code, look it up in the `errors` array
for that command — each entry carries a `fix`. For unresolved bugs needing a
source change, use the repository's `slack-notifier-upstream` maintenance skill.

## If the command is missing

With Java 21 or later installed, download the latest release and install a
launcher:

```bash
mkdir -p "$HOME/.local/share/slack-notifier" "$HOME/.local/bin" &&
curl -fL "https://github.com/xSolutions365/slack-notifier/releases/latest/download/slack-notifier.jar" \
  -o "$HOME/.local/share/slack-notifier/slack-notifier.jar" &&
curl -fL "https://github.com/xSolutions365/slack-notifier/releases/latest/download/checksums.txt" \
  -o "$HOME/.local/share/slack-notifier/checksums.txt" &&
(cd "$HOME/.local/share/slack-notifier" && shasum -a 256 -c checksums.txt) &&
cat > "$HOME/.local/bin/slack-notifier" <<'EOF' &&
#!/usr/bin/env bash
exec java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar" "$@"
EOF
chmod 755 "$HOME/.local/bin/slack-notifier"
```

Confirm `~/.local/bin` is on `PATH` and run `slack-notifier help`. See the
repository README for checksum verification alternatives and building from source.

## Notes

- Never print stored credentials in `~/.config/slack-notifier` (or `SLACK_NOTIFIER_CONFIG_DIR`).
- On Enterprise Grid, resolving a channel by *name* only finds channels the
  signed-in account is a member of. If a name is not found, ask for the channel
  ID. See `slack-notifier help send` for detail.
- `slack-notifier logout` deletes the stored credentials and the browser
  profile. Only run it when the user asks.
