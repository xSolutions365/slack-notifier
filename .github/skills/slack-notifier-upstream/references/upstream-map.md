# Upstream investigation map

Use these as starting points, not proof that current behaviour is identical.
Resolve current revisions and inspect the relevant code before proposing changes.

## Source correspondence

Prefix local source paths with `src/main/java/io/github/slacknotifier/` and
local test paths with `src/test/java/io/github/slacknotifier/`.

| Concern | Local implementation | Likely upstream source |
|---|---|---|
| CLI options and actions | `Main.java`, `Actions.java`, `help/Help.java` | `src/commands/auth.ts`, `src/commands/messages.ts`, `src/program.ts` |
| Browser launch and profile shutdown | `browser/Browser.java` | `src/lib/browser-launcher.ts`, `src/lib/browser-auth.ts` |
| DevTools transport | `browser/CdpClient.java` | `src/lib/cdp-client.ts` |
| Token, cookie and User-Agent capture | `browser/Capture.java` | `src/lib/browser-auth.ts`, `src/lib/user-agent.ts` |
| Credential persistence | `slack/StoredCredentials.java`, `slack/StoredConfig.java`, `slack/ConfigStore.java` | `src/lib/auth.ts`, `src/lib/workspaces.ts`, `src/lib/secret-store.ts`, `src/types/index.ts` |
| API headers, encoding and retries | `slack/SlackClient.java`, `slack/SlackHttpTransport.java`, `slack/SlackHttpResponse.java` | `src/lib/slack-client.ts`, `src/lib/retry.ts`, `src/lib/rate-limiter.ts` |
| Authentication errors | `slack/SlackAuthException.java`, `Main.java` | `src/lib/auth-errors.ts`, `src/lib/command-errors.ts` |
| Channel lookup and Enterprise Grid | `slack/ChannelResolver.java` | `src/lib/name-resolver.ts`, `src/lib/slack-client.ts` |
| Safe diagnostics | `Diagnostics.java` and its call sites | `src/lib/logger.ts`, `src/lib/log-redaction.ts` |

Inspect corresponding `*.test.ts` upstream. Locally start with
`browser/CaptureTest.java`, `browser/BrowserTest.java`,
`browser/CdpClientTest.java`, `slack/SlackClientTest.java`,
`slack/ConfigStoreTest.java`, `slack/ChannelResolverTest.java`,
`ActionsTest.java` and `PackagedCliIT.java`, as appropriate.

For example, after changing capture and HTTP authentication:

```zsh
mvn -q -Dtest=CaptureTest,BrowserTest,CdpClientTest,SlackClientTest,ConfigStoreTest test
mvn verify
```

## Known authentication investigation

Treat these as historical evidence and verify their current state:

| Evidence | Finding and relevance |
|---|---|
| [shaharia-lab/slackcli#559](https://github.com/shaharia-lab/slackcli/pull/559) | Preserves `dbd` during browser login and API requests. The reported comparison held the endpoint and token fixed: `d` alone failed; `d` plus `dbd` succeeded. Includes scoping and conflicting-cookie tests. |
| [shaharia-lab/slackcli#538](https://github.com/shaharia-lab/slackcli/pull/538) | Captures the signed-in page's User-Agent and reuses it for browser-session requests. |
| [shaharia-lab/slackcli#563](https://github.com/shaharia-lab/slackcli/pull/563) | Splits cookie eligibility, matching and scope checks into helpers; useful for understanding the rules, not a separate feature to port. |
| [shaharia-lab/slackcli#579](https://github.com/shaharia-lab/slackcli/issues/579) | Reports token capture succeeding followed by `auth.test` HTTP 403; comments confirm resolution in v0.20.0 with the cookie fix. |
| [shaharia-lab/slackcli#568](https://github.com/shaharia-lab/slackcli/issues/568) | Reports a roughly 30-minute `dbd` expiry on one setup and successful headless recapture. Do not assume that lifetime applies to every workspace. |
| [shaharia-lab/slackcli#570](https://github.com/shaharia-lab/slackcli/pull/570) | Points browser-session HTTP 401/403 failures at session renewal rather than mislabelling every rejection as a connection failure. |
| [shaharia-lab/slackcli#571](https://github.com/shaharia-lab/slackcli/pull/571) | Allows Chrome to exit after acknowledging `Browser.close` so profile writes are not discarded by an immediate termination signal. |
| [shaharia-lab/slackcli#611](https://github.com/shaharia-lab/slackcli/issues/611) | Proposes automatic headless refresh and retry. It was an open proposal when investigated, not part of the notifier's adopted fix. Recheck its current status and obtain scope approval before adopting such behaviour. |

### Preserve the adopted invariants

- Read the actual Slack page User-Agent; never invent a Chrome identity.
- Decode `d` once and encode it for the Cookie header. Preserve `dbd` exactly
  as captured; do not decode or double-encode its opaque value.
- Associate `dbd` only with matching Slack domains, API paths and eligible
  first-party partitions. Fail explicitly on conflicting eligible values.
- Store captured credentials with owner-only permissions and redact all
  credential record string representations and diagnostics.
- Send requests directly from Java to a validated workspace origin with the
  captured cookies, original User-Agent and `Origin: https://app.slack.com`.
- Respect recorded cookie expiry, provide renewal guidance and preserve
  explicit user control over browser refresh. Do not retry failed sends.

The original notifier failure exposed only HTTP 403 after capture. Safe
diagnostics revealed Slack's `dbsc_cookie_invalid` identifier. Comparing the
actual upstream flow identified missing `dbd` and User-Agent capture; the Java
adaptation then authenticated successfully after the browser had closed.
Do not conclude that a running browser is required for every API request from
that error alone, and do not assume every future 403 has this same cause.
