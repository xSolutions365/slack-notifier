package io.github.slacknotifier.slack;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Slack browser-session credentials stored by the notifier. */
public record StoredCredentials(
    @JsonProperty("xoxc") String xoxc,
    @JsonProperty("xoxd") String xoxd,
    @JsonProperty("dbd") String dbd,
    @JsonProperty("dbd_expires_at") Long dbdExpiresAt,
    @JsonProperty("user_agent") String userAgent) {
  public StoredCredentials {
    if (!validUserAgent(userAgent)) {
      throw new IllegalArgumentException(
          "The browser User-Agent is missing or unsafe. Run slack-notifier login.");
    }
    if (dbd != null && !validCookieValue(dbd)) {
      throw new IllegalArgumentException("The dbd cookie is unsafe. Run slack-notifier login.");
    }
    if (dbdExpiresAt != null && (dbd == null || dbdExpiresAt <= 0)) {
      throw new IllegalArgumentException("The dbd expiry is invalid. Run slack-notifier login.");
    }
  }

  public static boolean validUserAgent(String value) {
    return value != null && !value.isBlank() && value.length() <= 1024
        && value.chars().allMatch(c -> c >= 0x20 && c <= 0x7e);
  }

  public static boolean validCookieValue(String value) {
    return value != null && !value.isEmpty()
        && value.chars().allMatch(c -> c == 0x21 || c >= 0x23 && c <= 0x2b
            || c >= 0x2d && c <= 0x3a || c >= 0x3c && c <= 0x5b || c >= 0x5d && c <= 0x7e);
  }

  @Override
  public String toString() {
    return "StoredCredentials[redacted]";
  }
}
