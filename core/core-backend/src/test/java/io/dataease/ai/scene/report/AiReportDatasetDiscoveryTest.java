package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.permissions.auth.vo.PermissionValVO;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.enterprise.security.DataPolicyRevision;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.model.BusiNodeVO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportDatasetDiscoveryTest extends MessageSourceTestSupport {
    private final CoreDatasetGroupRepository datasets = mock(CoreDatasetGroupRepository.class);
    private final DatasetGroupManage groups = mock(DatasetGroupManage.class);
    private final ResourceRepository catalog = mock(ResourceRepository.class);
    private final DatasetTableFieldManage fields = mock(DatasetTableFieldManage.class);
    private final VisualizationResourceGuard guard = mock(VisualizationResourceGuard.class);
    private final ResourceAuthorizationService auth = mock(ResourceAuthorizationService.class);
    private final DataPolicyRevision revisions = mock(DataPolicyRevision.class);
    private final AiReportCreateScene scene = new AiReportCreateScene(datasets, groups, fields, guard, auth,
            revisions, mock(ChartViewManege.class));

    private static BusiNodeVO node(long id) {
        var node = new BusiNodeVO();
        node.setId(id);
        node.setName("数据集" + id);
        node.setLeaf(true);
        return node;
    }

    private static ResourceEntity resource(long id, long organization) {
        var resource = new ResourceEntity();
        resource.setResourceType("dataset");
        resource.setResourceId(id);
        resource.setOrganizationId(organization);
        resource.setLeaf(true);
        return resource;
    }

    private static DatasetTableFieldDTO field(long id) {
        var field = new DatasetTableFieldDTO();
        field.setDatasetGroupId(220L);
        field.setId(id);
        field.setName("column" + id);
        field.setChecked(true);
        field.setExtField(0);
        field.setDeType(3);
        return field;
    }

    @Test void includesLateDatasetButStillChecksUseGrantOrganizationAndLeaf() {
        var nodes = IntStream.rangeClosed(1, 220).mapToObj(AiReportDatasetDiscoveryTest::node).toList();
        var folder = node(999);
        folder.setLeaf(false);
        folder.setChildren(nodes);
        var usable = new PermissionValVO(AuthEnum.USER.getWeight(), 0);
        var readable = new PermissionValVO(AuthEnum.READ.getWeight(), 0);
        when(groups.tree(any())).thenReturn(List.of(folder));
        when(auth.currentBusinessPermissions(eq(BusiResourceEnum.DATASET), anyCollection()))
                .thenReturn(Map.of(1L, readable, 2L, usable, 3L, usable, 220L, usable));
        var directory = resource(3L, 2L);
        directory.setLeaf(false);
        when(catalog.findByResourceTypeAndOrganizationId("dataset", 2L))
                .thenReturn(List.of(resource(1L, 2L), resource(2L, 3L), directory, resource(220L, 2L)));
        ReflectionTestUtils.setField(scene, "datasetCatalog", catalog);
        try (var identity = mockStatic(EnterpriseIdentityContext.class)) {
            identity.when(EnterpriseIdentityContext::requireVerifiedActor)
                    .thenReturn(new EnterpriseIdentityContext.Identity(1L, 2L, true, false, "session", true));
            var result = scene.resources();
            assertEquals(1, result.size());
            assertEquals("220", result.getFirst().id());
            when(revisions.current()).thenReturn(7L, 8L);
            assertThrows(AiErrors.Failure.class, scene::resources);
        }
        verifyNoInteractions(fields);
    }

    @Test void ranksAllAuthorizedPhysicalFieldsAndOnlyConfirmedAliasesWithinAPage() {
        var dataset = new CoreDatasetGroup();
        dataset.setId(220L);
        dataset.setNodeType("dataset");
        dataset.setName("设备");
        when(datasets.findAllById(any())).thenReturn(List.of(dataset));
        var candidates = new ArrayList<DatasetTableFieldDTO>();
        for (int i = 1; i <= 65; i++) candidates.add(field(i));
        var late = field(66);
        late.setSemanticConfirmed(true);
        late.setSemanticBusinessName("租金");
        late.setSemanticAliases("应收租金，实收租金");
        candidates.add(late);
        var hidden = field(67);
        hidden.setDesensitized(true);
        hidden.setName("密级");
        candidates.add(hidden);
        var unconfirmed = field(68);
        unconfirmed.setSemanticAliases("待定");
        candidates.add(unconfirmed);
        when(fields.listFieldsWithPermissions(220L)).thenReturn(candidates);
        when(revisions.current()).thenReturn(7L);
        try (var identity = mockStatic(EnterpriseIdentityContext.class)) {
            identity.when(EnterpriseIdentityContext::requireVerifiedActor)
                    .thenReturn(new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true));
            var page = scene.recommendPage("查询实收租金、密级、待定", List.of("220"), "7");
            assertEquals("7", page.revision());
            assertEquals(1, page.matches().size());
            assertEquals(List.of("实收租金"), page.matches().getFirst().matched());
            verify(guard, times(2)).dataset(220L, AuthEnum.USER);
            verify(guard, times(2)).dataset(220L, AuthEnum.READ);
            verify(auth, times(2)).requireReferenceOrganization(BusiResourceEnum.DATASET, 220L, 2L);
            when(revisions.current()).thenReturn(7L, 8L);
            assertThrows(AiErrors.Failure.class, () -> scene.recommendPage("租金", List.of("220"), "7"));
        }
    }

    @Test void rejectsStaleDuplicateOversizedOrUnauthorizedPageBeforeFieldReads() {
        when(revisions.current()).thenReturn(7L);
        assertThrows(AiErrors.Failure.class, () -> scene.recommendPage("查询", List.of("220"), "6"));
        assertThrows(AiErrors.Failure.class, () -> scene.recommendPage("查询", List.of("1", "1"), null));
        var ids = IntStream.rangeClosed(1, 33).mapToObj(Integer::toString).toList();
        assertThrows(AiErrors.Failure.class, () -> scene.recommendPage("查询", ids, null));
        try (var identity = mockStatic(EnterpriseIdentityContext.class)) {
            identity.when(EnterpriseIdentityContext::requireVerifiedActor)
                    .thenReturn(new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true));
            doThrow(AiErrors.error("forbidden")).when(guard).dataset(2L, AuthEnum.USER);
            assertThrows(AiErrors.Failure.class, () -> scene.recommendPage("查询", List.of("1", "2"), null));
        }
        verifyNoInteractions(datasets, fields);
    }

    @Test void mergingEachPagesTopFiveMatchesAFullRanking() {
        var candidates = IntStream.rangeClosed(1, 260).mapToObj(i ->
                new AiReportDatasetRanker.Candidate(Integer.toString(i), "来源" + i,
                        i == 260 ? List.of("出租率", "实际收款额") : List.of("出租率"))).toList();
        var selected = new ArrayList<AiReportDatasetRanker.Match>();
        for (int i = 0; i < candidates.size(); i += AiReportDatasetRanker.PAGE_SIZE) {
            var page = candidates.subList(i, Math.min(i + AiReportDatasetRanker.PAGE_SIZE, candidates.size()));
            selected.addAll(AiReportDatasetRanker.rank("出租率和实际收款额", page));
        }
        var result = AiReportDatasetRanker.top(selected);
        assertEquals(AiReportDatasetRanker.rank("出租率和实际收款额", candidates), result);
        assertEquals("260", result.getFirst().id());
    }
}
