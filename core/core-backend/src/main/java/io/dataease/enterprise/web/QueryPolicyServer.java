package io.dataease.enterprise.web;

import io.dataease.enterprise.security.QueryPolicyGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated, non-cached policy heartbeat; no business data is returned. */
@RestController
@RequestMapping("/community/query-policy")
public class QueryPolicyServer {
    private final QueryPolicyGuard guard;
    public QueryPolicyServer(QueryPolicyGuard guard){this.guard=guard;}
    @GetMapping("/revision")
    public java.util.Map<String,String> revision(){return java.util.Map.of("revision",Long.toString(guard.capture().revision()));}
}
