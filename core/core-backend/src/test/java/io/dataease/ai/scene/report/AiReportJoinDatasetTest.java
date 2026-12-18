package io.dataease.ai.scene.report;

import io.dataease.ai.scene.report.AiReportDetailJoinService.Request;
import io.dataease.ai.scene.report.AiReportDetailJoinService.Side;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan.Filter;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.enterprise.security.EnterpriseIdentityContext.Identity;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class AiReportJoinDatasetTest extends MessageSourceTestSupport {
    private static final Side LEFT = new Side("1", "11", List.of("11", "12"), null);
    private static final Side RIGHT = new Side("2", "21", List.of("21", "22"), null);

    static DatasetGroupInfoDTO source(long id, long sourceId) {
        var table = new DatasetTableDTO();
        table.setId(id * 100);
        table.setDatasourceId(sourceId);
        table.setName("T" + id);
        table.setTableName(table.getName());
        table.setInfo("{\"table\":\"T" + id + "\"}");
        table.setType("db");
        var root = new UnionDTO();
        root.setCurrentDs(table);
        var dataset = new DatasetGroupInfoDTO();
        dataset.setNodeType("dataset");
        dataset.setId(id);
        dataset.setUnion(List.of(root));
        dataset.setAllFields(List.of(1, 2, 3).stream().map(index -> {
            var field = new DatasetTableFieldDTO();
            field.setDatasetGroupId(id);
            field.setDatasetTableId(table.getId());
            field.setId(id * 10 + index);
            field.setOriginName("col" + index);
            field.setName("字段" + index);
            field.setChecked(true);
            field.setExtField(0);
            field.setDeType(index == 1 ? 0 : 2);
            field.setDeExtractType(field.getDeType());
            field.setGroupType(index == 1 ? "d" : "q");
            field.setDataeaseName("old" + index);
            return field;
        }).toList());
        return dataset;
    }

    @Test void editableJoinUsesFreshNativeIdsAndOnlyTheRequestedColumns() {
        var ids = new AtomicLong(1000);
        for (String mode : List.of("inner", "left")) {
            var left = source(1, 7);
            var right = source(2, 7);
            var joined = AiReportJoinDataset.build("测试", new Request(LEFT, RIGHT, mode, true),
                    left, right, ids::incrementAndGet);
            assertNull(joined.getId());
            assertNull(joined.getUnionSql());
            assertEquals("union", joined.getType());
            assertEquals(4, joined.getAllFields().size());
            assertEquals(4L, joined.getAllFields().stream().map(DatasetTableFieldDTO::getId).distinct().count());
            assertEquals(4L, joined.getAllFields().stream().map(DatasetTableFieldDTO::getName).distinct().count());
            var root = joined.getUnion().getFirst();
            var child = root.getChildrenDs().getFirst();
            var relation = child.getUnionToParent();
            assertEquals(mode, relation.getUnionType());
            var pair = relation.getUnionFields().getFirst();
            assertSame(root.getCurrentDsFields().getFirst(), pair.getParentField());
            assertSame(child.getCurrentDsFields().getFirst(), pair.getCurrentField());
            for (var node : List.of(root, child)) {
                assertTrue(node.getCurrentDs().getId() > 1000);
                for (var field : node.getCurrentDsFields()) {
                    assertTrue(field.getId() > 1000);
                    assertEquals(node.getCurrentDs().getId(), field.getDatasetTableId());
                    assertNull(field.getDataeaseName());
                    assertNull(field.getDatasetGroupId());
                }
            }
            assertEquals("old1", left.getAllFields().getFirst().getDataeaseName());
            assertEquals(3, right.getAllFields().size());
        }
    }

    @Test void neverDropsFiltersRestrictionsOrAnExistingJoin() {
        var ids = new AtomicLong(1000);
        var left = source(1, 7);
        var right = source(2, 7);
        var q = new Request(LEFT, RIGHT, "inner", true);
        var filtered = new Side("1", "11", LEFT.fields(), List.of(new Filter("12", "gt", "50")));
        for (var bad : List.of(new Request(filtered, RIGHT, "inner", true),
                new Request(LEFT, RIGHT, "full", true), new Request(LEFT, RIGHT, "inner", false),
                new Request(LEFT, LEFT, "left", true))) {
            assertThrows(AiErrors.Failure.class, () -> AiReportJoinDataset.build("T", bad, left, right, ids::incrementAndGet));
        }
        assertThrows(AiErrors.Failure.class, () -> AiReportJoinDataset.build("T", q, left, source(2, 8), ids::incrementAndGet));
        right.getAllFields().getFirst().setDesensitized(true);
        assertThrows(AiErrors.Failure.class, () -> AiReportJoinDataset.build("T", q, left, right, ids::incrementAndGet));
        right.getAllFields().getFirst().setDesensitized(false);
        right.getUnion().getFirst().setChildrenDs(List.of(new UnionDTO()));
        assertThrows(AiErrors.Failure.class, () -> AiReportJoinDataset.build("T", q, left, right, ids::incrementAndGet));
    }

    @Test void separatePermissionsAndInputBoundaries() {
        var q = new Request(LEFT, RIGHT, "inner", true);
        var nativePlan = new AiReportJoinPlanService.Plan("native", q);
        var user = new Identity(1L, 2L, false, false, "s", true);
        var admin = new Identity(1L, 2L, false, true, "s", true);
        assertFalse(AiReportJoinPlanService.eligible(nativePlan, user));
        assertTrue(AiReportJoinPlanService.eligible(nativePlan, admin));
        assertFalse(AiReportJoinPlanService.eligible(new AiReportJoinPlanService.Plan("bounded", q), admin));
        assertThrows(AiErrors.Failure.class, () -> AiReportJoinPlanService.checkedName("<script>"));
        assertEquals("台账", AiReportJoinPlanService.checkedName(" 台账 "));
    }
}
