package io.dataease.visualization.manage;

import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.template.dao.auto.entity.VisualizationTemplateExtendData;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TemplateCacheScopeTest {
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
}
