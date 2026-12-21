package io.dataease.enterprise.service;

import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** Read-only metadata projection. No canvas JSON, chart, datasource or dataset data is loaded. */
@Service
public class MobileDashboardService {
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final QueryPolicyGuard policy;

    public MobileDashboardService(JdbcTemplate jdbc, ResourceAuthorizationService authorization, QueryPolicyGuard policy) {
        this.jdbc = jdbc;
        this.authorization = authorization;
        this.policy = policy;
    }

    public record Dashboard(String id, String name) {}
    public record Entry(String id, String name, String category, Long updatedAt) {}
    public record Catalog(String revision, List<Entry> items) {}
    private record Candidate(Long id, String name, Long folderId, String folderName, Long updatedAt) {}

    public Catalog catalog(String known) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        var snapshot = policy.capture();
        // Invalidate open WebViews' pre-filter catalogs even if no dashboard was republished.
        String revision = "mobile-v2." + actor.userId() + "." + actor.organizationId() + "." + snapshot.revision()
                + "." + snapshot.securityRevision() + "." + snapshot.deletionRevision();
        // 版本只用于跳过重复列表读取，直接打开报表仍通过 requireDashboard 重新鉴权。
        var items = revision.equals(known) ? null : entries(null, true);
        policy.requireCurrent(snapshot);
        return new Catalog(revision, items);
    }

    public List<Dashboard> list() {
        return visible(null);
    }

    /** Also checks a directly opened mobile preview ID before any chart data is loaded. */
    public Dashboard requireDashboard(Long id) {
        if (id == null || id <= 0) throw denied();
        var result = visible(id);
        if (result.size() != 1) throw denied();
        return result.getFirst();
    }

    private List<Dashboard> visible(Long id) {
        return entries(id, false).stream().map(e -> new Dashboard(e.id(), e.name())).toList();
    }

    private List<Entry> entries(Long id, boolean catalog) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        var snapshot = policy.capturePermissions();
        // The catalog join matches the same stored organization/leaf invariant as the canvas guard.
        // Status 2 has an existing published core version; never read snapshot/draft tables.
        String sql = catalog ? """
                SELECT v.id, v.name, p.id, p.name, v.update_time
                FROM data_visualization_info v
                LEFT JOIN data_visualization_info p ON p.id = v.pid AND p.org_id = v.org_id
                    AND p.type = 'dashboard' AND p.node_type = 'folder' AND (p.delete_flag = false OR p.delete_flag IS NULL)
                """ : "SELECT v.id, v.name FROM data_visualization_info v ";
        sql += """
                JOIN core_resource r ON r.resource_type = 'panel'
                    AND r.resource_id = v.id AND r.org_id = v.org_id AND r.leaf = true
                WHERE v.type = 'dashboard' AND v.node_type = 'leaf'
                    AND v.mobile_layout = true
                    AND v.status IN (1, 2) AND (v.pid >= 0 OR v.pid IS NULL)
                    AND (v.delete_flag = false OR v.delete_flag IS NULL)
                """;
        var parameters = new ArrayList<Object>();
        if (!actor.systemAdmin()) {
            sql += " AND v.org_id = ?";
            parameters.add(actor.organizationId());
        }
        if (id != null) {
            sql += " AND v.id = ?";
            parameters.add(id);
        }
        sql += " ORDER BY v.create_time DESC, v.id DESC";
        var candidates = jdbc.query(sql, (rs, n) -> new Candidate(rs.getLong(1), rs.getString(2),
                catalog ? rs.getObject(3, Long.class) : null, catalog ? rs.getString(4) : null,
                catalog ? rs.getObject(5, Long.class) : null), parameters.toArray());
        var ids = new java.util.LinkedHashSet<Long>();
        for (var candidate : candidates) {
            ids.add(candidate.id());
            if (candidate.folderId() != null) ids.add(candidate.folderId());
        }
        var allowed = authorization.currentBusinessPermissions(BusiResourceEnum.PANEL, List.copyOf(ids));
        List<Entry> result = candidates.stream().filter(candidate -> {
            var grant = allowed.get(candidate.id());
            return grant != null && grant.getWeight() >= AuthEnum.READ.getWeight();
        }).map(candidate -> {
            var folder = candidate.folderId() == null ? null : allowed.get(candidate.folderId());
            String category = folder != null && folder.getWeight() >= AuthEnum.READ.getWeight()
                    ? candidate.folderName() : null;
            return new Entry(candidate.id().toString(), candidate.name(), category, candidate.updatedAt());
        }).toList();
        policy.requireCurrent(snapshot);
        return result;
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
