package io.dataease.ai.scene.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Request;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Side;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.dataset.DatasetTreeApi;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dataset.manage.DatasetQueryManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.utils.IDUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Personally saved join recipes are always executed under the reader's current grants.
 * Creating an independent, editable dataset is a separate, administrator-confirmed operation. */
@Service
public class AiReportJoinPlanService {
    public record Plan(@NotBlank @Pattern(regexp = "bounded|native") String engine, @NotNull @Valid Request query) {}
    public record Preview(String ticket, boolean datasetCandidate, Object result) {}
    public record Save(@NotBlank @Size(max = 36) String ticket, @NotBlank @Size(max = 80) String name,
                       boolean independentDataset) {}
    public record Entry(String id, String name, long createdAt) {}
    public record Created(String id, String name) {}
    public record Scope(AiAccess.Identity owner, QueryPolicyGuard.Snapshot snapshot, String usage) {}
    private record Pending(Scope scope, Plan plan, long expiresAt) {}
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Map<String, Pending> tickets = new LinkedHashMap<>();
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final AiReportCreateScene reports;
    private final DatasetTableFieldManage fields;
    private final DatasetQueryManage datasets;
    private final DatasetTreeApi tree;
    private final ResourceAuthorizationService auth;
    private final QueryPolicyGuard policy;
    private final JdbcTemplate jdbc;

    public AiReportJoinPlanService(AiAccess access, AiRuntimeManage runtime, AiReportCreateScene reports,
                                   DatasetTableFieldManage fields, DatasetQueryManage datasets, DatasetTreeApi tree,
                                   ResourceAuthorizationService auth, QueryPolicyGuard policy, JdbcTemplate jdbc) {
        this.access = access;
        this.runtime = runtime;
        this.reports = reports;
        this.fields = fields;
        this.datasets = datasets;
        this.tree = tree;
        this.auth = auth;
        this.policy = policy;
        this.jdbc = jdbc;
    }

    private AiAccess.Identity owner() {
        var owner = access.capture();
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (owner.proxy() != null || owner.organization() == null || !owner.actor().equals(actor.userId())
                || !owner.organization().equals(actor.organizationId())) throw AiErrors.error("forbidden");
        return owner;
    }

    public Scope begin() {
        var owner = owner();
        reports.requireUsage();
        return new Scope(owner, policy.capture(), runtime.usageRevision(owner));
    }

    private static List<Long> ids(Plan plan) {
        if (plan == null || plan.query() == null || plan.query().left() == null || plan.query().right() == null
                || !plan.query().confirmed() || !Set.of("inner", "left").contains(plan.query().mode())
                || !Set.of("bounded", "native").contains(plan.engine())) throw AiErrors.error("invalid");
        Long left = AiReportDraftService.parseId(plan.query().left().datasetId(), false);
        Long right = AiReportDraftService.parseId(plan.query().right().datasetId(), false);
        if (left.equals(right)) throw AiErrors.error("invalid");
        return List.of(left, right);
    }

    private Integer checkFields(Long id, Side side, boolean database) {
        reports.requireDataset(id);
        var allowed = AiReportFields.allowed(id, fields.listFieldsWithPermissions(id));
        if (side.fields() == null || side.fields().isEmpty() || side.fields().size() > 8
                || !Objects.equals(side.key(), side.fields().getFirst())
                || new HashSet<>(side.fields()).size() != side.fields().size()) throw AiErrors.error("invalid");
        var selected = new ArrayList<>(side.fields());
        if (side.filters() != null && side.filters().size() > 6) throw AiErrors.error("invalid");
        if (side.filters() != null) for (var filter : side.filters()) {
            if (filter == null || filter.value() == null || filter.value().isBlank() || filter.value().length() > 100
                    || filter.operator() == null || !Set.of("eq", "not_eq", "gt", "ge", "lt", "le").contains(filter.operator()))
                throw AiErrors.error("invalid");
            selected.add(filter.fieldId());
        }
        for (var selectedId : selected) {
            var f = allowed.get(selectedId);
            if (f == null || !Objects.equals(f.getExtField(), 0) || !Set.of(0, 2, 3, 5).contains(f.getDeType())
                    || database && (f.getDeType() == 5 || !f.getDeType().equals(f.getDeExtractType())))
                throw AiErrors.error("forbidden");
        }
        return allowed.get(side.key()).getDeType();
    }

    private void recheck(Scope scope, Plan plan) {
        var ids = ids(plan);
        if (!scope.owner().equals(owner()) || !scope.usage().equals(runtime.usageRevision(scope.owner())))
            throw AiErrors.error("scope_changed");
        boolean database = "native".equals(plan.engine());
        Integer left = checkFields(ids.getFirst(), plan.query().left(), database);
        Integer right = checkFields(ids.getLast(), plan.query().right(), database);
        if (!left.equals(right)) throw AiErrors.error("scope_changed");
        policy.requireCurrentScoped(scope.snapshot(), ids);
    }

    static boolean eligible(Plan plan, EnterpriseIdentityContext.Identity actor) {
        return actor != null && (actor.systemAdmin() || actor.organizationAdmin())
                && "native".equals(plan.engine()) && AiReportJoinDataset.unfiltered(plan.query());
    }

