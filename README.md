# slack-notifier

Publish a notification to a named Slack channel from the command line.

```bash
slack-notifier login
slack-notifier send --channel "#alerts" --message "Deploy finished ✅"
```

No Slack app, no admin approval, no tokens to copy by hand — it signs in with
the Slack session in your own browser.

## Why this exists

[`shaharia-lab/slackcli`](https://github.com/shaharia-lab/slackcli) does all of
this and much more. This is the one slice we need — post a message — rebuilt so
there is no untrusted third-party dependency in the chain. The approach is
borrowed; the code is ours.

The release is a self-contained Java application. It requires Java 21 or later
and uses your existing browser for sign-in.

## Quick install

Use your agent to help you install with this prompt:

> "Help me install the latest https://github.com/xSolutions365/slack-notifier and also install the skill globally into my copilot skills folder"

## Install

Install Java 21 or later, then download the latest release jar and its checksum:

```bash
java -version
mkdir -p "$HOME/.local/share/slack-notifier" &&
curl -fL "https://github.com/xSolutions365/slack-notifier/releases/latest/download/slack-notifier.jar" \
  -o "$HOME/.local/share/slack-notifier/slack-notifier.jar" &&
curl -fL "https://github.com/xSolutions365/slack-notifier/releases/latest/download/checksums.txt" \
  -o "$HOME/.local/share/slack-notifier/checksums.txt" &&
(cd "$HOME/.local/share/slack-notifier" && shasum -a 256 -c checksums.txt)
```

On systems with `sha256sum` instead of `shasum`, use
`sha256sum -c checksums.txt` in the same directory. Each release includes
`slack-notifier.jar` and `checksums.txt`. If no release is available yet, use
the [build from source](#build-from-source) instructions below.

Run the jar directly:

```bash
java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar" --help
```

To use `slack-notifier` as a command, choose one of the following options.
Aliases and functions work in Bash and zsh; add the chosen definition to
`~/.bashrc` or `~/.zshrc` and reload your shell to keep it.

### Alias

```bash
alias slack-notifier='java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar"'
```

### Function

```bash
slack-notifier() {
  java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar" "$@"
}
```

### Script

For use from scripts as well as interactive shells, create a launcher:

```bash
mkdir -p "$HOME/.local/bin"
cat > "$HOME/.local/bin/slack-notifier" <<'EOF'
#!/usr/bin/env bash
exec java -jar "$HOME/.local/share/slack-notifier/slack-notifier.jar" "$@"
EOF
chmod 755 "$HOME/.local/bin/slack-notifier"
```

Ensure `$HOME/.local/bin` is on your `PATH`; for example, add
`export PATH="$HOME/.local/bin:$PATH"` to `~/.bashrc` or `~/.zshrc`.
Open a new terminal and run `slack-notifier --help`.

## Update

There is no background service: each command starts the installed jar, so an
update takes effect on the next invocation. Commands already running keep the
jar they started with. Pause scheduled jobs first, so a login, whoami and send
sequence does not span two versions.

This downloads into a staging directory, verifies the checksum, smoke-tests the
new jar, and only then keeps the current jar as `slack-notifier.jar.previous`
and renames the new one into place. If any step fails, the installed jar is
unchanged.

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

Stored credentials and the browser profile in `~/.config/slack-notifier` carry
over; do not log out or delete them to update. Aliases, functions and the
launcher above already point at this jar. A copy installed elsewhere, or a
source build, is not updated by this.

Verify the update without sending a message:

```bash
slack-notifier help --json
slack-notifier whoami --json --verbose
```

`help --json` confirms the new jar runs. Do not assume you are still signed in:
you may be updating because login was failing, or after `logout`. If `whoami`
reports `Not signed in` or a session error such as `dbsc_cookie_invalid` or
HTTP 403, sign in again:

- If the browser profile still exists (you have not run `logout`), try
  `slack-notifier login --headless --timeout 60` once.
- Otherwise, or if that fails, run `slack-notifier login` and finish signing in
  in the browser window.

Then run `whoami` again. `account_inactive` or a network error will not be
fixed by signing in.

To roll back, rename `slack-notifier.jar.previous` back to `slack-notifier.jar`,
and log in again if the newer version saved credentials the older one cannot
read.

The agent skill is a separate copy; update it with the scope it was installed
with, for example `npx skills update slack-notifier -g`. The skill's
[install and update reference](skills/slack-notifier/references/install-update.md)
gives agents the same procedure.

## Usage

```bash
slack-notifier login [--headless] [--workspace <name>] [--timeout <seconds>] [--verbose]
slack-notifier send --channel <name> [--message <text>] [--json] [--verbose]
slack-notifier whoami [--json] [--verbose]
slack-notifier logout [--keep-browser-session]
slack-notifier help [<command>] [--json]
```

### Sign in

```bash
slack-notifier login
```

A browser window opens on Slack. Sign in as you normally would and the tokens
are captured. If you are in several workspaces, the first is used — pass
`--workspace "Acme Corp"` to pick another.

The profile persists, so later runs can usually use
`slack-notifier login --headless` with no window or prompt. If Slack requires
sign-in or MFA again, interactive login is needed. Browser tokens expire with
the web session.

Login also captures the browser's User-Agent and, when present, the workspace's
`dbd` cookie. That cookie can expire much sooner than the main Slack session.
Use `slack-notifier login --headless` to capture a fresh session when prompted;
if Slack needs interaction, run `slack-notifier login` without `--headless`.
API calls still run directly in Java, without launching a browser.

### Troubleshooting

Add `-v` or `--verbose` before or after a command:

```bash
slack-notifier login --verbose
slack-notifier --verbose whoami
slack-notifier whoami --json --verbose
```

Diagnostics go to stderr, leaving stdout and JSON output unchanged. They include
elapsed time, browser connection/capture stages, credential presence (not values),
whether a `dbd` cookie was captured and its expiry recorded,
the API host and method, HTTP status, response format, a bounded Slack error
identifier, Slack request ID when available, and retry delays. Tokens, cookies,
message contents, raw response bodies and raw exception details are not included
in diagnostics. Workspace hosts and request IDs may still identify your
organisation or request; review output before sharing it.

An HTTP 403 from `auth.test` means access was forbidden, not necessarily that
the tokens expired. Use verbose output to distinguish an HTML response from a
JSON API response and obtain a Slack request ID. Check that the workspace opens
in the login browser and that your VPN/proxy and workspace access requirements
are satisfied. Failed validation does not replace existing stored credentials.
Do not delete the browser profile just to investigate a 403.

If Slack reports **`dbsc_cookie_invalid`**, it has rejected the device-bound
session cookies. Run `slack-notifier login --headless` to refresh them. This
captures `d`, a matching `dbd` cookie when present, and the browser's User-Agent,
following [the upstream fix](https://github.com/shaharia-lab/slackcli/pull/559).
If a headless refresh fails, sign in interactively. Deleting the browser profile
is unnecessary. A locally recorded `dbd` expiry prevents requests from being
sent with that expired cookie. The CLI does not refresh automatically or retry
a message after an authentication rejection.

For agents, use `slack-notifier whoami --json --verbose` as the read-only
diagnostic probe, not another send. If session refresh is authorized, refresh
at most once and run the probe again after login succeeds. Verify the intended
account and workspace; preserve a known workspace with `login --workspace`.
If verification still fails, stop and investigate rather than looping.
Never rerun a failed send merely to add verbosity or because login succeeded.
The CLI only retries writes on HTTP 429, where Slack explicitly rejected them.

Failed `send` and `whoami` commands exit `1` with empty stdout; errors and
diagnostics are on stderr, not JSON. `Not signed in` means no usable stored
credentials, including absent, malformed or incompatible configuration.
Read the command's `errors`/`fix` entries with
`slack-notifier help whoami --json` (or `help login` / `help send`) for recovery
instructions. The [agent skill](skills/slack-notifier/SKILL.md) encodes this
decision flow. Use the same executable when diagnosing and verifying: a source
build does not replace an installed jar. If `--verbose` is unrecognized, inspect
the installed command's help and upgrade it explicitly.

### Send

```bash
slack-notifier send -c "#alerts" -m "Deploy finished"
slack-notifier send -c alerts -m "Build 42 failed"
slack-notifier send -c C0123456 -m "By channel ID"
slack-notifier send -c "https://acme.slack.com/archives/C0123456" -m "By link"

# Message from stdin
./run-build.sh 2>&1 | tail -5 | slack-notifier send -c "#alerts"

# Machine-readable
slack-notifier send -c "#alerts" -m "hi" --json
# {"ok":true,"channel":"C0123456","ts":"1700000000.000100","permalink":"https://…"}
```

`--channel` takes a name, a `#name`, a channel ID, or an archive link. Names are
resolved once and cached, so repeat notifications cost a single API call.

Exit code is `0` on success and `1` on any failure, so it drops straight into a
script.

## Help, and using this from an agent

Help is written for a caller that has nothing else to go on. Every command
carries its own options, examples, `--json` shape, and the errors it can return
with what to do about each:

```bash
slack-notifier --help            # every command, with a one-line summary
slack-notifier send --help       # options, examples, JSON shape, errors
slack-notifier help send         # the same thing
```

For a caller that would rather not parse prose, the whole specification is
available as data:

```bash
slack-notifier help --json       # the whole CLI
slack-notifier help send --json  # one command
```

```jsonc
{
  "program": "slack-notifier",
  "commands": [
    {
      "name": "send",
      "summary": "Post a message to a channel.",
      "usage": "slack-notifier send --channel <name> [--message <text>] [--json]",
      "options": [{ "name": "channel", "alias": "c", "required": true, "description": "…" }],
      "examples": ["…"],
      "jsonShape": { "ok": "boolean — …", "ts": "string — …" },
      "errors": [{ "condition": "Not signed in", "fix": "Run slack-notifier login." }]
    }
  ],
  "environment": [{ "name": "SLACK_NOTIFIER_BROWSER", "description": "…" }],
  "exit_codes": { "0": "success", "1": "failure" }
}
```

Three guarantees that make this safe to drive unattended:

- **Streams are separated.** Human-readable output goes to stdout; progress and
  errors go to stderr. With `--json`, stdout carries one JSON object and nothing
  else — a failure exits `1` and writes nothing to stdout.
- **A usage error names the help to read.** `slack-notifier send -m hi` prints
  `(run "slack-notifier send --help" for usage and examples)`.
- **`--help` never does anything.** `login --help` prints help without opening a
  browser.

### Install the notifier agent skill

Help only helps an agent that already knows this tool exists. The skill in
[`skills/slack-notifier`](skills/slack-notifier/SKILL.md) is the part that
makes an agent reach for it unprompted, and it ships the operating rules the
CLI itself cannot enforce — confirm the channel and message before posting, and
never retry a failed send.

Install it from GitHub with the [`skills`](https://github.com/vercel-labs/skills)
CLI:

```bash
npx skills add xSolutions365/slack-notifier --skill slack-notifier -g                      # every detected agent, user-wide
npx skills add xSolutions365/slack-notifier --skill slack-notifier -g -a claude-code -y    # just one agent, no prompts
npx skills add xSolutions365/slack-notifier --skill slack-notifier                         # this project only
```

A global install puts the skill in the shared canonical directory
`~/.agents/skills/slack-notifier` and symlinks the agents that use their own
location. Agents reading the shared directory — GitHub Copilot and Codex among
them — pick it up from there, so it is available in every project.

The repository's [`tag-release`](.github/skills/tag-release/SKILL.md) and
[`slack-notifier-upstream`](.github/skills/slack-notifier-upstream/SKILL.md)
skills are Copilot instructions for maintaining this repository. They are
intended for contributors working in the repo, not for installation by CLI
users; do not install them with `npx skills add`.

The `slack-notifier` skill provides a safe troubleshooting decision flow and
points at `slack-notifier help --json` for the complete options and command-specific
`errors`/`fix` entries. Human and JSON help use the same specification.

## How the login works

Slack's web client authenticates with an `xoxc-…` API token sent in request
bodies and an `xoxd-…` value in the `d` cookie. Some sessions also require the
short-lived `dbd` cookie. The `d` cookie is **HttpOnly**, so page JavaScript
cannot read it. Capture reads the browser's own cookie store over the Chrome
DevTools Protocol rather than injecting a script to access cookies.

Those credentials are not bearer tokens, so requests go to your workspace host
rather than `slack.com/api`:

```
POST <workspace_url>/api/chat.postMessage
Cookie: d=<urlencoded xoxd>; dbd=<captured cookie, when present>
User-Agent: <the signed-in browser's User-Agent>
Origin: https://app.slack.com
body:   token=<xoxc>&channel=<id>&text=<message>
```

The `dbd` value is preserved as captured, without decoding or double-encoding.
Capture checks its domain, API path, first-party partition and expiry before
associating it with a workspace; conflicting values fail explicitly rather than
choosing one arbitrarily. Credentials are only sent to a validated workspace
origin, without redirects to other hosts. Chrome receives a graceful close
request and time to flush the profile before process termination is considered.

Requires Chrome, Edge, Chromium or Brave. Nothing is downloaded and no browser
is installed — it drives the one you already have.

## Security notes

- **Token and cookie values are never printed or logged**, by any command.
- Credentials live in `~/.config/slack-notifier/config.json` (mode `0600`); the
  browser profile is `0700`.
- The browser runs against **its own profile** in
  `~/.config/slack-notifier/browser-profile`, separate from your everyday
  browsing. It has to: since Chrome 136 the browser refuses remote debugging
  against the default profile, so your existing session cannot be reused. That
  is why you sign in once the first time.
- **The browser profile is a credential store.** While it exists, `login` can
  re-mint working tokens with no prompt. `logout` therefore deletes it along
  with the config; pass `--keep-browser-session` to keep it signed in.
- While the browser is open it exposes a DevTools port on loopback that any
  local process could connect to. The browser is closed as soon as capture
  finishes, and also on `Ctrl-C` or termination.
- Only `https://` URLs on a `slack.com` host are ever paired with the session
  cookie — a URL read from the browser that points anywhere else is refused.
- `chat.postMessage` is **never** retried after a server or network error,
  because a write that failed that way may still have been applied and retrying
  could double-post. A rate limit (HTTP 429) *is* retried, since Slack rejected
  the call outright.

## Enterprise Grid

Grid works, with one wrinkle. A browser session on Grid is scoped to the **org**
rather than to a workspace, so `conversations.list` is refused outright with
`enterprise_is_restricted` — posting is fine, it is only looking a channel *name*
up that Slack blocks.

When that happens, the name is resolved from the client boot payload instead,
which covers the channels you are a member of, including private ones. This is
automatic; there is nothing to configure. Passing a channel ID or an archive
link skips name resolution altogether.

Requests go to the org host (`https://<org>.enterprise.slack.com`), which is
what `auth.test` reports, and that is what `whoami` shows.

## Environment

| Variable | Purpose |
|---|---|
| `SLACK_NOTIFIER_BROWSER` | Path to a browser, if yours is not auto-detected |
| `SLACK_NOTIFIER_CONFIG_DIR` | Override `~/.config/slack-notifier` |

## Development

```bash
mvn verify          # compile, test, and package
```

### Build from source

Requires JDK 21 and Maven.

```bash
mvn verify             # -> target/slack-notifier.jar
java -jar target/slack-notifier.jar --help
```

The jar includes its application dependencies. To use the installation
examples above, copy it to the same location:

```bash
mkdir -p "$HOME/.local/share/slack-notifier"
cp target/slack-notifier.jar "$HOME/.local/share/slack-notifier/slack-notifier.jar"
```

### Release

Releases use whole-number tags only: `v1`, `v2`, `v3`, and so on. Do not use
point releases such as `v1.0.0`. To create the next tag from the latest `main`:

```bash
git fetch origin
git tag v1 origin/main
git push origin v1
```

Replace `v1` with the next unused tag for each release, and use the same tag in
both commands. Pushing the tag runs Maven verify, smoke-tests the packaged jar,
and publishes `slack-notifier.jar` and `checksums.txt` as a GitHub Release.

## Unaffiliated

Not affiliated with, endorsed by, or supported by Slack Technologies.
