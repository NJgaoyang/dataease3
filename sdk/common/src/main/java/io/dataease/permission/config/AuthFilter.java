package io.dataease.permission.config;

import io.dataease.constant.AuthConstant;
import io.dataease.permission.template.LoginTokenVerifier;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.WhitelistUtils;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Compatibility filter used by the public SDK security configuration.
 *
 * <p>The standalone enterprise runtime owns authentication in
 * EnterpriseAuthenticationFilter, so when no LoginTokenVerifier is installed this
 * filter is deliberately transparent. Other distributions may install a verifier
 * and continue using the public SDK hook without trusting request-supplied identity.</p>
 */
public class AuthFilter implements Filter {
    private final LoginTokenVerifier verifier;

    public AuthFilter(LoginTokenVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest httpRequest)
                || !(response instanceof HttpServletResponse httpResponse)
                || verifier == null
                || WhitelistUtils.match(httpRequest.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }

        try {
            String token = httpRequest.getHeader(AuthConstant.TOKEN_KEY);
            if (token == null || token.isBlank()) {
                httpResponse.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            Long uid = verifier.verify(token, httpRequest);
            if (uid == null) {
                httpResponse.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            V3UserUtil.setUid(uid);
            chain.doFilter(request, response);
        } catch (RuntimeException ex) {
            httpResponse.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        } finally {
            V3UserUtil.clear();
        }
    }
}
