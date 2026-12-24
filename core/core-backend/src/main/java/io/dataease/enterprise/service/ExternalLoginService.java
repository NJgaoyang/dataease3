package io.dataease.enterprise.service;

import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.security.ExternalLoginAttempt.Flow;
import io.dataease.enterprise.security.ExternalLoginAttempt.Reason;
import io.dataease.exception.DEException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.Objects;

@Service
public class ExternalLoginService {
    private static final long SIMPLE_URL_TOLERANCE_MS=60_000;
    private static final String SIMPLE_URL_REDIRECT="/index?miniProgram=1";
    private final UserRepository users;
    private final UserSecurityRepository security;
    private final EnterpriseAccessService access;
    private final SecuritySettingService settings;
    private final EnterpriseJwtService jwt;
    private final DataPolicyRevision revision;
    private final ExternalLoginCredentials credentials;
    private final boolean enabled;
    private final String appId,secret,baseUrl;
    private final long toleranceMs,ticketMs;

    public ExternalLoginService(UserRepository users,UserSecurityRepository security,EnterpriseAccessService access,
                                SecuritySettingService settings,EnterpriseJwtService jwt,DataPolicyRevision revision,
                                ExternalLoginCredentials credentials,
                                @Value("${dataease.sso.enabled:false}") boolean enabled,
                                @Value("${dataease.sso.app-id:external-system}") String appId,
                                @Value("${dataease.sso.secret:}") String secret,
                                @Value("${dataease.sso.web-base-url:}") String baseUrl,
                                @Value("${dataease.sso.timestamp-tolerance-seconds:300}") long tolerance,
                                @Value("${dataease.sso.ticket-expire-seconds:60}") long ticketSeconds) {
        this.users=users;this.security=security;this.access=access;this.settings=settings;this.jwt=jwt;
        this.revision=revision;this.credentials=credentials;this.enabled=enabled;this.appId=appId;this.secret=secret;
        this.baseUrl=baseUrl;this.toleranceMs=Math.max(30,Math.min(300,tolerance))*1000;
        this.ticketMs=Math.max(10,Math.min(120,ticketSeconds))*1000;
    }

    public boolean isAvailable() {
        return configurationFailure() == null;
    }

    private Reason configurationFailure() {
        if (!enabled) return Reason.SSO_DISABLED;
        if (appId == null || !appId.matches("[A-Za-z0-9_.-]{1,64}")) return Reason.APP_ID_CONFIG_INVALID;
        if (secret == null || secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            return Reason.SECRET_CONFIG_INVALID;
        }
        return null;
    }

    public record SignedRequest(String mobile,String timestamp,String nonce,String sign,String redirectUrl) {}
    public record TokenResult(String token,long exp,long expiresIn) {}
    public record UrlResult(String url,long expiresIn) {}
    public record ExchangeResult(String token,long exp,long expiresIn,String redirectUrl) {}

