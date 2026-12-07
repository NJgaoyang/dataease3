package io.dataease.enterprise.init;

import io.dataease.dao.auto.entity.CoreDatasource;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.OrganizationRepository;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.utils.IDUtils;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DemoResourceBootstrapTest {
    private final CoreDatasourceRepository sources = mock(CoreDatasourceRepository.class);
    private final CoreDatasetGroupRepository datasets = mock(CoreDatasetGroupRepository.class);
    private final DataVisualizationInfoRepository panels = mock(DataVisualizationInfoRepository.class);
    private final ResourceRepository resources = mock(ResourceRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final DataPolicyRevision policy = mock(DataPolicyRevision.class);
    private final Map<String, ResourceEntity> registered = new HashMap<>();
    private MockedStatic<IDUtils> ids;
    private final DemoResourceBootstrap bootstrap =
            new DemoResourceBootstrap(sources, datasets, panels, resources, organizations, users, policy);

    @BeforeEach
    void setup() {
        when(organizations.existsById(1L)).thenReturn(true);
        when(users.existsById(1L)).thenReturn(true);
        when(resources.findByResourceTypeAndResourceId(anyString(), anyLong()))
                .thenAnswer(i -> Optional.ofNullable(registered.get(i.getArgument(0) + ":" + i.getArgument(1))));
        when(resources.save(any(ResourceEntity.class))).thenAnswer(i -> {
            ResourceEntity row = i.getArgument(0);
            registered.put(row.getResourceType() + ":" + row.getResourceId(), row);
            return row;
        });
        // Plain Mockito tests do not start Spring, which normally injects SnowFlake.
        // Scope the deterministic ID generator to this test and restore it afterwards.
        AtomicLong sequence = new AtomicLong(1000L);
        ids = mockStatic(IDUtils.class);
        ids.when(IDUtils::snowID).thenAnswer(invocation -> sequence.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        if (ids != null) ids.close();
    }

    @Test
    void registersExistingSeedWithoutSessionAndDoesNotOverwriteOnRestart() {
        CoreDatasource source = new CoreDatasource();
        source.setId(DemoResourceBootstrap.SOURCE);
        source.setCreateBy("1");
        source.setPid(0L);
        source.setName("Demo");
        source.setType("mysql");
        when(sources.findById(source.getId())).thenReturn(Optional.of(source));
        CoreDatasetGroup folder = dataset(DemoResourceBootstrap.DATASET_FOLDER, 1715053891346L, 0L, "folder");
        CoreDatasetGroup orders = dataset(DemoResourceBootstrap.ORDERS, 1715053840020L, folder.getId(), "dataset");
        when(datasets.findById(folder.getId())).thenReturn(Optional.of(folder));
        when(datasets.findById(orders.getId())).thenReturn(Optional.of(orders));
        bootstrap.reconcile();
        assertEquals(3, registered.size());
        assertTrue(registered.values().stream().allMatch(resource -> resource.getId() != null && resource.getId() > 0));
        assertEquals(3L, registered.values().stream().map(ResourceEntity::getId).distinct().count());
        ResourceEntity row = registered.get("dataset:" + orders.getId());
        assertEquals(1L, row.getOrganizationId());
        assertEquals(1L, row.getOwnerId());
        assertEquals(folder.getId(), row.getParentResourceId());
        assertTrue(row.isLeaf());
        bootstrap.reconcile();
        verify(resources, times(3)).save(any(ResourceEntity.class));
        verify(policy, times(3)).bump();
        ids.verify(IDUtils::snowID, times(3));
    }

    @Test
    void neverAdoptsExistingForeignCatalogOrMovedSeed() {
        ResourceEntity foreign = new ResourceEntity();
        foreign.setOrganizationId(42L);
        foreign.setResourceType("dataset");
        foreign.setResourceId(DemoResourceBootstrap.DATASET_FOLDER);
        foreign.setLeaf(false);
        registered.put("dataset:" + DemoResourceBootstrap.DATASET_FOLDER, foreign);
        CoreDatasetGroup folder = dataset(DemoResourceBootstrap.DATASET_FOLDER, 1715053891346L, 0L, "folder");
        CoreDatasetGroup orders = dataset(DemoResourceBootstrap.ORDERS, 1715053840020L, folder.getId(), "dataset");
        when(datasets.findById(folder.getId())).thenReturn(Optional.of(folder));
        when(datasets.findById(orders.getId())).thenReturn(Optional.of(orders));
        bootstrap.reconcile();
        assertEquals(1, registered.size());
        assertEquals(42L, foreign.getOrganizationId());
        verify(resources, never()).save(any(ResourceEntity.class));
        verify(policy, never()).bump();
    }

    @Test
    void repairsUnassignedAdminOwnedSeedWithoutChangingOwner() {
        CoreDatasetGroup folder = dataset(DemoResourceBootstrap.DATASET_FOLDER, 1715053891346L, 0L, "folder");
        CoreDatasetGroup orders = dataset(DemoResourceBootstrap.ORDERS, 1715053840020L, folder.getId(), "dataset");
        when(datasets.findById(folder.getId())).thenReturn(Optional.of(folder));
        when(datasets.findById(orders.getId())).thenReturn(Optional.of(orders));
        ResourceEntity legacy = new ResourceEntity();
        legacy.setResourceType("dataset");
        legacy.setResourceId(folder.getId());
        legacy.setOwnerId(1L);
        legacy.setParentResourceId(0L);
        legacy.setLeaf(false);
        registered.put("dataset:" + folder.getId(), legacy);
        bootstrap.reconcile();
        assertEquals(1L, legacy.getOrganizationId());
        assertEquals(1L, legacy.getOwnerId());
        assertNull(legacy.getParentResourceId());
        assertEquals(1L, registered.get("dataset:" + orders.getId()).getOrganizationId());
        verify(policy, times(2)).bump();
        ids.verify(IDUtils::snowID, times(1));
    }

    @Test
    void neverClaimsUnassignedCatalogOwnedByAnotherUser() {
        CoreDatasetGroup folder = dataset(DemoResourceBootstrap.DATASET_FOLDER, 1715053891346L, 0L, "folder");
        when(datasets.findById(folder.getId())).thenReturn(Optional.of(folder));
        ResourceEntity legacy = new ResourceEntity();
        legacy.setResourceType("dataset");
        legacy.setResourceId(folder.getId());
        legacy.setOwnerId(99L);
        legacy.setLeaf(false);
        registered.put("dataset:" + folder.getId(), legacy);
        bootstrap.reconcile();
        assertNull(legacy.getOrganizationId());
        verify(resources, never()).save(any(ResourceEntity.class));
    }

    private static CoreDatasetGroup dataset(long id, long created, long parent, String type) {
        CoreDatasetGroup row = new CoreDatasetGroup();
        row.setId(id);
        row.setCreateTime(created);
        row.setCreateBy("1");
        row.setPid(parent);
        row.setNodeType(type);
        row.setName("official sample");
        return row;
    }
}
