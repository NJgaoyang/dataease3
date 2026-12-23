package io.dataease.enterprise.security;

import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartExtRequest;
import io.dataease.utils.JsonUtil;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ChartExportIdentityTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void requestCannotSubstituteAnotherCanvasOrDataset(){
        var request=new ChartExcelRequest();
        var chart=new ChartViewDTO();chart.setId(1L);chart.setSceneId(2L);chart.setTableId(3L);
        request.setViewInfo(chart);request.setViewId("1");request.setDvId("2");
        assertTrue(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,3L));
        assertFalse(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,4L));
        request.setDvId("9");
        assertFalse(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,3L));
    }

    @Test void rechecksEveryPublishedSheetOnDownload() {
        var canvas = new DataVisualizationInfo();
        canvas.setType("dashboard");
        canvas.setId(11L);
        canvas.setOrgId(20L);
        canvas.setStatus(1);
        canvas.setComponentData("""
                [{"component":"DeTabs","propValue":[
                    {"componentData":[{"component":"UserView","id":"1"}]},
                    {"componentData":[{"component":"Group","propValue":[{"component":"UserView","id":"2"}]}]},
                    {"hidden":true,"componentData":[{"component":"UserView","id":"3"}]},
                    {"componentData":[{"component":"UserView","id":"4","innerType":"rich-text"},
                        {"component":"UserView","id":"5","innerType":"picture-group"},
                        {"component":"UserView","id":"6","dashboardHidden":true},
                        {"component":"UserView","id":"7","isShow":false},
                        {"component":"UserView","id":"8","category":"hidden"}]}
                ]}]
                """);
        assertEquals(java.util.Set.of(1L, 2L),
                io.dataease.visualization.utils.VisualizationUtils.visibleExportChartIds(canvas.getComponentData()));
        var charts = mock(CoreChartViewRepository.class);
        var canvases = mock(io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository.class);
        when(canvases.findById(11L)).thenReturn(Optional.of(canvas));
        var views = new java.util.ArrayList<CoreChartView>();
        var sheets = new java.util.ArrayList<ChartExcelRequest.SheetRequest>();
        for (long id : List.of(1L, 2L)) {
            var chart = new CoreChartView();
            chart.setSceneId(11L);
            chart.setId(id);
            chart.setTableId(100L + id);
            views.add(chart);
            var sheet = new ChartExcelRequest.SheetRequest();
            sheet.setViewId(id);
            sheet.setTableId(chart.getTableId());
            sheet.setChartExtRequest(new ChartExtRequest());
            sheets.add(sheet);
        }
        when(charts.findById(1L)).thenReturn(Optional.of(views.getFirst()));
        when(charts.findBySceneIdAndIdIn(eq(11L), anyCollection())).thenReturn(views);
        var request = new ChartExcelRequest();
        var anchor = new ChartViewDTO();
        anchor.setId(1L);
        anchor.setTableId(101L);
        anchor.setSceneId(11L);
        request.setViewInfo(anchor);
        request.setViewId("1");
        request.setDvId("11");
        request.setSheets(sheets);
        var users = mock(io.dataease.enterprise.repository.UserRepository.class);
        var user = mock(io.dataease.enterprise.domain.UserEntity.class);
        when(user.isEnabled()).thenReturn(true);
        when(users.findById(9L)).thenReturn(Optional.of(user));
        var access = mock(EnterpriseAccessService.class);
        when(access.hasOrganization(9L, 20L)).thenReturn(true);
        when(access.forbidden()).thenReturn(DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"));
        var authorization = mock(io.dataease.enterprise.service.ResourceAuthorizationService.class);
        var service = new EnterpriseExportSecurityService(users, access, authorization, charts, canvases);
        var task = new io.dataease.dao.auto.entity.CoreExportTask();
        task.setUserId(9L);
        task.setOrganizationId(20L);
        task.setExportFromType("chart");
        task.setExportFrom(1L);
        task.setParams(JsonUtil.toJSONString(request).toString());
        when(authorization.checkFor(eq(9L), eq(20L), any())).thenReturn(true);
        assertDoesNotThrow(() -> service.require(task, 9L, 20L));
        when(authorization.checkFor(eq(9L), eq(20L), any())).thenAnswer(call ->
                !Long.valueOf(102L).equals(call.getArgument(2, io.dataease.api.permissions.auth.dto.BusiPerCheckDTO.class).getId()));
        assertThrows(DEException.class, () -> service.require(task, 9L, 20L));
        sheets.getLast().setTableId(101L);
        assertThrows(DEException.class, () -> VisualizationResourceGuard.exportDatasets(request, canvas, charts));
        sheets.getLast().setViewId(3L);
        assertThrows(DEException.class, () -> VisualizationResourceGuard.exportDatasets(request, canvas, charts));
        sheets.getLast().setViewId(1L);
        assertThrows(DEException.class, () -> VisualizationResourceGuard.exportDatasets(request, canvas, charts));
    }
}
