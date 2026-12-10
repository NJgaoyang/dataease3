package io.dataease.chart.manage;

import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CanvasChartMetadataSelectionTest {
    @Test void emptyCanvasDoesNotLoadChartOrDatasetMetadata() {
        var manage = new ChartViewManege();
        var core = mock(CoreChartViewRepository.class);
        var snapshots = mock(SnapshotCoreChartViewRepository.class);
        var fields = mock(CoreDatasetTableFieldRepository.class);
        ReflectionTestUtils.setField(manage, "coreChartViewRepository", core);
        ReflectionTestUtils.setField(manage, "snapshotCoreChartViewRepository", snapshots);
        ReflectionTestUtils.setField(manage, "coreDatasetTableFieldRepository", fields);
        assertTrue(manage.listBySceneId(1L, "core", Set.of()).isEmpty());
        assertTrue(manage.listBySceneId(1L, "snapshot", Set.of()).isEmpty());
        verifyNoInteractions(core, snapshots, fields);
    }

    @Test void removedChartsAreFilteredBeforeJsonParsingAndDatasetFieldLookup() {
        var manage = spy(new ChartViewManege());
        var core = mock(CoreChartViewRepository.class);
        var fields = mock(CoreDatasetTableFieldRepository.class);
        ReflectionTestUtils.setField(manage, "coreChartViewRepository", core);
        ReflectionTestUtils.setField(manage, "coreDatasetTableFieldRepository", fields);
        var visible = new CoreChartView();
        visible.setId(11L);
        var removed = new CoreChartView();
        removed.setId(12L);
        removed.setTableId(99L);
        when(core.findBySceneIdAndIdIn(1L,Set.of(11L))).thenReturn(List.of(visible, removed));
        var dto = new ChartViewDTO();
        dto.setId(11L);
        doReturn(List.of(dto)).when(manage).transChart(List.of(visible));
        assertEquals(List.of(dto), manage.listBySceneId(1L, "core", Set.of(11L)));
        verify(manage).transChart(List.of(visible));
        verify(core,never()).findBySceneId(1L);
        verifyNoInteractions(fields);
    }
}
