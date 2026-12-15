package io.dataease.enterprise.init;

import io.dataease.dao.auto.entity.CoreDatasource;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.OrganizationRepository;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.enterprise.security.EnterpriseConstants;
import io.dataease.utils.IDUtils;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Reconciles only the bundled official example, whose rows are installed before
 * there is a request identity. No generic legacy-resource adoption or grants.
 * Existing assigned organizations and owners remain authoritative; only verified
 * seed records with unassigned legacy organizations can be completed.
 */
@Component
public class DemoResourceBootstrap {
    private static final Logger log = LoggerFactory.getLogger(DemoResourceBootstrap.class);
    static final long SOURCE = 985188400292302848L;
    static final long DATASET_FOLDER = 985189269226262528L;
    static final long ORDERS = 985189053949415424L;
    static final long MATERIALS = 985189703189925888L;
    static final long PANEL_FOLDER = 985247460244983808L;
    static final long PANEL = 985192741891870720L;
    static final long OLD_PANEL_ORG = 1720255172903497728L;
    private static final long ROOT = EnterpriseConstants.ROOT_ORGANIZATION_ID;
    private static final long ADMIN = EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID;
    private final CoreDatasourceRepository sources;
    private final CoreDatasetGroupRepository datasets;
    private final DataVisualizationInfoRepository panels;
    private final ResourceRepository resources;
    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final DataPolicyRevision policy;
    @PersistenceContext
    private EntityManager entityManager;

    public DemoResourceBootstrap(CoreDatasourceRepository sources, CoreDatasetGroupRepository datasets,
                                 DataVisualizationInfoRepository panels, ResourceRepository resources,
                                 OrganizationRepository organizations, UserRepository users,
                                 DataPolicyRevision policy) {
        this.sources = sources;
        this.datasets = datasets;
        this.panels = panels;
        this.resources = resources;
        this.organizations = organizations;
        this.users = users;
        this.policy = policy;
    }

    /** Startup has no authenticated request. Only the fixed bundled source can be inserted here. */
    @Transactional
    public boolean installDemoDatasource(String type, String configuration) {
        if (!organizations.existsById(ROOT) || !users.existsById(ADMIN)) return false;
        policy.lockCurrent();
        if (sources.existsById(SOURCE) || resources.findByResourceTypeAndResourceId("datasource", SOURCE).isPresent()
                || resources.findByResourceTypeAndOrganizationId("datasource", ROOT).stream()
                .anyMatch(row -> root(row.getParentResourceId()) && "Demo".equalsIgnoreCase(row.getName()))) {
            return false;
        }
        CoreDatasource source = new CoreDatasource();
        source.setId(SOURCE);
        source.setName("Demo");
        source.setPid(0L);
        source.setType(type);
        source.setConfiguration(configuration);
        source.setCreateTime(System.currentTimeMillis());
        source.setUpdateTime(source.getCreateTime());
        source.setCreateBy(Long.toString(ADMIN));
        source.setUpdateBy(ADMIN);
        source.setStatus("success");
        source.setTaskStatus("WaitingForExecution");
        // Insert only. A concurrent pre-existing record must never be merged or overwritten.
        entityManager.persist(source);
        return register("datasource", SOURCE, null, source.getName(), true);
    }

    @Transactional
    public void reconcile() {
        if (!organizations.existsById(ROOT) || !users.existsById(ADMIN)) {
            log.warn("Official demo reconciliation skipped: default organization or bootstrap administrator missing");
            return;
        }
        policy.lockCurrent();
        var source = sources.findById(SOURCE).orElse(null);
        if (source != null && "1".equals(source.getCreateBy()) && root(source.getPid())
                && "Demo".equals(source.getName()) && source.getType() != null
                && !"folder".equalsIgnoreCase(source.getType())) {
            register("datasource", SOURCE, null, source.getName(), true);
        } else if (datasets.existsById(ORDERS) || datasets.existsById(MATERIALS)) {
            log.warn("Official demo datasource {} missing or no longer matches the seed", SOURCE);
        }
        if (registerDataset(DATASET_FOLDER, 1715053891346L, null, false)) {
            registerDataset(ORDERS, 1715053840020L, DATASET_FOLDER, true);
            registerDataset(MATERIALS, 1715053994811L, DATASET_FOLDER, true);
        }
        if (registerPanel(PANEL_FOLDER, 1715067765166L, null, false)) {
            registerPanel(PANEL, 1715054719294L, PANEL_FOLDER, true);
        }
    }

