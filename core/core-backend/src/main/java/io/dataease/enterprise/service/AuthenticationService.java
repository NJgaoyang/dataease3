package io.dataease.enterprise.service;

import io.dataease.api.permissions.login.dto.MfaLoginDTO;
import io.dataease.api.permissions.login.vo.MfaQrVO;
import io.dataease.api.permissions.user.dto.ModifyPwdRequest;
import io.dataease.auth.vo.InvalidPwdVO;
import io.dataease.auth.vo.MfaItem;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.result.ResultCode;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Objects;

@Service
public class AuthenticationService {
    @jakarta.annotation.Resource
    private DataPolicyRevision dataPolicyRevision;
    private final UserRepository users;
    private final UserSecurityRepository userSecurity;
    private final MfaChallengeRepository challenges;
    private final EnterpriseAccessService access;
    private final EnterpriseJwtService jwt;
    private final EnterpriseTotpService totp;
    private final SecretProtector protector;
    private final PasswordEncoder passwords;
    private final PasswordPolicy passwordPolicy;
    private final SecuritySettingService settings;
    private final int maxFailures;
    private final long lockMillis;

    public AuthenticationService(UserRepository users, UserSecurityRepository userSecurity,
                                 MfaChallengeRepository challenges, EnterpriseAccessService access,
                                 EnterpriseJwtService jwt, EnterpriseTotpService totp,
                                 SecretProtector protector, PasswordEncoder passwords,
                                 PasswordPolicy passwordPolicy, SecuritySettingService settings,
                                 @Value("${dataease.security.login.max-failures:5}") int maxFailures,
                                 @Value("${dataease.security.login.lock-millis:900000}") long lockMillis) {
        this.users = users;
        this.userSecurity = userSecurity;
        this.challenges = challenges;
        this.access = access;
        this.jwt = jwt;
        this.totp = totp;
        this.protector = protector;
        this.passwords = passwords;
        this.passwordPolicy = passwordPolicy;
        this.settings = settings;
        this.maxFailures = Math.max(3, maxFailures);
        this.lockMillis = Math.max(60_000L, lockMillis);
    }

    @Transactional(noRollbackFor = FailedPasswordException.class)
    public LoginResult login(String account, String password) {
        if (StringUtils.isBlank(account) || password == null) throw loginError();
        UserEntity user = users.findByAccountForUpdate(account.trim()).orElseThrow(this::loginError);
        long now = System.currentTimeMillis();
        if (!user.isEnabled()) throw new DEException(ResultCode.USER_ACCOUNT_FORBIDDEN.code(), "账号已禁用");
        if (user.isLocked() && user.getLockedUntil() != null && user.getLockedUntil() > now) {
            throw new DEException(ResultCode.USER_LOGIN_ERROR.code(), "账号已临时锁定");
        }
        if (user.isLocked()) {
            user.setLocked(false);
            user.setLockedUntil(null);
            user.setFailedAttempts(0);
        }
        if (!passwords.matches(password, user.getPasswordHash())) {
            int failures = user.getFailedAttempts() + 1;
            user.setFailedAttempts(failures);
            int effectiveMaxFailures = Math.max(3, settings.intValue("security.login.maxFailures", maxFailures));
            long effectiveLockMillis = Math.max(60_000L, settings.longValue("security.login.lockMillis", lockMillis));
            if (failures >= effectiveMaxFailures) {
                user.setLocked(true);
                user.setLockedUntil(now + effectiveLockMillis);
                // Locked accounts must not regain pre-lock sessions when the lock expires.
                challenges.deleteByUserId(user.getId());
                jwt.revokeUser(user.getId());
            }
            user.setUpdatedAt(now);
            users.saveAndFlush(user);
            throw new FailedPasswordException(loginError());
        }

        UserSecurityEntity state = security(user.getId());
        if(!TemporaryCredential.mayLogin(state,now))throw loginError();
        user.setFailedAttempts(0);
        user.setLocked(false);
        user.setLockedUntil(null);
        user.setUpdatedAt(now);
        users.save(user);

        boolean mfaReady = state.isMfaEnabled() && StringUtils.isNotBlank(state.getMfaSecret());
        boolean mfaRequired = settings.boolValue("security.mfa.required", false) || state.isMfaEnabled();
        long deadline=TemporaryCredential.rotationDeadline(state,now);
        // A forced-rotation token is not an ordinary MFA-verified session.
        EnterpriseJwtService.IssuedToken issued;
        if (MobileReportAccess.mobileRequest(request())) {
            issued = jwt.issueMobile(user.getId(), user.getDefaultOrgId(), !state.isMustChangePassword() && !mfaRequired,
                    ip(), userAgent(), state.isMustChangePassword() ? deadline : Long.MAX_VALUE);
        } else {
            issued = state.isMustChangePassword()
                    ? jwt.issue(user.getId(),user.getDefaultOrgId(),false,ip(),userAgent(),deadline)
                    : jwt.issue(user.getId(),user.getDefaultOrgId(),!mfaRequired,ip(),userAgent());
        }

        TemporaryCredential.consume(state,issued.sessionId(),now);
        if(state.isMustChangePassword())userSecurity.save(state);

        MfaItem mfa = null;
        if (mfaRequired && !state.isMustChangePassword()) {
            MfaChallengeEntity challenge = new MfaChallengeEntity();
            // Reuse the pending session identifier as the challenge key. The signed
            // pending JWT and challenge must belong to the same login attempt.
            challenge.setId(issued.sessionId());
            challenge.setUserId(user.getId());
            challenge.setExpiresAt(Math.min(issued.expiresAt(),now + 5 * 60_000L));
            challenges.save(challenge);

            mfa = new MfaItem();
            mfa.setEnabled(true);
            mfa.setReady(mfaReady);
            mfa.setChallenge(challenge.getId());
            mfa.setUid(user.getId());
        }
        return new LoginResult(issued, mfa, invalidPassword(user.getId(), state));
    }