    private ExternalLoginAttempt verify(String caller, String action, SignedRequest request) {
        long now = System.currentTimeMillis();
        // Only /url accepts the three-field protocol. Mixed requests must use the full signature.
        boolean simple = "url".equals(action) && request != null && caller == null
                && request.nonce() == null && request.redirectUrl() == null;
        Flow flow = simple ? Flow.URL_SIMPLE : "url".equals(action) ? Flow.URL_FULL : Flow.TOKEN_FULL;
        var attempt = new ExternalLoginAttempt(flow, caller != null, request != null && request.nonce() != null,
                request != null && request.redirectUrl() != null);
        Reason config = configurationFailure();
        if (config != null) throw attempt.deny(config);
        if (request == null) throw attempt.deny(Reason.REQUEST_MISSING);
        if (!simple && caller == null) throw attempt.deny(Reason.APP_ID_MISSING);
        if (!simple && !appId.equals(caller)) throw attempt.deny(Reason.APP_ID_MISMATCH);

        long window = simple ? SIMPLE_URL_TOLERANCE_MS : toleranceMs;
        Reason failure = simple
                ? ExternalLoginSignature.simpleFailure(secret, request.mobile(), request.timestamp(), request.sign(), now, window)
                : ExternalLoginSignature.fullFailure(secret, appId, action, request.mobile(), request.timestamp(),
                        request.nonce(), Objects.toString(request.redirectUrl(), ""), request.sign(), now, window);
        if (failure != null) {
            Long age = failure == Reason.TIMESTAMP_EXPIRED || failure == Reason.TIMESTAMP_IN_FUTURE
                    ? now - Long.parseLong(request.timestamp()) : null;
            attempt.log(failure, age, window);
            throw ExternalLoginCredentials.denied();
        }
        long signedAt = Long.parseLong(request.timestamp());
        long deadline = signedAt + window + 1;
        try {
            if (simple) credentials.reserveSignature(request.sign(), deadline);
            else credentials.reserve(appId, request.nonce(), deadline);
        } catch (DEException replay) {
            attempt.log(simple ? Reason.SIGNATURE_REPLAY : Reason.NONCE_REPLAY, null, window);
            throw replay;
        }
        long reservedAt = System.currentTimeMillis();
        if (reservedAt >= deadline) {
            attempt.log(Reason.EXPIRED_AFTER_RESERVATION, reservedAt - signedAt, window);
            throw ExternalLoginCredentials.denied();
        }
        return attempt;
    }

    private UserEntity eligible(String account, ExternalLoginAttempt attempt) {
        revision.lockCurrent();
        var user = users.findByAccountForUpdate(account).orElseThrow(() -> attempt.deny(Reason.ACCOUNT_NOT_FOUND));
        if (!account.equals(user.getAccount())) throw attempt.deny(Reason.ACCOUNT_MISMATCH);
        if (!user.isEnabled()) throw attempt.deny(Reason.ACCOUNT_DISABLED);
        if (user.isLocked()) throw attempt.deny(Reason.ACCOUNT_LOCKED);
        if (user.getDefaultOrgId() == null) throw attempt.deny(Reason.DEFAULT_ORG_MISSING);
        if (access.isSystemAdmin(user.getId())) throw attempt.deny(Reason.SYSTEM_ADMIN);
        if (!access.hasOrganization(user.getId(), user.getDefaultOrgId())) {
            throw attempt.deny(Reason.ORG_MEMBERSHIP_MISSING);
        }
        try {
            access.requireOrganization(user.getDefaultOrgId());
        } catch (DEException unavailable) {
            attempt.log(Reason.ORG_UNAVAILABLE, null, null);
            throw unavailable;
        }
        // External authentication must not bypass forced password rotation or local MFA.
        var state = security.findById(user.getId()).orElseThrow(() -> attempt.deny(Reason.SECURITY_STATE_MISSING));
        if (state.isMustChangePassword()) throw attempt.deny(Reason.PASSWORD_CHANGE_REQUIRED);
        if (state.isMfaEnabled()) throw attempt.deny(Reason.ACCOUNT_MFA_ENABLED);
        if (settings.boolValue("security.mfa.required", false)) throw attempt.deny(Reason.GLOBAL_MFA_REQUIRED);
        return user;
    }

    private TokenResult issue(UserEntity user,HttpServletRequest request, String redirect) {
        var token = MobileReportAccess.mobileRedirect(redirect) || MobileReportAccess.mobileRequest(request)
                ? jwt.issueMobile(user.getId(), user.getDefaultOrgId(), true, request.getRemoteAddr(),
                        request.getHeader("User-Agent"), Long.MAX_VALUE)
                : jwt.issue(user.getId(),user.getDefaultOrgId(),true,request.getRemoteAddr(),request.getHeader("User-Agent"));
        audit(user,token.sessionId(),request);
        return new TokenResult(token.token(),token.expiresAt(),Math.max(0,(token.expiresAt()-System.currentTimeMillis())/1000));
    }

