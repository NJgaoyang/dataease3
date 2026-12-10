package io.dataease.visualization.server;

import io.dataease.api.visualization.request.VisualizationLinkageRequest;
import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.security.VisualizationResourceGuard;
import io.dataease.exception.DEException;
import io.dataease.visualization.dao.auto.entity.SnapshotCoreChartView;
import io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository;
import io.dataease.visualization.manage.VisualizationDraftManage;
import io.dataease.visualization.manage.VisualizationLinkageManage;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class VisualizationAssociationBoundaryTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void inaccessibleDraftCannotReadLinkageMetadata() {
        var service = new VisualizationLinkageService();
        var guard = mock(VisualizationResourceGuard.class);
        var linkage = mock(VisualizationLinkageManage.class);
        ReflectionTestUtils.setField(service, "resourceGuard", guard);
        ReflectionTestUtils.setField(service, "visualizationLinkageManage", linkage);
        var request = new VisualizationLinkageRequest();
        request.setDvId(10L);
        request.setResourceTable("snapshot");
        request.setTargetViewIds(List.of("20"));
        doThrow(new SecurityException()).when(guard).canvas(10L, AuthEnum.MANAGE);
        assertThrows(SecurityException.class, () -> service.getViewLinkageGatherArray(request));
        verifyNoInteractions(linkage);
    }

    @Test void authorizedCanvasCannotModifyAnotherCanvasesChart() {
        var service = new VisualizationLinkageService();
        var draft = mock(VisualizationDraftManage.class);
        var charts = mock(SnapshotCoreChartViewRepository.class);
        ReflectionTestUtils.setField(service, "visualizationDraftManage", draft);
        ReflectionTestUtils.setField(service, "snapshotCoreChartViewRepository", charts);
        var chart = new SnapshotCoreChartView();
        chart.setSceneId(99L);
        when(charts.findById(20L)).thenReturn(Optional.of(chart));
        var request = new VisualizationLinkageRequest();
        request.setDvId(10L);
        request.setSourceViewId(20L);
        request.setActiveStatus(true);
        assertThrows(DEException.class, () -> service.updateLinkageActive(request));
        verify(charts, never()).updateLinkageActiveById(anyLong(), anyBoolean());
    }
}