    @Transactional(noRollbackFor = FailedMfaException.class)
    public LoginResult completeMfa(MfaLoginDTO request) {
        if (request == null || request.getId() == null || StringUtils.isBlank(request.getChallenge())) {
            throw forbidden("MFA请求无效");
        }
        EnterpriseIdentityContext.Identity identity = EnterpriseIdentityContext.require();
        if (!matchesPendingChallenge(identity,request.getId(),request.getChallenge())) {
            throw forbidden("MFA登录身份不匹配");
        }
        // Use the same lock order as password reset and account deletion.
        dataPolicyRevision.lockCurrent();
        UserEntity user=users.findByIdForUpdate(identity.userId()).orElseThrow(access::forbidden);
        access.requireLiveIdentity(identity);
        if(!user.isEnabled()||user.isLocked()||security(user.getId()).isMustChangePassword())throw access.forbidden();
        MfaChallengeEntity challenge = challenges.findForUpdate(request.getChallenge())
                .filter(c -> Objects.equals(c.getUserId(), request.getId()))
                .filter(c -> c.getUsedAt() == null && c.getExpiresAt() > System.currentTimeMillis())
                .orElseThrow(() -> forbidden("MFA挑战已过期"));
        UserSecurityEntity state = security(user.getId());
        String secret = protector.reveal(state.getMfaSecret());
        long now=System.currentTimeMillis();
        int limit=Math.max(3,settings.intValue("security.mfa.maxFailures",5));
        long window=Math.max(60_000L,settings.longValue("security.login.lockMillis",lockMillis));
        if (state.getMfaFailureWindow()<=0 || now-state.getMfaFailureWindow()>=window) {
            state.setMfaFailureWindow(now);
            state.setMfaFailedAttempts(0);
        }
        if (StringUtils.isBlank(secret) || !totp.verify(secret, request.getCode())) {
            challenge.setFailedAttempts(challenge.getFailedAttempts()+1);
            state.setMfaFailedAttempts(state.getMfaFailedAttempts()+1);
            if (challenge.getFailedAttempts()>=limit) {
                challenge.setUsedAt(now);
                jwt.revoke(identity.sessionId());
            }
            if (state.getMfaFailedAttempts()>=limit) {
                user.setLocked(true);
                user.setLockedUntil(now+window);
                user.setUpdatedAt(now);
                users.save(user);
                jwt.revokeUser(user.getId());
            }
            challenges.saveAndFlush(challenge);
            userSecurity.saveAndFlush(state);
            throw new FailedMfaException("MFA验证码错误或尝试次数已达上限");
        }
        state.setMfaFailedAttempts(0);
        state.setMfaFailureWindow(0);
        userSecurity.save(state);
        if (!state.isMfaEnabled()) {
            if (!settings.boolValue("security.mfa.required", false)) throw forbidden("MFA未启用");
            state.setMfaEnabled(true);
            userSecurity.save(state);
        }

        challenge.setUsedAt(System.currentTimeMillis());
        challenges.save(challenge);
        EnterpriseJwtService.IssuedToken issued = jwt.completeMfa(identity,ip(),userAgent());
        return new LoginResult(issued, null, invalidPassword(user.getId(), state));
    }

