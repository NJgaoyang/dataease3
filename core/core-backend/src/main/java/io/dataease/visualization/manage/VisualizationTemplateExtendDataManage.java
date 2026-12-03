package io.dataease.visualization.manage;

import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import io.dataease.utils.JsonUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class VisualizationTemplateExtendDataManage {
    @Resource
    private VisualizationTemplateExtendDataRepository extendDataRepository;

    /** The caller authorizes the chart; bind cached data to the same canvas and view. */
    public ChartViewDTO getChartDataInfo(Long viewId, ChartViewDTO view) {
        if (view == null || viewId == null || viewId <= 0 || !Objects.equals(viewId, view.getId())
                || view.getSceneId() == null || view.getSceneId() <= 0)
            throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        var rows = extendDataRepository.findByDvIdAndViewId(view.getSceneId(), viewId);
        if (rows.size() != 1)
            throw DEException.of(ErrorCategory.NOT_FOUND, "i18n_error_not_found");
        ChartViewDTO template = JsonUtil.parseObject(rows.get(0).getViewDetails(), ChartViewDTO.class);
        if (template == null)
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        view.setData(template.getData());
        return view;
    }
}
