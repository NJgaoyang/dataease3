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

    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision publicationRevisions;

    // Old JavaScript already open during a rolling upgrade knows only global
    // revisions. Require its normal fail-closed revalidation on local publishes.
    // The protocol marker affects notification scope, never authorization.
    private long legacyPublicationOffset(QueryPolicyGuard.Snapshot snapshot) {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof org.springframework.web.context.request.ServletRequestAttributes http)) return 0;
        String protocol=http.getRequest().getHeader("X-DE-Canvas-Policy-Protocol");
        if ("3".equals(protocol)) return 0;
        if ("2".equals(protocol)) return snapshot.deletionRevision();
        return publicationRevisions.legacyPublicationCurrent();
    }

    // Optional report scopes never widen the caller's access. Share sessions may
    // only request their own resource; authenticated users must pass READ.
    private String publicationVersions() {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof org.springframework.web.context.request.ServletRequestAttributes http)) return "";
        String scope = http.getRequest().getHeader("X-DE-Canvas-Publication-Scope");
        if (scope == null || scope.isBlank()) return "";
        String[] values = scope.split(",", -1);
        if (values.length > 64) throw new IllegalArgumentException("Invalid publication scope");
        var ids = new java.util.LinkedHashSet<Long>();
        for (String value : values) {
            if (!value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Invalid publication id");
            ids.add(Long.valueOf(value));
        }
        var result = new java.util.StringJoiner(",");
        for (Long id : ids) {
            resources.canvas(id,io.dataease.constant.AuthEnum.READ);
            result.add(id + ":" + publicationRevisions.publicationCurrent(id));
        }
        return result.toString();
    }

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
        String publications=publicationVersions();
        // Empty dataset scopes are the menu/navigation consistency probe,
        // not a chart heartbeat. Match bootstrap even for pre-upgrade clients.
        // Actual legacy chart heartbeats still use the compatibility offset.
        boolean menuProbe=ids.isEmpty() && publications.isEmpty();
        long offset=menuProbe ? 0 : legacyPublicationOffset(snapshot);
        guard.requireCurrent(snapshot);
        var scoped=new java.util.LinkedHashMap<String,String>();
        versions.datasets().forEach((id,value)->scoped.put(id.toString(),value.toString()));
        return java.util.Map.of("revision",Long.toString(Math.addExact(versions.security(),offset)),
                "broad",Long.toString(Math.addExact(versions.broad(),menuProbe?snapshot.deletionRevision():offset)),
                "catalog",Long.toString(Math.addExact(versions.broad(),snapshot.deletionRevision())),
                "deletions",Long.toString(snapshot.deletionRevision()),"datasets",scoped,"publications",publications);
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
                "broad", Long.toString(Math.addExact(versions.broad(),snapshot.deletionRevision())),
                "policyBroad", Long.toString(versions.broad()),
                "security", Long.toString(versions.security()),
                "deletions", Long.toString(snapshot.deletionRevision()),
                "menus", menus,
                "user", user);
    }

    @GetMapping("/revision")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public java.util.Map<String,String> revision(){
        var snapshot=guard.capturePermissions();
        var versions=guard.versions(snapshot,java.util.List.of());
        String publications=publicationVersions();
        long offset=legacyPublicationOffset(snapshot);
        guard.requireCurrent(snapshot);
        return java.util.Map.of("revision",Long.toString(Math.addExact(versions.security(),offset)),
                "broad",Long.toString(Math.addExact(versions.broad(),offset)),
                "catalog",Long.toString(Math.addExact(versions.broad(),snapshot.deletionRevision())),
                "deletions",Long.toString(snapshot.deletionRevision()),"publications",publications);
    }
}
