package io.dataease.enterprise.service;

import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.*;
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
        return enabled && appId != null && appId.matches("[A-Za-z0-9_.-]{1,64}")
                && secret != null && secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length >= 32;
    }

    public record SignedRequest(String mobile,String timestamp,String nonce,String sign,String redirectUrl) {}
    public record TokenResult(String token,long exp,long expiresIn) {}
    public record UrlResult(String url,long expiresIn) {}
    public record ExchangeResult(String token,long exp,long expiresIn,String redirectUrl) {}

    private void verify(String caller,String action,SignedRequest request) {
        long now=System.currentTimeMillis();
        if(!isAvailable()||request==null||!Objects.equals(appId,caller)
                ||!ExternalLoginSignature.verify(secret,appId,action,request.mobile(),request.timestamp(),
                        request.nonce(),request.redirectUrl()==null?"":request.redirectUrl(),request.sign(),now,toleranceMs))
            throw ExternalLoginCredentials.denied();
        long deadline=Long.parseLong(request.timestamp())+toleranceMs+1;
        credentials.reserve(appId,request.nonce(),deadline);
        if(System.currentTimeMillis()>=deadline)throw ExternalLoginCredentials.denied();
    }

    // Only the URL endpoint accepts the three-field protocol. No mixed/unsigned redirect.
    private void verifySimpleUrl(SignedRequest request) {
        long now=System.currentTimeMillis();
        if(!isAvailable()||!ExternalLoginSignature.verifySimpleUrl(secret,request.mobile(),request.timestamp(),
                request.sign(),now,SIMPLE_URL_TOLERANCE_MS))
            throw ExternalLoginCredentials.denied();
        long deadline=Long.parseLong(request.timestamp())+SIMPLE_URL_TOLERANCE_MS+1;
        credentials.reserveSignature(request.sign(),deadline);
        if(System.currentTimeMillis()>=deadline)throw ExternalLoginCredentials.denied();
    }

    private UserEntity eligible(String account) {
        revision.lockCurrent();
        var user=users.findByAccountForUpdate(account).orElseThrow(ExternalLoginCredentials::denied);
        if(!account.equals(user.getAccount())||!user.isEnabled()||user.isLocked()
                ||user.getDefaultOrgId()==null||access.isSystemAdmin(user.getId())
                ||!access.hasOrganization(user.getId(),user.getDefaultOrgId()))throw ExternalLoginCredentials.denied();
        access.requireOrganization(user.getDefaultOrgId());
        // External authentication must not bypass forced password rotation or local MFA.
        var state=security.findById(user.getId()).orElseThrow(ExternalLoginCredentials::denied);
        if(state.isMustChangePassword()||state.isMfaEnabled()||settings.boolValue("security.mfa.required",false))
            throw ExternalLoginCredentials.denied();
        return user;
    }

    private TokenResult issue(UserEntity user,HttpServletRequest request) {
        var token=jwt.issue(user.getId(),user.getDefaultOrgId(),true,request.getRemoteAddr(),request.getHeader("User-Agent"));
        audit(user,token.sessionId(),request);
        return new TokenResult(token.token(),token.expiresAt(),Math.max(0,(token.expiresAt()-System.currentTimeMillis())/1000));
    }

    private void audit(UserEntity user,String session,HttpServletRequest request) {
        request.setAttribute("dataease.audit.identity",new EnterpriseIdentityContext.Identity(
                user.getId(),user.getDefaultOrgId(),false,access.isOrganizationAdmin(user.getId(),user.getDefaultOrgId()),session,true));
    }

    @Transactional
    public TokenResult token(String caller,SignedRequest request,HttpServletRequest http) {
        verify(caller,"token",request);
        if(request.redirectUrl()!=null&&!request.redirectUrl().isEmpty())throw ExternalLoginCredentials.denied();
        return issue(eligible(request.mobile()),http);
    }

    @Transactional
    public UrlResult url(String caller,SignedRequest request,HttpServletRequest http) {
        boolean simple=request!=null&&caller==null&&request.nonce()==null&&request.redirectUrl()==null;
        String redirect;
        if(simple) {
            verifySimpleUrl(request);
            redirect=SIMPLE_URL_REDIRECT;
        } else {
            verify(caller,"url",request);
            redirect=safeRedirect(request.redirectUrl());
        }
        String base=validatedBase(baseUrl);
        var user=eligible(request.mobile());
        String ticket=credentials.create(user.getId(),user.getDefaultOrgId(),user.getAccount(),redirect,System.currentTimeMillis()+ticketMs);
        audit(user,null,http);
        return new UrlResult(base+"/#/authorization?ticket="+ticket,ticketMs/1000);
    }

    @Transactional
    public ExchangeResult exchange(String ticket,HttpServletRequest http) {
        if(!isAvailable())
            throw ExternalLoginCredentials.denied();
        var stored=credentials.consume(ticket,System.currentTimeMillis());
        var user=eligible(stored.account());
        if(!Objects.equals(stored.userId(),user.getId())||!Objects.equals(stored.orgId(),user.getDefaultOrgId()))
            throw ExternalLoginCredentials.denied();
        var token=issue(user,http);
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
