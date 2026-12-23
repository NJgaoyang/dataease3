package io.dataease.enterprise.security;

import io.dataease.enterprise.security.ExternalLoginAttempt.Reason;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

@Service
public class ExternalLoginCredentials {
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();
    public ExternalLoginCredentials(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Commit the reservation before looking up any user; even a rejected login cannot replay it. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void reserve(String appId,String nonce,long expiresAt) {
        reserveKey("n:"+hash(appId+"\n"+nonce),expiresAt);
    }

    /** Separate replay namespace; upper/lowercase hex must reserve the same credential. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void reserveSignature(String signature,long expiresAt) {
        reserveKey("s:"+hash(signature.toLowerCase(java.util.Locale.ROOT)),expiresAt);
    }

    private void reserveKey(String key,long expiresAt) {
        try {
            jdbc.update("INSERT INTO core_external_login_credential(id,expires_at) VALUES(?,?)",key,expiresAt);
        } catch (DuplicateKeyException replay) { throw denied(); }
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public String create(Long userId,Long orgId,String account,String redirect,long expiresAt) {
        byte[] bytes=new byte[32];
        random.nextBytes(bytes);
        String ticket=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO core_external_login_credential(id,user_id,org_id,account,redirect_path,expires_at) VALUES(?,?,?,?,?,?)",
                "t:"+hash(ticket),userId,orgId,account,redirect,expiresAt);
        return ticket;
    }

    public record Ticket(Long userId,Long orgId,String account,String redirect,long expiresAt) {}

    /** Serialize competing exchanges, then permanently consume before issuing a session. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Ticket consume(String ticket,long now) {
        if (ticket == null || !ticket.matches("[A-Za-z0-9_-]{43}")) {
            throw ExternalLoginAttempt.EXCHANGE.deny(Reason.TICKET_FORMAT_INVALID);
        }
        String id="t:"+hash(ticket);
        var rows=jdbc.query("SELECT user_id,org_id,account,redirect_path,expires_at FROM core_external_login_credential WHERE id=? FOR UPDATE",
                (r,i)->new Ticket(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getLong(5)),id);
        if (rows.size() != 1) throw ExternalLoginAttempt.EXCHANGE.deny(Reason.TICKET_NOT_FOUND_OR_USED);
        if (rows.getFirst().expiresAt() <= Math.max(now, System.currentTimeMillis())) {
            throw ExternalLoginAttempt.EXCHANGE.deny(Reason.TICKET_EXPIRED);
        }
        if (jdbc.update("DELETE FROM core_external_login_credential WHERE id=?", id) != 1) {
            throw ExternalLoginAttempt.EXCHANGE.deny(Reason.TICKET_NOT_FOUND_OR_USED);
        }
        return rows.getFirst();
    }

    @Scheduled(initialDelay=300000,fixedDelay=300000)
    @Transactional
    public void cleanup() {
        jdbc.update("DELETE FROM core_external_login_credential WHERE expires_at<=?",System.currentTimeMillis());
    }

    public static DEException denied() {
        return DEException.of(ErrorCategory.UNAUTHENTICATED,"i18n_user_not_logged_in");
    }
}
