package io.dataease.enterprise.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Public capability descriptor for independently implemented community features.
 * It is deliberately separate from commercial license state.
 */
@RestController
@RequestMapping("/community")
public class EnterpriseCapabilityServer {
    private final io.dataease.enterprise.security.PasswordPolicy passwordPolicy;
    private final io.dataease.enterprise.service.ExternalLoginService externalLogin;
    @org.springframework.beans.factory.annotation.Value("${dataease.query.batch.enabled:false}")
    private boolean chartQueryBatch;
    @org.springframework.beans.factory.annotation.Value("${dataease.query.batch.progressive-enabled:true}")
    private boolean chartQueryProgressive;
    @org.springframework.beans.factory.annotation.Value("${dataease.query.batch.stream-enabled:false}")
    private boolean chartQueryStream;

    public EnterpriseCapabilityServer(io.dataease.enterprise.security.PasswordPolicy passwordPolicy,
                                      io.dataease.enterprise.service.ExternalLoginService externalLogin) {
        this.passwordPolicy = passwordPolicy;
        this.externalLogin = externalLogin;
    }

    @GetMapping("/password-policy")
    public io.dataease.enterprise.security.PasswordPolicy.Policy passwordPolicy() {
        return passwordPolicy.current();
    }

    @GetMapping("/capabilities")
    public Map<String,Object> capabilities() {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("enterpriseCommunity", true);
        result.put("multiUser", true);
        result.put("organization", true);
        result.put("rbac", true);
        result.put("rowColumnPermission", true);
        result.put("securitySettings", true);
        result.put("systemVariable", true);
        result.put("authentication", false);
        result.put("localAuthentication", true);
        result.put("externalAuthentication", externalLogin.isAvailable());
        result.put("externalSso", externalLogin.isAvailable());
        result.put("shareVisitorPermission", true);
        result.put("audit", true);
        result.put("sessionManagement", true);
        result.put("smtp", true);
        result.put("materialBundle", false);
        result.put("embeddedIntegration", false);
        result.put("thresholdWarning", false);
        result.put("platformBinding", false);
        result.put("proxyLogin", false);
        result.put("dataFilling", false);
        result.put("plugin", false);
        result.put("lineage", true);
        result.put("webhook", false);
        result.put("scheduledReport", false);
        result.put("scheduledDataFilling", false);
        result.put("xpackDataSync", false);
        result.put("chartQueryBatch", chartQueryBatch);
        result.put("chartQueryProgressive", chartQueryBatch && chartQueryProgressive);
        result.put("chartQueryStream",chartQueryBatch && chartQueryProgressive && chartQueryStream);
        return result;
    }
}