    /** Only a successful, current query reaches this method. A ticket stores just references, never result rows. */
    public Preview accept(Scope scope, Plan plan, Object result) throws Exception {
        if (result == null) throw AiErrors.error("response_invalid");
        boolean candidate = eligible(plan, EnterpriseIdentityContext.requireVerifiedActor());
        if (candidate) {
            for (Long id : ids(plan)) {
                reports.requireDataset(id);
                if (!AiReportJoinDataset.singleNode(datasets.getForCount(id))) candidate = false;
            }
        }
        recheck(scope, plan);
        String ticket = UUID.randomUUID().toString();
        long now = System.currentTimeMillis();
        synchronized (tickets) {
            tickets.values().removeIf(p -> p.expiresAt() <= now);
            var owned = tickets.entrySet().stream().filter(e -> e.getValue().scope().owner().equals(scope.owner()))
                    .map(Map.Entry::getKey).toList();
            if (owned.size() >= 8) tickets.remove(owned.getFirst());
            if (tickets.size() >= 512) tickets.remove(tickets.keySet().iterator().next());
            tickets.put(ticket, new Pending(scope, plan, now + 600_000));
        }
        return new Preview(ticket, candidate, result);
    }

    private Pending claim(String ticket) {
        var caller = owner();
        synchronized (tickets) {
            Pending pending = tickets.get(ticket);
            if (pending == null || !pending.scope().owner().equals(caller)) throw AiErrors.error("forbidden");
            tickets.remove(ticket);
            if (pending.expiresAt() <= System.currentTimeMillis()) throw AiErrors.error("scope_changed");
            return pending;
        }
    }

    static String checkedName(String name) {
        if (name == null || name.isBlank() || name.length() > 80 || name.codePoints().anyMatch(c ->
                Character.isISOControl(c) || c == '<' || c == '>' || c == '/' || c == 92))
            throw AiErrors.error("invalid");
        return name.strip();
    }

    @Transactional(rollbackFor = Exception.class)
    public Created save(Save input) throws Exception {
        String name = checkedName(input.name());
        var pending = claim(input.ticket());
        auth.lockBusinessMutation();
        var scope = pending.scope();
        var plan = pending.plan();
        recheck(scope, plan);
        var user = scope.owner();
        if (input.independentDataset()) {
            if (!eligible(plan, EnterpriseIdentityContext.requireVerifiedActor())) throw AiErrors.error("forbidden");
            var ids = ids(plan);
            for (Long id : ids) auth.require(new BusiPerCheckDTO(id, BusiResourceEnum.DATASET, AuthEnum.MANAGE));
            var draft = AiReportJoinDataset.build(name, plan.query(), datasets.getForCount(ids.getFirst()),
                    datasets.getForCount(ids.getLast()), IDUtils::snowID);
            Long source = draft.getUnion().getFirst().getCurrentDs().getDatasourceId();
            auth.requireReferenceOrganization(BusiResourceEnum.DATASOURCE, source, user.organization());
            auth.require(new BusiPerCheckDTO(source, BusiResourceEnum.DATASOURCE, AuthEnum.USER));
            auth.require(new BusiPerCheckDTO(source, BusiResourceEnum.DATASOURCE, AuthEnum.MANAGE));
            // Use the normal creation endpoint for destination checks, catalog and lineage registration.
            var created = tree.create(draft);
            if (created == null || created.getId() == null) throw AiErrors.error("response_invalid");
            return new Created(created.getId().toString(), name);
        }
        var count = jdbc.queryForObject("SELECT COUNT(*) FROM core_ai_join_plan WHERE owner_id=? AND org_id=?",
                Long.class, user.actor(), user.organization());
        if (count == null || count >= 50) throw AiErrors.error("input_limit");
        String id = UUID.randomUUID().toString();
        String payload = JSON.writeValueAsString(plan);
        if (payload.length() > 8192) throw AiErrors.error("input_limit");
        jdbc.update("INSERT INTO core_ai_join_plan(id,owner_id,org_id,created_at,plan_name,payload) VALUES(?,?,?,?,?,?)",
                id, user.actor(), user.organization(), System.currentTimeMillis(), name, payload);
        return new Created(id, name);
    }

    public List<Entry> list() {
        var user = owner();
        return jdbc.query("SELECT id,plan_name,created_at FROM core_ai_join_plan WHERE owner_id=? AND org_id=? ORDER BY created_at DESC,id DESC LIMIT 50",
                (rs, i) -> new Entry(rs.getString(1), rs.getString(2), rs.getLong(3)), user.actor(), user.organization());
    }

    public Plan read(String id) throws Exception {
        var scope = begin();
        var saved = jdbc.query("SELECT payload FROM core_ai_join_plan WHERE id=? AND owner_id=? AND org_id=?",
                (rs, i) -> rs.getString(1), AiReportHistoryService.checkedId(id), scope.owner().actor(), scope.owner().organization());
        if (saved.size() != 1) throw AiErrors.error("forbidden");
        var plan = JSON.readValue(saved.getFirst(), Plan.class);
        recheck(scope, plan);
        return plan;
    }

    @Transactional
    public void delete(String id) {
        var user = owner();
        jdbc.update("DELETE FROM core_ai_join_plan WHERE id=? AND owner_id=? AND org_id=?",
                AiReportHistoryService.checkedId(id), user.actor(), user.organization());
    }
}
