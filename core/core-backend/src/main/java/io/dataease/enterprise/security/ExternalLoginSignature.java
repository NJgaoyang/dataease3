package io.dataease.enterprise.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Stable, unambiguous UTF-8 wire format. The action and redirect are signed too. */
public final class ExternalLoginSignature {
    private ExternalLoginSignature() {}

    public static boolean verifySimpleUrl(String secret,String mobile,String timestamp,
                                          String signature,long now,long toleranceMs) {
        if(secret==null||secret.getBytes(StandardCharsets.UTF_8).length<32
                ||mobile==null||!mobile.matches("\\+?[0-9]{7,20}")
                ||timestamp==null||!timestamp.matches("[0-9]{13}")
                ||signature==null||!signature.matches("[0-9a-fA-F]{64}"))return false;
        long time=Long.parseLong(timestamp);
        if(time<now-toleranceMs||time>now+toleranceMs)return false;
        return matches(secret,mobile+"\n"+timestamp,signature);
    }
    public static boolean verify(String secret,String appId,String action,String mobile,String timestamp,
                                 String nonce,String redirect,String signature,long now,long toleranceMs) {
        if(secret==null||secret.getBytes(StandardCharsets.UTF_8).length<32
                || appId==null||!appId.matches("[A-Za-z0-9_.-]{1,64}")
                || !("token".equals(action)||"url".equals(action))
                || mobile==null||!mobile.matches("\\+?[0-9]{7,20}")
                || timestamp==null||!timestamp.matches("[0-9]{13}")
                || nonce==null||!nonce.matches("[A-Za-z0-9_-]{16,128}")
                || redirect==null||redirect.length()>2048||redirect.chars().anyMatch(Character::isISOControl)
                || signature==null||!signature.matches("[0-9a-fA-F]{64}"))return false;
        long time=Long.parseLong(timestamp);
        if(time<now-toleranceMs||time>now+toleranceMs)return false;
        return matches(secret,String.join("\n","v1",appId,action,mobile,timestamp,nonce,redirect),signature);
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