    private boolean registerDataset(long id, long created, Long parent, boolean leaf) {
        var row = datasets.findById(id).orElse(null);
        if (row == null || !"1".equals(row.getCreateBy()) || !Objects.equals(row.getCreateTime(), created)
                || !parentMatches(row.getPid(), parent)
                || !(leaf ? "dataset" : "folder").equalsIgnoreCase(row.getNodeType())) return false;
        return register("dataset", id, parent, row.getName(), leaf);
    }

    private boolean registerPanel(long id, long created, Long parent, boolean leaf) {
        DataVisualizationInfo row = panels.findById(id).orElse(null);
        if (row == null || Boolean.TRUE.equals(row.getDeleteFlag()) || !"1".equals(row.getCreateBy())
                || !Objects.equals(row.getCreateTime(), created) || !parentMatches(row.getPid(), parent)
                || !"dashboard".equals(row.getType())
                || !(leaf ? "leaf" : "folder").equalsIgnoreCase(row.getNodeType())) return false;
        boolean legacyOrg = Objects.equals(row.getOrgId(), OLD_PANEL_ORG)
                && !organizations.existsById(OLD_PANEL_ORG);
        if (!Objects.equals(row.getOrgId(), ROOT) && !legacyOrg) return false;
        if (!register("panel", id, parent, row.getName(), leaf)) return false;
        if (legacyOrg) {
            row.setOrgId(ROOT);
            panels.save(row);
            policy.bump();
        }
        return true;
    }

    private boolean register(String type, long id, Long parent, String name, boolean leaf) {
        var existing = resources.findByResourceTypeAndResourceId(type, id);
        if (existing.isPresent()) {
            var row = existing.get();
            if (row.isLeaf() != leaf || !parentMatches(row.getParentResourceId(), parent)) {
                log.warn("Official demo catalog shape mismatch: type={}, id={}", type, id);
                return false;
            }
            if (Objects.equals(row.getOrganizationId(), ROOT)) return true;
            // The older schema added org_id as nullable. Only a verified seed
            // owned by bootstrap admin may be completed; never move foreign rows.
            if (row.getOrganizationId() == null && Objects.equals(row.getOwnerId(), ADMIN)) {
                row.setOrganizationId(ROOT);
                row.setParentResourceId(parent);
                row.setUpdatedAt(System.currentTimeMillis());
                resources.save(row);
                policy.bump();
                log.info("Repaired unassigned official demo catalog: type={}, id={}, org={}", type, id, ROOT);
                return true;
            }
            log.warn("Official demo catalog organization mismatch: type={}, id={}, org={}",
                    type, id, row.getOrganizationId());
            return false;
        }
        ResourceEntity row = new ResourceEntity();
        row.setId(IDUtils.snowID());
        row.setResourceId(id);
        row.setResourceType(type);
        row.setParentResourceId(parent);
        row.setName(name == null || name.isBlank() ? String.valueOf(id) : name);
        row.setOwnerId(ADMIN);
        row.setOrganizationId(ROOT);
        row.setLeaf(leaf);
        row.setCreatedAt(System.currentTimeMillis());
        row.setUpdatedAt(row.getCreatedAt());
        resources.save(row);
        policy.bump();
        log.info("Registered official demo catalog: type={}, id={}, org={}", type, id, ROOT);
        return true;
    }

    private static boolean parentMatches(Long actual, Long expected) {
        return expected == null ? root(actual) : Objects.equals(actual, expected);
    }

    private static boolean root(Long id) {
        return id == null || id == 0L;
    }
}
