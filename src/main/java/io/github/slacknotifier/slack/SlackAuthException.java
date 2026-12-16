package io.github.slacknotifier.slack;

/** Indicates that the stored browser-session credentials are no longer usable. */
public final class SlackAuthException extends RuntimeException {
  private final String code;

  public SlackAuthException(String code) {
    super(
        "The stored browser session is no longer usable ("
            + code
            + ").\n"
            + "   "
            + meaningOf(code)
            + "\n"
            + ("account_inactive".equals(code)
                ? "   Ask the user or workspace administrator to restore access; do not keep refreshing the session."
                : "   If session refresh is authorized, run once: slack-notifier login --headless\n"
                    + "   If that fails, ask the user to run slack-notifier login and finish signing in."));
    this.code = code;
  }

  public String getCode() {
    return code;
  }

  private static String meaningOf(String code) {
    return switch (code) {
      case "token_expired" -> "The browser session behind these tokens has expired.";
      case "token_revoked" -> "The token was revoked by you or a workspace admin.";
      case "account_inactive" -> "The account these tokens belong to is deactivated.";
      case "not_authed" -> "No credentials reached Slack.";
      case "dbd_cookie_expired" -> "The captured dbd cookie has expired; no request was sent.";
      case "dbsc_cookie_invalid" -> "Slack rejected the device-bound session cookies.";
      default -> "The token was not accepted.";
    };
  }
}