    @Transactional
    public EnterpriseJwtService.IssuedToken refresh() {
        EnterpriseIdentityContext.Identity identity = EnterpriseIdentityContext.require();
        if (!identity.mfaVerified()) throw forbidden("MFA尚未完成");
        // Acquire policy lock before the user row, just like membership and
        // password mutations. No global revision change for ordinary refresh.
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(identity);
        UserEntity user=users.findByIdForUpdate(identity.userId()).orElseThrow(access::forbidden);
        if(!user.isEnabled()||user.isLocked()||security(user.getId()).isMustChangePassword()
                ||(!access.isSystemAdmin(user.getId())&&!access.hasOrganization(user.getId(),identity.organizationId())))
            throw access.forbidden();
        return jwt.rotate(identity,ip(),userAgent());
    }

    @Transactional
    public EnterpriseJwtService.IssuedToken switchOrganization(Long orgId){
        var identity=EnterpriseIdentityContext.require();
        if(orgId==null||!identity.mfaVerified())throw access.forbidden();
        // Serialize with organization membership mutations, then check the
        // existing session and user state before consuming the session once.
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(identity);
        var user=users.findByIdForUpdate(identity.userId()).orElseThrow(access::forbidden);
        if(!user.isEnabled()||user.isLocked()||security(user.getId()).isMustChangePassword())throw access.forbidden();
        access.requireOrganization(orgId);
        if(!identity.systemAdmin()&&!access.hasOrganization(user.getId(),orgId))throw access.forbidden();
        return jwt.rotateToOrganization(identity,orgId,ip(),userAgent());
    }

    public void logout() {
        EnterpriseIdentityContext.Identity identity = EnterpriseIdentityContext.get();
        if (identity != null) jwt.revoke(identity.sessionId());
    }

    public boolean mustChangePassword(Long userId) {
        return security(userId).isMustChangePassword();
    }

    @Transactional
    public void modifyInvalidPassword(ModifyPwdRequest request) {
        if (request == null) throw new IllegalArgumentException("密码请求不能为空");
        dataPolicyRevision.bump();
        dataPolicyRevision.lockCurrent();
        Long currentUser = EnterpriseIdentityContext.require().userId();
        if (request.getUid() != null && !Objects.equals(currentUser, request.getUid())) throw access.forbidden();
        UserEntity user = users.findByIdForUpdate(currentUser).orElseThrow(access::forbidden);
        access.requireLiveIdentity(EnterpriseIdentityContext.require());
        if(!user.isEnabled()||user.isLocked())throw access.forbidden();
        UserSecurityEntity state = security(user.getId());
        if(!TemporaryCredential.mayRotate(state,EnterpriseIdentityContext.require().sessionId(),System.currentTimeMillis()))
            throw access.forbidden();
        if (!passwords.matches(request.getPwd(), user.getPasswordHash())) throw access.forbidden();
        passwordPolicy.validate(request.getNewPwd());
        if (passwords.matches(request.getNewPwd(), user.getPasswordHash())) throw new IllegalArgumentException("新密码不能与旧密码相同");
        user.setPasswordHash(passwords.encode(request.getNewPwd()));
        user.setUpdatedAt(System.currentTimeMillis());
        users.save(user);
        state.setMustChangePassword(false);
        TemporaryCredential.clear(state);
        state.setPasswordChangedAt(System.currentTimeMillis());
        userSecurity.save(state);
        challenges.deleteByUserId(user.getId());
        jwt.revokeUser(user.getId());
    }

    @Transactional
    public MfaQrVO currentMfaQr() {
        Long userId = EnterpriseIdentityContext.require().userId();
        UserEntity user = users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        access.requireFreshActor(EnterpriseIdentityContext.require());
        UserSecurityEntity state = security(userId);
        if(state.isMfaEnabled())throw forbidden("MFA已绑定，不允许重新读取密钥");
        String secret = protector.reveal(state.getMfaSecret());
        if (StringUtils.isBlank(secret)) {
            secret = totp.newSecret();
            state.setMfaSecret(protector.protect(secret));
            state.setMfaEnabled(false);
            userSecurity.save(state);
        }
        return totp.qr(user.getAccount(), secret);
    }

    @Transactional
    public MfaQrVO loginMfaQr(Long userId, String challengeId) {
        EnterpriseIdentityContext.Identity identity = EnterpriseIdentityContext.require();
        if (!matchesPendingChallenge(identity,userId,challengeId)) {
            throw forbidden("MFA登录身份不匹配");
        }
        UserEntity user = users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        access.requireLiveIdentity(identity);
        requireChallenge(challengeId,userId);
        UserSecurityEntity state = security(userId);
        if(state.isMfaEnabled()||state.isMustChangePassword())throw forbidden("MFA密钥不可重新读取");
        String secret = protector.reveal(state.getMfaSecret());
        if (StringUtils.isBlank(secret)) {
            secret = totp.newSecret();
            state.setMfaSecret(protector.protect(secret));
            state.setMfaEnabled(false);
            userSecurity.save(state);
        }
        return totp.qr(user.getAccount(), secret);
    }

