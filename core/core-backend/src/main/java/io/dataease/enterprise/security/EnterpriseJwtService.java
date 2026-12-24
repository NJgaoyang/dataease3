package io.dataease.enterprise.security;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.JWTVerifier;
import io.dataease.enterprise.domain.UserSessionEntity;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.service.SecuritySettingService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Date;
import java.util.UUID;

@Service
public class EnterpriseJwtService {
    private final UserSessionRepository sessions;
    private final Algorithm algorithm;
    private final JWTVerifier verifier;
    private final SecuritySettingService settings;
    private final long ttlMillis;

    public EnterpriseJwtService(UserSessionRepository sessions, SecuritySettingService settings,
                                @Value("${dataease.security.jwt-secret:}") String secret,
                                @Value("${dataease.security.session-ttl-ms:28800000}") long ttlMillis) {
        if (secret == null || secret.length() < 64) {
            throw new IllegalStateException("dataease.security.jwt-secret must contain at least 64 characters");
        }
        this.sessions = sessions;
        this.settings = settings;
        this.algorithm = Algorithm.HMAC512(secret);
        this.verifier = JWT.require(algorithm).withIssuer("dataease").build();
        this.ttlMillis = Math.max(300_000L, ttlMillis);
    }

    @Transactional
    public IssuedToken issue(Long userId, Long orgId, boolean mfaVerified, String ip, String userAgent) {
        return issue(userId,orgId,mfaVerified,ip,userAgent,Long.MAX_VALUE);
    }

    @Transactional
    public IssuedToken issue(Long userId, Long orgId, boolean mfaVerified, String ip, String userAgent, long notAfter) {
        return issue(userId, orgId, mfaVerified, ip, userAgent, notAfter, null, false);
    }

    @Transactional
    public IssuedToken issueMobile(Long userId, Long orgId, boolean mfaVerified, String ip, String userAgent,
                                   long notAfter) {
        return issue(userId, orgId, mfaVerified, ip, userAgent, notAfter, null, true);
    }

    private IssuedToken issue(Long userId, Long orgId, boolean mfaVerified, String ip, String userAgent,
                              long notAfter, String family, boolean mobile) {
        long now = System.currentTimeMillis();
        long effectiveTtl = Math.max(300_000L, settings.longValue("security.session.ttlMillis", ttlMillis));
        long expiresAt = Math.min(now+effectiveTtl,notAfter);
        if(expiresAt<=now)throw new IllegalArgumentException("Session deadline expired");
        String sid = UUID.randomUUID().toString();
        UserSessionEntity session = new UserSessionEntity();
        session.setId(sid);
        session.setSessionFamily(family == null ? sid : family);
        session.setUserId(userId);
        session.setOrganizationId(orgId);
        session.setCreatedAt(now);
        session.setExpiresAt(expiresAt);
        session.setRemoteIp(ip);
        session.setUserAgent(userAgent == null ? null : userAgent.substring(0, Math.min(userAgent.length(), 512)));
        sessions.save(session);
        String token = JWT.create().withIssuer("dataease").withJWTId(sid)
                .withClaim("uid", userId).withClaim("oid", orgId).withClaim("mfa", mfaVerified).withClaim("mobile", mobile)
                .withIssuedAt(Date.from(Instant.ofEpochMilli(now)))
                .withExpiresAt(Date.from(Instant.ofEpochMilli(expiresAt))).sign(algorithm);
        return new IssuedToken(token, sid, expiresAt);
    }

    /** Cryptographic validation only; never grants access. QueryIdentityReader
     * must subsequently check the committed session and account in one SQL. */
    Claims signedClaims(String token) {
        var signed=verifier.verify(token);
        Long uid=signed.getClaim("uid").asLong(),oid=signed.getClaim("oid").asLong();
        if(uid==null||oid==null||signed.getId()==null||signed.getExpiresAt()==null)
            throw new SecurityException("invalid signed identity");
        return new Claims(uid,oid,signed.getId(),signed.getExpiresAt().getTime(),
                Boolean.TRUE.equals(signed.getClaim("mfa").asBoolean()), Boolean.TRUE.equals(signed.getClaim("mobile").asBoolean()));
    }