    private void audit(UserEntity user,String session,HttpServletRequest request) {
        request.setAttribute("dataease.audit.identity",new EnterpriseIdentityContext.Identity(
                user.getId(),user.getDefaultOrgId(),false,access.isOrganizationAdmin(user.getId(),user.getDefaultOrgId()),session,true));
    }

    @Transactional
    public TokenResult token(String caller,SignedRequest request,HttpServletRequest http) {
        var attempt = verify(caller, "token", request);
        if (request.redirectUrl() != null && !request.redirectUrl().isEmpty()) {
            throw attempt.deny(Reason.REDIRECT_INVALID);
        }
        return issue(eligible(request.mobile(), attempt), http, null);
    }

    @Transactional
    public UrlResult url(String caller, SignedRequest request, HttpServletRequest http) {
        var attempt = verify(caller, "url", request);
        String redirect;
        try {
            redirect = attempt.flow() == Flow.URL_SIMPLE ? SIMPLE_URL_REDIRECT : safeRedirect(request.redirectUrl());
        } catch (DEException invalid) {
            attempt.log(Reason.REDIRECT_INVALID, null, null);
            throw invalid;
        }
        String base;
        try {
            base = validatedBase(baseUrl);
        } catch (DEException invalid) {
            attempt.log(Reason.BASE_URL_INVALID, null, null);
            throw invalid;
        }
        var user = eligible(request.mobile(), attempt);
        String ticket=credentials.create(user.getId(),user.getDefaultOrgId(),user.getAccount(),redirect,System.currentTimeMillis()+ticketMs);
        audit(user,null,http);
        return new UrlResult(base+"/#/authorization?ticket="+ticket,ticketMs/1000);
    }

    @Transactional
    public ExchangeResult exchange(String ticket,HttpServletRequest http) {
        var attempt = ExternalLoginAttempt.EXCHANGE;
        Reason config = configurationFailure();
        if (config != null) throw attempt.deny(config);
        var stored = credentials.consume(ticket, System.currentTimeMillis());
        var user = eligible(stored.account(), attempt);
        if (!Objects.equals(stored.userId(), user.getId()) || !Objects.equals(stored.orgId(), user.getDefaultOrgId())) {
            throw attempt.deny(Reason.TICKET_IDENTITY_CHANGED);
        }
        var token=issue(user,http,stored.redirect());
        return new ExchangeResult(token.token(),token.exp(),token.expiresIn(),stored.redirect());
    }

    static String safeRedirect(String redirect) {
        if(redirect==null||redirect.isEmpty())return "/workbranch/index";
        if(redirect.length()>2048||!redirect.startsWith("/")||redirect.startsWith("//")
                ||redirect.contains("\\")||redirect.contains("#")||redirect.chars().anyMatch(Character::isISOControl))
            throw ExternalLoginCredentials.denied();
        try {
            URI uri=URI.create(redirect);
            String path=uri.getPath();
            if(uri.isAbsolute()||uri.getAuthority()!=null||path==null||path.startsWith("//")
                    ||path.contains("\\")||path.chars().anyMatch(Character::isISOControl)
                    ||!path.equals(uri.getRawPath())||!uri.normalize().getPath().equals(path)
                    ||path.equals("/authorization")||path.equals("/login")||path.equals("/admin-login"))
                throw ExternalLoginCredentials.denied();
            return redirect;
        } catch(IllegalArgumentException e){throw ExternalLoginCredentials.denied();}
    }

    static String validatedBase(String configured) {
        try {
            URI uri=URI.create(configured);
            if(!("https".equals(uri.getScheme())||"http".equals(uri.getScheme()))||uri.getHost()==null
                    ||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null
                    ||!uri.normalize().equals(uri))throw ExternalLoginCredentials.denied();
            return configured.replaceAll("/+$","");
        } catch(IllegalArgumentException e){throw ExternalLoginCredentials.denied();}
    }
}
