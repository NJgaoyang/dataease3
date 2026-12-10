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

    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard resources;

    @org.springframework.web.bind.annotation.PostMapping("/scoped-revision")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,Object> scopedRevision(@org.springframework.web.bind.annotation.RequestBody java.util.List<String> datasetIds){
        if(datasetIds==null||datasetIds.size()>256||io.dataease.permission.util.V3UserUtil.getLink()!=null)
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        var snapshot=guard.capturePermissions();
        var ids=new java.util.LinkedHashSet<Long>();
        for(String value:datasetIds){
            Long id;
            try{id=Long.valueOf(value);}catch(RuntimeException e){throw new IllegalArgumentException("Invalid dataset id");}
            if(ids.add(id))resources.dataset(id,io.dataease.constant.AuthEnum.READ);
        }
        var versions=guard.versions(snapshot,ids);
        guard.requireCurrent(snapshot);
        var scoped=new java.util.LinkedHashMap<String,String>();
        versions.datasets().forEach((id,value)->scoped.put(id.toString(),value.toString()));
        return java.util.Map.of("revision",Long.toString(versions.security()),"broad",Long.toString(versions.broad()),"datasets",scoped);
    }

    @jakarta.annotation.Resource
    private io.dataease.menu.manage.MenuManage menuManage;

    @jakarta.annotation.Resource
    private io.dataease.enterprise.service.UserService users;

    /** Cold navigation: menus, verified role flags and revision from one permission snapshot. */
    @GetMapping("/bootstrap")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,Object> bootstrap() {
        var snapshot = guard.capturePermissions();
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor();
        var user = users.current();
        if (user == null || !java.util.Objects.equals(user.getId(), actor.userId())
                || !java.util.Objects.equals(user.getOid(), actor.organizationId())
                || !java.util.Objects.equals(user.getSystemAdmin(), actor.systemAdmin())
                || !java.util.Objects.equals(user.getOrgAdmin(), actor.organizationAdmin())) {
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,
                    "i18n_error_version_conflict");
        }
        var menus = menuManage.query(new java.util.ArrayList<>(menuManage.coreMenus()));
        var versions = guard.versions(snapshot, java.util.List.of());
        guard.requireCurrent(snapshot);
        return java.util.Map.of(
                "broad", Long.toString(versions.broad()),
                "menus", menus,
                "user", user);
    }

    @GetMapping("/revision")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,String> revision(){
        var snapshot=guard.capturePermissions();
        var versions=guard.versions(snapshot,java.util.List.of());
        return java.util.Map.of("revision",Long.toString(versions.security()),"broad",Long.toString(versions.broad()));
    }
}
