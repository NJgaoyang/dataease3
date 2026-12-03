package io.dataease.enterprise.security;

import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChartExportIdentityTest {
    @Test void requestCannotSubstituteAnotherCanvasOrDataset(){
        var request=new ChartExcelRequest();
        var chart=new ChartViewDTO();chart.setId(1L);chart.setSceneId(2L);chart.setTableId(3L);
        request.setViewInfo(chart);request.setViewId("1");request.setDvId("2");
        assertTrue(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,3L));
        assertFalse(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,4L));
        request.setDvId("9");
        assertFalse(VisualizationResourceGuard.matchesExportIdentity(request,1L,2L,3L));
    }
}
