package io.dataease.enterprise.security;

import io.dataease.exception.DEException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Only fixed labels, presence flags and numeric timing diagnostics may reach the SSO log. */
public record ExternalLoginAttempt(Flow flow, boolean appIdPresent, boolean noncePresent, boolean redirectPresent) {
    private static final Logger LOG = LoggerFactory.getLogger(ExternalLoginAttempt.class);
    public static final ExternalLoginAttempt EXCHANGE = new ExternalLoginAttempt(Flow.EXCHANGE, false, false, false);

    public enum Flow { URL_SIMPLE, URL_FULL, TOKEN_FULL, EXCHANGE }

    public enum Reason {
        SSO_DISABLED, APP_ID_CONFIG_INVALID, SECRET_CONFIG_INVALID, BASE_URL_INVALID,
        REQUEST_MISSING, APP_ID_MISSING, APP_ID_MISMATCH, ACTION_INVALID, MOBILE_FORMAT_INVALID,
        TIMESTAMP_FORMAT_INVALID, TIMESTAMP_EXPIRED, TIMESTAMP_IN_FUTURE, EXPIRED_AFTER_RESERVATION,
        NONCE_FORMAT_INVALID, REDIRECT_INVALID, SIGNATURE_FORMAT_INVALID, SIGNATURE_MISMATCH,
        SIGNATURE_REPLAY, NONCE_REPLAY,
        ACCOUNT_NOT_FOUND, ACCOUNT_MISMATCH, ACCOUNT_DISABLED, ACCOUNT_LOCKED, SYSTEM_ADMIN,
        DEFAULT_ORG_MISSING, ORG_MEMBERSHIP_MISSING, ORG_UNAVAILABLE, SECURITY_STATE_MISSING,
        PASSWORD_CHANGE_REQUIRED, ACCOUNT_MFA_ENABLED, GLOBAL_MFA_REQUIRED,
        TICKET_FORMAT_INVALID, TICKET_NOT_FOUND_OR_USED, TICKET_EXPIRED, TICKET_IDENTITY_CHANGED
    }

    public DEException deny(Reason reason) {
        log(reason, null, null);
        return ExternalLoginCredentials.denied();
    }

    public void log(Reason reason, Long ageMs, Long toleranceMs) {
        LOG.warn("SSO_DENIED flow={} reason={} requestId={} appIdPresent={} noncePresent={} redirectPresent={} ageMs={} toleranceMs={}",
                flow, reason, MDC.get("requestId"), appIdPresent, noncePresent, redirectPresent, ageMs, toleranceMs);
    }
}
