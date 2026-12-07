package io.dataease.enterprise.security;

import io.dataease.constant.AuthConstant;
import com.auth0.jwt.exceptions.JWTVerificationException;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.exception.ErrorResponses;
import io.dataease.utils.JsonUtil;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.domain.UserSecurityEntity;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.WhitelistUtils;
import io.dataease.standalone.StandalonePaths;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class EnterpriseAuthenticationFilter extends OncePerRequestFilter {
    private final EnterpriseJwtService jwt;
    private final EnterpriseAccessService access;
    private final UserSecurityRepository security;
    private final LinkTokenVerifier linkVerifier;

    public EnterpriseAuthenticationFilter(EnterpriseJwtService jwt, EnterpriseAccessService access,
                                          UserSecurityRepository security,
                                          @Qualifier("linkTokenValidationManage") LinkTokenVerifier linkVerifier) {
        this.jwt = jwt;
        this.access = access;
        this.security = security;
        this.linkVerifier = linkVerifier;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (WhitelistUtils.match(request.getRequestURI())
                || (("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))
                    && StandalonePaths.isWebResource(request.getRequestURI()))) {
            chain.doFilter(request, response);
            return;
        }

        String linkToken = request.getHeader(AuthConstant.LINK_TOKEN_KEY);
        if (linkToken != null && !linkToken.isBlank()) {
            UserEntity owner;
            io.dataease.permission.model.LinkIdentity link;
            try {
                link = linkVerifier.verify(linkToken);
                owner = access.requireUser(link.creator());
                if (!owner.isEnabled() || owner.isLocked()) throw new SecurityException("share creator disabled");
            } catch (JWTVerificationException | SecurityException | IllegalArgumentException | DEException e) {
                reject(request, response, ErrorCategory.UNAUTHENTICATED, "i18n_user_not_logged_in");
                return;
            }

            try {
                EnterpriseIdentityContext.clear();
                V3UserUtil.clear();
                V3UserUtil.setLink(link);
                V3UserUtil.setUid(owner.getId());
                V3UserUtil.setUser(new V3BaseUser(owner.getId(), link.orgId(), owner.getAccount(), owner.getName(), owner.isEnabled()));
                V3UserUtil.setSystemAdmin(false);
                try {
                    linkVerifier.checkRequestPath(request.getRequestURI(), request.getMethod());
                } catch (IllegalArgumentException | DEException e) {
                    reject(request, response, ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
                    return;
                }
                preventSharedCaching(response);
                chain.doFilter(request, response);
            } finally {
                EnterpriseIdentityContext.clear();
                V3UserUtil.clear();
            }
            return;
        }

        String token = request.getHeader(AuthConstant.TOKEN_KEY);
        if (token == null || token.isBlank()) {
            reject(request, response, ErrorCategory.UNAUTHENTICATED, "i18n_user_not_logged_in");
            return;
        }

        EnterpriseIdentityContext.Identity identity;
        UserEntity user;
        try {
            var authenticated = access.authenticate(jwt.verify(token));
            identity = authenticated.identity();
            user = authenticated.user();
        } catch (JWTVerificationException | SecurityException | IllegalArgumentException | DEException e) {
            reject(request, response, ErrorCategory.UNAUTHENTICATED, "i18n_user_not_logged_in");
            return;
        }

        try {
            EnterpriseIdentityContext.set(identity);
            request.setAttribute("dataease.audit.identity", identity);
            V3UserUtil.setUid(user.getId());
            V3UserUtil.setUser(new V3BaseUser(user.getId(), identity.organizationId(), user.getAccount(), user.getName(), user.isEnabled()));
            V3UserUtil.setSystemAdmin(identity.systemAdmin());

            String path = normalized(request.getRequestURI());
            boolean logoutEndpoint = path.equals("/logout");
            boolean mfaEndpoint = path.startsWith("/mfa/") || logoutEndpoint;
            boolean passwordEndpoint = path.equals("/login/modifyInvalidPwd") || logoutEndpoint;
            boolean mustChange = security.findById(user.getId())
                    .map(UserSecurityEntity::isMustChangePassword).orElse(false);

            // Forced password rotation always comes first. After it succeeds the current
            // session is revoked and the user logs in again before MFA enrollment/verification.
            if (mustChange && !passwordEndpoint) {
                reject(request, response, ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
                return;
            }
            if (!mustChange && !identity.mfaVerified() && !mfaEndpoint) {
                reject(request, response, ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
                return;
            }

            // Do not catch downstream RuntimeException here. Controller/service failures must
            // retain their real status and error contract instead of being disguised as HTTP 401.
            preventSharedCaching(response);
            chain.doFilter(request, response);
        } finally {
            EnterpriseIdentityContext.clear();
            V3UserUtil.clear();
        }
    }

    /** Authenticated content, including share-visitor results, is identity-dependent. */
    static void preventSharedCaching(HttpServletResponse response){
        response.setHeader("Cache-Control","private, no-store");
        response.setHeader("Pragma","no-cache");
    }

    static void reject(HttpServletRequest request, HttpServletResponse response,
                       ErrorCategory category, String messageKey) throws IOException {
        if (response.isCommitted()) return;
        DEException failure = new DEException(category.code(), messageKey)
                .setCategory(category).setMessageKey(messageKey).setArgs(new Object[0]);
        response.setStatus(category.httpStatus());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader(ErrorResponses.REASON, category.name());
        if (ErrorResponses.modern(request)) response.setHeader(ErrorResponses.CONTRACT, "2");
        response.getWriter().write(String.valueOf(JsonUtil.toJSONString(ErrorResponses.body(failure, request))));
    }

    private String normalized(String path) {
        if (path == null) return "";
        String prefix = AuthConstant.DE_API_PREFIX;
        int index = path.indexOf(prefix);
        return index >= 0 ? path.substring(index + prefix.length()) : path;
    }
}
