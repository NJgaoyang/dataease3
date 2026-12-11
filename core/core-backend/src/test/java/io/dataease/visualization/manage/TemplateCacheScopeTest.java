package io.dataease.visualization.manage;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.template.dao.auto.entity.VisualizationTemplateExtendData;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TemplateCacheScopeTest extends MessageSourceTestSupport {
    @Test void cacheLookupRequiresExactCanvasAndChartPair() {
        var repository = mock(VisualizationTemplateExtendDataRepository.class);
        var manage = new VisualizationTemplateExtendDataManage();
        ReflectionTestUtils.setField(manage, "extendDataRepository", repository);
        var row = new VisualizationTemplateExtendData();
        row.setDvId(10L);
        row.setViewId(20L);
        row.setViewDetails("{}");
        when(repository.findByDvIdAndViewId(10L, 20L)).thenReturn(List.of(row));
        var view = new ChartViewDTO();
        view.setId(20L);
        view.setSceneId(10L);
        assertSame(view, manage.getChartDataInfo(20L, view));
        view.setSceneId(11L);
        assertThrows(DEException.class, () -> manage.getChartDataInfo(20L, view));
        verify(repository, never()).findByViewId(any());
    }

    @Test void copyPublishedAndDraftSharesOneNewScopedSampleRow() {
        var repository = mock(VisualizationTemplateExtendDataRepository.class);
        var manage = new VisualizationTemplateExtendDataManage();
        ReflectionTestUtils.setField(manage, "extendDataRepository", repository);
        var source = new VisualizationTemplateExtendData();
        source.setId(100L);
        source.setDvId(10L);
        source.setViewId(20L);
        source.setViewDetails("{\"data\":{\"rows\":[[123]]}}");
        when(repository.findByDvIdAndViewId(10L, 20L)).thenReturn(List.of(source));
        var targetRows = new java.util.ArrayList<VisualizationTemplateExtendData>();
        when(repository.findByDvIdAndViewId(11L, 30L)).thenAnswer(i -> List.copyOf(targetRows));
        when(repository.saveAndFlush(any(VisualizationTemplateExtendData.class))).thenAnswer(i -> {
            VisualizationTemplateExtendData saved = i.getArgument(0);
            targetRows.add(saved);
            return saved;
        });
        var charts = mock(io.dataease.chart.dao.auto.mapper.CoreChartViewRepository.class);
        var drafts = mock(io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository.class);
        var sourceChart = new io.dataease.dao.auto.entity.CoreChartView();
        sourceChart.setId(20L);
        sourceChart.setSceneId(10L);
        sourceChart.setDataFrom("template");
        when(charts.findBySceneId(10L)).thenReturn(List.of(sourceChart));
        var sourceDraft = new io.dataease.visualization.dao.auto.entity.SnapshotCoreChartView();
        sourceDraft.setId(20L);
        sourceDraft.setSceneId(10L);
        sourceDraft.setDataFrom("template");
        when(drafts.findBySceneId(10L)).thenReturn(List.of(sourceDraft));
        var copier = new io.dataease.chart.manage.ChartViewManege();
        ReflectionTestUtils.setField(copier, "coreChartViewRepository", charts);
        ReflectionTestUtils.setField(copier, "snapshotCoreChartViewRepository", drafts);
        ReflectionTestUtils.setField(copier, "templateExtendDataManage", manage);
        try (var ids = mockStatic(io.dataease.utils.IDUtils.class)) {
            ids.when(io.dataease.utils.IDUtils::snowID).thenReturn(101L);
            copier.viewCopyWithDv(10L, 11L, 10L, "core");
            copier.viewCopyWithDv(10L, 11L, 10L, "snapshot");
        }
        assertEquals(1, targetRows.size());
        var target = targetRows.getFirst();
        assertEquals(101L, target.getId());
        assertEquals(11L, target.getDvId());
        assertEquals(30L, target.getViewId());
        assertEquals(source.getViewDetails(), target.getViewDetails());
        assertEquals(10L, source.getDvId());
        var view = new ChartViewDTO();
        view.setId(30L);
        view.setSceneId(11L);
        assertNotNull(manage.getChartDataInfo(30L, view).getData());
        verify(repository, times(1)).saveAndFlush(any(VisualizationTemplateExtendData.class));
        verify(repository, never()).findByViewId(any());
    }

    @Test void missingSourceOrConflictingDestinationNeverFallsBackToAnotherCanvas() {
        var repository = mock(VisualizationTemplateExtendDataRepository.class);
        var manage = new VisualizationTemplateExtendDataManage();
        ReflectionTestUtils.setField(manage, "extendDataRepository", repository);
        assertThrows(DEException.class, () -> manage.copyChartData(10L, 20L, 11L, 30L, 10L));
        var source = new VisualizationTemplateExtendData();
        source.setId(100L);
        source.setViewDetails("{}");
        var unrelated = new VisualizationTemplateExtendData();
        unrelated.setCopyFrom("999");
        when(repository.findByDvIdAndViewId(10L, 20L)).thenReturn(List.of(source));
        when(repository.findByDvIdAndViewId(11L, 30L)).thenReturn(List.of(unrelated));
        assertThrows(DEException.class, () -> manage.copyChartData(10L, 20L, 11L, 30L, 10L));
        verify(repository, never()).saveAndFlush(any());
        verify(repository, never()).findByViewId(any());
    }
}
