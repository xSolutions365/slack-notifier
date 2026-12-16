# Copilot instructions

`slack-notifier` is a Java 21 / Maven / picocli CLI that is frequently operated by
AI agents. Every change must keep its output good enough for an agent to diagnose
a failure and choose a safe next step without reading source code, guessing,
or exposing secrets.

## CLI feedback contract

When adding or changing any command, error path or Slack/browser interaction:

- **Make every failure distinguishable and actionable.** Print one stderr message
  that names the condition (a stable phrase or Slack error code such as
  `dbd_cookie_expired`) and the concrete next command or check. Do not collapse
  distinct causes into a generic message. Do not claim a cause the evidence does
  not prove; for example, HTTP 403 is not proof of token expiry.
- **Preserve the output contract.** Exit `0` on success and `1` on failure.
  Errors, progress and diagnostics go to stderr. With `--json`, stdout contains
  exactly one JSON object on success and nothing on failure.
- **Register every new failure in help.** Add or update its `ErrorSpec`
  (`condition` plus `fix`) in `src/main/java/io/github/slacknotifier/help/Help.java`
  for each affected command. Human and JSON help (`help <command> --json`) are
  rendered from that single specification. Runtime hints should point to it via
  `Help.failureHint`.
- **Expose diagnostic stages through `--verbose`.** Use `Diagnostics` to log safe
  metadata only: elapsed time, stage, credential *presence*, API host/method,
  HTTP status, response format (JSON/HTML/text), bounded error identifiers and
  allowlisted request IDs, and retry delays.
- **Never leak secrets or payloads.** Never print tokens, cookies (`d`, `dbd`),
  User-Agent values, config contents, message text, raw response bodies, CDP
  frames, browser URLs or raw exception messages from untrusted sources, in
  normal or verbose output.
- **Keep recovery safe for agents.** Recommend the read-only probe
  `slack-notifier whoami --json --verbose` for diagnosis. Session refresh
  (`login --headless`) should be attempted at most once and followed by
  re-verification. Never suggest re-running a failed `send` (it may already have
  posted), running `logout`, or deleting the browser profile as troubleshooting.
  Writes are retried only on HTTP 429.

## Keep guidance in sync

A change to failure behavior is incomplete until all of these agree:

- `Help.java` errors/notes (the CLI's self-description)
- `skills/slack-notifier/SKILL.md` decision table and recovery steps (keep it
  under the line limit enforced by `SkillContractTest`)
- README troubleshooting

Add focused tests for new diagnosable failures: help/error coverage in
`HelpTest`, skill alignment in `SkillContractTest`, and stdout/stderr separation
and redaction in `PackagedCliIT` where the packaged CLI behavior changes. Run
`mvn verify` before committing.

For failures that may already be fixed upstream in `shaharia-lab/slackcli`, use
the `.github/skills/slack-notifier-upstream` skill.
