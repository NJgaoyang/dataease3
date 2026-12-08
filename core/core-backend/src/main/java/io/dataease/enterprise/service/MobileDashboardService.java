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
    private record Candidate(Long id, String name) {}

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
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        var snapshot = policy.capturePermissions();
        // The catalog join matches the same stored organization/leaf invariant as the canvas guard.
        // Status 2 has an existing published core version; never read snapshot/draft tables.
        String sql = """
                SELECT v.id, v.name
                FROM data_visualization_info v
                JOIN core_resource r ON r.resource_type = 'panel'
                    AND r.resource_id = v.id AND r.org_id = v.org_id AND r.leaf = true
                WHERE v.type = 'dashboard' AND v.node_type = 'leaf'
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
        var candidates = jdbc.query(sql, (rs, n) -> new Candidate(rs.getLong(1), rs.getString(2)),
                parameters.toArray());
        var allowed = authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,
                candidates.stream().map(Candidate::id).toList());
        List<Dashboard> result = candidates.stream().filter(candidate -> {
            var grant = allowed.get(candidate.id());
            return grant != null && grant.getWeight() >= AuthEnum.READ.getWeight();
        }).map(candidate -> new Dashboard(candidate.id().toString(), candidate.name())).toList();
        policy.requireCurrent(snapshot);
        return result;
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
