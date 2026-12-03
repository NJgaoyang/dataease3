package io.dataease.enterprise.audit;

import io.dataease.enterprise.domain.AuditLogEntity;
import io.dataease.enterprise.repository.AuditLogRepository;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.utils.IDUtils;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 9)
public class EnterpriseAuditFilter extends OncePerRequestFilter {
    private final AuditLogRepository repository;
    public EnterpriseAuditFilter(AuditLogRepository repository) { this.repository = repository; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.currentTimeMillis();
        if (request.getRequestURI().startsWith("/assets/") || request.getRequestURI().contains(".")) {
            chain.doFilter(request, response);
            return;
        }
        boolean failed = true;
        try {
            chain.doFilter(request, response);
            failed = false;
        } finally {
            EnterpriseIdentityContext.Identity identity = (EnterpriseIdentityContext.Identity)
                    request.getAttribute("dataease.audit.identity");
            AuditLogEntity log = new AuditLogEntity();
            log.setId(IDUtils.snowID());
            log.setUserId(identity == null ? null : identity.userId());
            log.setOrganizationId(identity == null ? null : identity.organizationId());
            log.setAction(request.getMethod());
            String path = request.getRequestURI();
            log.setPath(path.length() > 512 ? path.substring(0, 512) : path);
            log.setRemoteIp(request.getRemoteAddr());
            log.setStatusCode(failed && response.getStatus() < 400 ? 500 : response.getStatus());
            log.setElapsedMs(System.currentTimeMillis() - started);
            log.setCreatedAt(System.currentTimeMillis());
            try { repository.save(log); } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(EnterpriseAuditFilter.class).warn("Unable to persist request audit", e);
            }
        }
    }
}
