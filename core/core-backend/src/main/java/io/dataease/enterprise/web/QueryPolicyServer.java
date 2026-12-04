package io.dataease.enterprise.web;

import io.dataease.enterprise.security.QueryPolicyGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated, non-cached policy heartbeat; no business data is returned. */
@RestController
@RequestMapping("/community/query-policy")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class QueryPolicyServer {
    private final QueryPolicyGuard guard;
    public QueryPolicyServer(QueryPolicyGuard guard){this.guard=guard;}
    @org.springframework.web.bind.annotation.PostMapping("/cancel")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void cancel(@org.springframework.web.bind.annotation.RequestParam String requestId) throws java.sql.SQLException {
        if(io.dataease.permission.util.V3UserUtil.getLink()!=null)throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        guard.capture();
        io.dataease.enterprise.security.JdbcQueryCancellation.cancel(requestId);
    }

    @GetMapping("/revision")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,String> revision(){return java.util.Map.of("revision",Long.toString(guard.capture().revision()));}
}