    public Claims verify(String token) {
        var jwt = verifier.verify(token);
        UserSessionEntity session = sessions.findById(jwt.getId()).orElseThrow(SecurityException::new);
        long now = System.currentTimeMillis();
        if (session.getRevokedAt() != null || session.getExpiresAt() <= now) throw new SecurityException("session expired");
        Long uid = jwt.getClaim("uid").asLong();
        Long oid = jwt.getClaim("oid").asLong();
        Boolean mfa = jwt.getClaim("mfa").asBoolean();
        if (uid == null || oid == null || !uid.equals(session.getUserId()) || !oid.equals(session.getOrganizationId())) {
            throw new SecurityException("session identity mismatch");
        }
        return new Claims(uid, oid, jwt.getId(), session.getExpiresAt(), Boolean.TRUE.equals(mfa),
                Boolean.TRUE.equals(jwt.getClaim("mobile").asBoolean()));
    }

    @Transactional
    public void revoke(String sessionId) {
        if (sessionId == null) return;
        sessions.revokeActive(sessionId,System.currentTimeMillis());
    }

    @Transactional
    public void revokeUser(Long userId) {
        if(userId==null)return;
        sessions.revokeAllActive(userId,System.currentTimeMillis());
    }

    @Transactional
    public void revokeOrganization(Long userId, Long organizationId) {
        if(userId==null||organizationId==null)throw new IllegalArgumentException("Invalid session scope");
        sessions.revokeOrganization(userId,organizationId,System.currentTimeMillis());
    }

    /** Atomically consume the original session; competing refreshes cannot mint two successors. */
    @Transactional
    public IssuedToken rotate(EnterpriseIdentityContext.Identity identity,String ip,String userAgent) {
        return rotateToOrganization(identity,identity==null?null:identity.organizationId(),ip,userAgent);
    }

    /** Caller must validate target organization membership while holding the user lock. */
    @Transactional
    public IssuedToken rotateToOrganization(EnterpriseIdentityContext.Identity identity,Long targetOrg,String ip,String userAgent){
        if(identity==null||!identity.mfaVerified()||identity.sessionId()==null
                ||identity.userId()==null||identity.organizationId()==null||targetOrg==null
                ||sessions.consumeActive(identity.sessionId(),identity.userId(),identity.organizationId(),System.currentTimeMillis())!=1)
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.UNAUTHENTICATED,"i18n_user_not_logged_in");
        // A refresh retains the authenticated login lineage, but changing organization starts a new one.
        String family = null;
        if (java.util.Objects.equals(identity.organizationId(), targetOrg)) {
            family = sessions.findById(identity.sessionId())
                    .map(s -> s.getSessionFamily() == null ? s.getId() : s.getSessionFamily())
                    .orElse(identity.sessionId());
        }
        return issue(identity.userId(),targetOrg,true,ip,userAgent,Long.MAX_VALUE,family,identity.mobile());
    }

    /** Consume the pending login session only after successful MFA verification. */
    @Transactional
    public IssuedToken completeMfa(EnterpriseIdentityContext.Identity identity,String ip,String userAgent){
        if(identity==null||identity.mfaVerified()||identity.sessionId()==null
                ||identity.userId()==null||identity.organizationId()==null
                ||sessions.consumeActive(identity.sessionId(),identity.userId(),identity.organizationId(),System.currentTimeMillis())!=1)
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.UNAUTHENTICATED,"i18n_user_not_logged_in");
        return issue(identity.userId(),identity.organizationId(),true,ip,userAgent,Long.MAX_VALUE,null,identity.mobile());
    }

    public record IssuedToken(String token, String sessionId, long expiresAt) { }
    public record Claims(Long userId, Long organizationId, String sessionId, long expiresAt, boolean mfaVerified, boolean mobile) {
        public Claims(Long userId, Long organizationId, String sessionId, long expiresAt, boolean mfaVerified) {
            this(userId, organizationId, sessionId, expiresAt, mfaVerified, false);
        }
    }
}
