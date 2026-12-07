package io.dataease.enterprise.security;

import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.visualization.dao.auto.entity.SnapshotCoreChartView;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChartFieldLookupAuthorizationTest {
    private final CoreChartViewRepository charts = mock(CoreChartViewRepository.class);
    private final SnapshotCoreChartViewRepository drafts = mock(SnapshotCoreChartViewRepository.class);
    private final VisualizationResourceGuard guard = spy(new VisualizationResourceGuard(
            mock(DataVisualizationInfoRepository.class), charts, drafts, mock(ResourceAuthorizationService.class)));

    @Test
    void legacyFieldRequestUsesPersistedSceneAndStillRequiresDatasetAndCanvasAccess() {
        var chart = new CoreChartView();
        chart.setSceneId(10L);
        chart.setTableId(20L);
        when(charts.findById(30L)).thenReturn(Optional.of(chart));
        doReturn(null).when(guard).canvas(10L, AuthEnum.READ);

        assertEquals(30L, guard.authorizeFieldLookup(30L, null, 20L));
        verify(guard).dataset(20L, AuthEnum.READ);
        verify(guard).canvas(10L, AuthEnum.READ);
        assertThrows(DEException.class, () -> guard.authorizeFieldLookup(30L, 99L, 20L));
        doThrow(new SecurityException("denied")).when(guard).canvas(10L, AuthEnum.READ);
        assertThrows(SecurityException.class, () -> guard.authorizeFieldLookup(30L, null, 20L));
    }

    @Test
    void draftAndDatasetSwitchRequireManageAndUnstoredIdCannotReadChartFields() {
        var draft = new SnapshotCoreChartView();
        draft.setSceneId(10L);
        draft.setTableId(20L);
        when(drafts.findById(30L)).thenReturn(Optional.of(draft));
        doReturn(null).when(guard).canvas(10L, AuthEnum.MANAGE);
        assertEquals(30L, guard.authorizeFieldLookup(30L, null, 20L));
        verify(guard).canvas(10L, AuthEnum.MANAGE);
        assertNull(guard.authorizeFieldLookup(40L, null, 20L));

        var chart = new CoreChartView();
        chart.setSceneId(10L);
        chart.setTableId(20L);
        when(charts.findById(30L)).thenReturn(Optional.of(chart));
        assertEquals(30L, guard.authorizeFieldLookup(30L, null, 21L));
        verify(guard, times(2)).canvas(10L, AuthEnum.MANAGE);
        draft.setSceneId(99L);
        assertThrows(DEException.class, () -> guard.authorizeFieldLookup(30L, null, 20L));
    }
}
