package io.dataease.ai.scene.report;

import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.api.chart.ChartDataApi;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.chart.manage.ChartViewQueryManage;
import io.dataease.dao.auto.entity.CoreDatasetTableField;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiReportFormulaPreviewTest extends MessageSourceTestSupport {
    private static final String EXPRESSION = "SUM([101])/NULLIF(COUNT([101]),0)";

    private static DatasetTableFieldDTO physical() {
        var field = new DatasetTableFieldDTO();
        field.setId(101L);
        field.setDatasetGroupId(19L);
        field.setChecked(true);
        field.setDataeaseName("sales_amount");
        field.setName("销售额");
        field.setExtField(0);
        field.setDeType(3);
        field.setGroupType("q");
        return field;
    }

    private static ChartViewDTO chart() {
        var view = new ChartViewDTO();
        view.setId(1001L);
        view.setTableId(19L);
        view.setType("indicator");
        view.setDataFrom("dataset");
        view.setIsPlugin(false);
        view.setTitle("平均销售额");
        view.setXAxis(List.of());
        view.setYAxis(List.of(AiReportDraftService.calculatedAxis(
                new AiReportPlan.Calculation("平均销售额", EXPRESSION), 1002L, 1001L, 19L)));
        return view;
    }

    @Test void onlyServerBoundPreviewMaySupplyEphemeralMetrics() {
        var regular = chart();
        var stored = List.of(physical());
        var preview = AiReportPreviewFields.bind(regular, regular.getYAxis());
        regular.getYAxis().getFirst().setOriginName("SUM([999])");
        regular.getYAxis().getFirst().setAiFormulaTicket("not-an-authority");
        assertTrue(AiReportPreviewFields.resolve(regular, 19L, 1001L, stored).isEmpty());
        var resolved = AiReportPreviewFields.resolve(preview, 19L, 1001L, stored);
        assertEquals(EXPRESSION, resolved.getFirst().getOriginName());
        assertEquals(1, stored.size());
        assertThrows(AiErrors.Failure.class, () -> AiReportPreviewFields.resolve(preview, 20L, 1001L, stored));
        assertThrows(AiErrors.Failure.class, () -> AiReportPreviewFields.resolve(preview, 19L, 1002L, stored));
        assertThrows(IllegalArgumentException.class, () -> AiReportPreviewFields.resolve(preview, 19L, 1001L, List.of()));
        var collision = physical();
        collision.setId(1002L);
        assertThrows(AiErrors.Failure.class, () -> AiReportPreviewFields.resolve(preview, 19L, 1001L,
                List.of(physical(), collision)));
        preview.setIsExcelExport(true);
        assertThrows(AiErrors.Failure.class, () -> AiReportPreviewFields.resolve(preview, 19L, 1001L, stored));
    }

    @Test void nativeQueryRejectsFilteredOrMaskedPreviewMetricBeforeRendering() {
        var view = chart();
        var preview = AiReportPreviewFields.bind(view, view.getYAxis());
        var manager = new ChartViewQueryManage();
        var groups = mock(CoreDatasetGroupRepository.class);
        var fields = mock(CoreDatasetTableFieldRepository.class);
        var permission = mock(PermissionManage.class);
        ReflectionTestUtils.setField(manager, "coreDatasetGroupRepository", groups);
        ReflectionTestUtils.setField(manager, "coreDatasetTableFieldRepository", fields);
        ReflectionTestUtils.setField(manager, "permissionManage", permission);
        when(groups.existsById(19L)).thenReturn(true);
        var source = new CoreDatasetTableField();
        BeanUtils.copyProperties(physical(), source);
        when(fields.findAll(org.mockito.ArgumentMatchers.<Specification<CoreDatasetTableField>>any()))
                .thenReturn(List.of(source));
        when(fields.findByChartId(1001L)).thenReturn(List.of());
        when(permission.filterColumnPermissions(anyList(), anyMap(), eq(19L), isNull()))
                .thenAnswer(call -> {
                    List<DatasetTableFieldDTO> candidates = call.getArgument(0);
                    assertEquals(2, candidates.size());
                    assertEquals(EXPRESSION, candidates.getLast().getOriginName());
                    return List.of(candidates.getFirst());
                }).thenAnswer(call -> {
                    List<DatasetTableFieldDTO> candidates = call.getArgument(0);
                    Map<String, ?> masks = call.getArgument(1);
                    masks.put(candidates.getLast().getDataeaseName(), null);
                    return candidates;
                });
        assertThrows(DEException.class, () -> manager.listByDQ(19L, 1001L, preview));
        assertThrows(DEException.class, () -> manager.listByDQ(19L, 1001L, preview));
        verify(permission, times(2)).filterColumnPermissions(anyList(), anyMap(), eq(19L), isNull());
        verify(fields, never()).save(any(CoreDatasetTableField.class));
    }

    @Test void validationPrecedesNativeQueryAndRevocationPreventsDelivery() throws Exception {
        var access = mock(AiAccess.class);
        when(access.capture()).thenReturn(new AiAccess.Identity(1L, 2L, null, null, "family"));
        var policy = mock(QueryPolicyGuard.class);
        var snapshot = new QueryPolicyGuard.Snapshot(4L, null, null);
        when(policy.capture()).thenReturn(snapshot);
        var charts = mock(ChartDataApi.class);
        var drafts = mock(AiReportDraftService.class);
        var input = new AiReportDraftService.Create("s", "e", "c", "d", "0", "{}", List.of());
        var request = new AiReportPreviewService.Request(input, 0);
        when(drafts.prepare(input, false)).thenAnswer(call -> {
            var prepared = new DataVisualizationBaseRequest();
            prepared.setCanvasViewInfo(new LinkedHashMap<>(Map.of(1001L, chart())));
            return prepared;
        });
        when(charts.getData(any())).thenAnswer(call -> {
            ChartViewDTO view = call.getArgument(0);
            assertEquals(50, view.getResultCount());
            assertNull(view.getSceneId());
            assertEquals(EXPRESSION, DatasetUtils.getDecode(view.getYAxis().getFirst().getOriginName()));
            var resolved = AiReportPreviewFields.resolve(view, 19L, 1001L, List.of(physical()));
            var metric = resolved.getFirst();
            assertEquals(EXPRESSION, metric.getOriginName());
            view.setData(Map.of("fields", resolved, "tableRow", List.of(Map.of(metric.getDataeaseName(), "35.42"))));
            return view;
        });
        var service = new AiReportPreviewService(drafts, charts, policy, access, new AiReportQueryAdmission());
        assertEquals(List.of(List.of("35.42")), service.preview(request).rows());
        var order = inOrder(drafts, charts, policy);
        order.verify(drafts).validateNativeFormula(any());
        order.verify(policy).requireCurrent(snapshot, 19L);
        order.verify(charts).getData(any());
        order.verify(policy).requireCurrent(snapshot, 19L);
        order.verify(drafts).verifyRead(input);
        order.verify(policy).requireCurrent(snapshot, 19L);

        doNothing().doThrow(AiErrors.error("scope_changed")).when(policy).requireCurrent(snapshot, 19L);
        assertThrows(AiErrors.Failure.class, () -> service.preview(request));
        verify(charts, times(2)).getData(any());
        doThrow(AiErrors.error("invalid")).when(drafts).validateNativeFormula(any());
        assertThrows(AiErrors.Failure.class, () -> service.preview(request));
        verify(charts, times(2)).getData(any());
        verify(drafts, never()).create(any());
    }
}
