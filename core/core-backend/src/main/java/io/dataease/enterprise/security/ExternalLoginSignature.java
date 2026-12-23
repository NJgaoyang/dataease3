package io.dataease.enterprise.security;

import io.dataease.enterprise.security.ExternalLoginAttempt.Reason;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Stable, unambiguous UTF-8 wire format. The action and redirect are signed too. */
public final class ExternalLoginSignature {
    private ExternalLoginSignature() {}

    public static boolean verifySimpleUrl(String secret, String mobile, String timestamp,
                                          String signature, long now, long toleranceMs) {
        return simpleFailure(secret, mobile, timestamp, signature, now, toleranceMs) == null;
    }

    public static Reason simpleFailure(String secret, String mobile, String timestamp,
                                       String signature, long now, long toleranceMs) {
        var failure = validate(secret, mobile, timestamp, signature, now, toleranceMs);
        if (failure != null) return failure;
        return matches(secret, mobile + "\n" + timestamp, signature) ? null : Reason.SIGNATURE_MISMATCH;
    }

    public static boolean verify(String secret, String appId, String action, String mobile, String timestamp,
                                 String nonce, String redirect, String signature, long now, long toleranceMs) {
        return fullFailure(secret, appId, action, mobile, timestamp, nonce, redirect, signature, now, toleranceMs) == null;
    }

    public static Reason fullFailure(String secret, String appId, String action, String mobile, String timestamp,
                                     String nonce, String redirect, String signature, long now, long toleranceMs) {
        if (appId == null || !appId.matches("[A-Za-z0-9_.-]{1,64}")) return Reason.APP_ID_CONFIG_INVALID;
        if (!("token".equals(action) || "url".equals(action))) return Reason.ACTION_INVALID;
        if (nonce == null || !nonce.matches("[A-Za-z0-9_-]{16,128}")) return Reason.NONCE_FORMAT_INVALID;
        if (redirect == null || redirect.length() > 2048 || redirect.chars().anyMatch(Character::isISOControl)) {
            return Reason.REDIRECT_INVALID;
        }
        var failure = validate(secret, mobile, timestamp, signature, now, toleranceMs);
        if (failure != null) return failure;
        String canonical = String.join("\n", "v1", appId, action, mobile, timestamp, nonce, redirect);
        return matches(secret, canonical, signature) ? null : Reason.SIGNATURE_MISMATCH;
    }

    private static Reason validate(String secret, String mobile, String timestamp, String signature,
                                   long now, long toleranceMs) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) return Reason.SECRET_CONFIG_INVALID;
        if (mobile == null || !mobile.matches("\\+?[0-9]{7,20}")) return Reason.MOBILE_FORMAT_INVALID;
        if (timestamp == null || !timestamp.matches("[0-9]{13}")) return Reason.TIMESTAMP_FORMAT_INVALID;
        if (signature == null || !signature.matches("[0-9a-fA-F]{64}")) return Reason.SIGNATURE_FORMAT_INVALID;
        long time = Long.parseLong(timestamp);
        if (time < now - toleranceMs) return Reason.TIMESTAMP_EXPIRED;
        if (time > now + toleranceMs) return Reason.TIMESTAMP_IN_FUTURE;
        return null;
    }

    private static boolean matches(String secret,String canonical,String signature) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return MessageDigest.isEqual(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)),
                    HexFormat.of().parseHex(signature));
        } catch(java.security.GeneralSecurityException|IllegalArgumentException e){return false;}
    }
}