    @Transactional
    public void bindMfa(MfaLoginDTO request) {
        Long userId = EnterpriseIdentityContext.require().userId();
        users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        access.requireFreshActor(EnterpriseIdentityContext.require());
        UserSecurityEntity state = security(userId);
        String secret = protector.reveal(state.getMfaSecret());
        if (StringUtils.isBlank(secret) || request == null || !totp.verify(secret, request.getCode())) {
            throw forbidden("MFA验证码错误");
        }
        state.setMfaEnabled(true);
        userSecurity.save(state);
        challenges.deleteByUserId(userId);
        jwt.revokeUser(userId);
    }

    public boolean mfaBound() {
        UserSecurityEntity state = security(EnterpriseIdentityContext.require().userId());
        return state.isMfaEnabled() && StringUtils.isNotBlank(state.getMfaSecret());
    }

    @Transactional
    public String unbindMfa(String code) {
        if (settings.boolValue("security.mfa.required", false)) {
            throw forbidden("系统已强制启用MFA，不能自行解绑");
        }
        Long userId = EnterpriseIdentityContext.require().userId();
        users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        access.requireFreshActor(EnterpriseIdentityContext.require());
        UserSecurityEntity state = security(userId);
        String secret = protector.reveal(state.getMfaSecret());
        if (!state.isMfaEnabled() || !totp.verify(secret, code)) throw forbidden("MFA验证码错误");
        state.setMfaEnabled(false);
        state.setMfaSecret(null);
        userSecurity.save(state);
        challenges.deleteByUserId(userId);
        jwt.revokeUser(userId);
        return "success";
    }

    @Transactional
    public void resetMfa(Long userId) {
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        access.requireSystemAdmin();
        users.findByIdForUpdate(userId).orElseThrow(access::forbidden);
        UserSecurityEntity state = security(userId);
        state.setMfaEnabled(false);
        state.setMfaSecret(null);
        userSecurity.save(state);
        challenges.deleteByUserId(userId);
        jwt.revokeUser(userId);
    }

    private UserSecurityEntity security(Long userId) {
        return userSecurity.findById(userId).orElseGet(() -> {
            UserSecurityEntity state = new UserSecurityEntity();
            state.setUserId(userId);
            state.setMustChangePassword(false);
            return userSecurity.save(state);
        });
    }

    private InvalidPwdVO invalidPassword(Long userId, UserSecurityEntity state) {
        if (!state.isMustChangePassword()) return null;
        InvalidPwdVO result = new InvalidPwdVO();
        result.setUid(userId);
        result.setInvalid(true);
        return result;
    }

    static boolean matchesPendingChallenge(EnterpriseIdentityContext.Identity identity,Long userId,String challengeId){
        return identity!=null&&!identity.mfaVerified()&&userId!=null
                &&Objects.equals(identity.userId(),userId)
                &&StringUtils.isNotBlank(challengeId)&&Objects.equals(identity.sessionId(),challengeId);
    }

    private MfaChallengeEntity requireChallenge(String id, Long userId) {
        if (StringUtils.isBlank(id)) throw forbidden("MFA挑战不存在");
        return challenges.findById(id)
                .filter(c -> Objects.equals(c.getUserId(), userId))
                .filter(c -> c.getUsedAt() == null && c.getExpiresAt() > System.currentTimeMillis())
                .orElseThrow(() -> forbidden("MFA挑战已过期"));
    }

    private HttpServletRequest request() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
    }
    private String ip() { HttpServletRequest request = request(); return request == null ? null : request.getRemoteAddr(); }
    private String userAgent() { HttpServletRequest request = request(); return request == null ? null : request.getHeader("User-Agent"); }

    /** Only the expected bad-password outcome commits the locked account update. */
    private static final class FailedPasswordException extends DEException {
        private FailedPasswordException(DEException source) {
            super(source.getCode(), source.getMsg());
            setCategory(source.getCategory());
            setMessageKey(source.getMessageKey());
            setArgs(source.getArgs());
        }
    }

    /** Persist failed attempts even when the HTTP request is rejected. */
    private static final class FailedMfaException extends DEException {
        private FailedMfaException(String message) {
            super(ResultCode.PERMISSION_NO_ACCESS.code(),message);
        }
    }

    private DEException loginError() { return DEException.of(ErrorCategory.UNAUTHENTICATED, "i18n_login_name_pwd_err"); }
    private DEException forbidden(String message) { return new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), message); }

    public record LoginResult(EnterpriseJwtService.IssuedToken token, MfaItem mfa, InvalidPwdVO invalidPassword) { }
}
