package io.dataease.visualization.manage;

import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import io.dataease.utils.JsonUtil;
import io.dataease.utils.IDUtils;
import io.dataease.template.dao.auto.entity.VisualizationTemplateExtendData;
import org.springframework.transaction.annotation.Transactional;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class VisualizationTemplateExtendDataManage {
    @Resource
    private VisualizationTemplateExtendDataRepository extendDataRepository;

    /**
     * Copy only the exact source canvas/chart pair, after the caller has
     * authorized the source and allocated the destination chart. The published
     * and snapshot chart can share one sample record.
     */
    @Transactional
    public void copyChartData(Long sourceScene, Long sourceView, Long targetScene, Long targetView, Long copyId) {
        if (sourceScene == null || sourceView == null || targetScene == null || targetView == null
                || copyId == null || Objects.equals(sourceScene, targetScene)
                || Objects.equals(sourceView, targetView))
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        var sourceRows = extendDataRepository.findByDvIdAndViewId(sourceScene, sourceView);
        if (sourceRows.size() != 1)
            throw DEException.of(ErrorCategory.NOT_FOUND, "i18n_error_not_found");
        var source = sourceRows.getFirst();
        var existing = extendDataRepository.findByDvIdAndViewId(targetScene, targetView);
        if (!existing.isEmpty()) {
            // A chart present in both snapshots must not create duplicate sample rows.
            if (existing.size() == 1
                    && Objects.equals(existing.getFirst().getCopyFrom(), source.getId().toString())
                    && Objects.equals(existing.getFirst().getCopyId(), copyId.toString())
                    && Objects.equals(existing.getFirst().getViewDetails(), source.getViewDetails())) return;
            throw DEException.of(ErrorCategory.CONFLICT, "i18n_error_version_conflict");
        }
        var target = new VisualizationTemplateExtendData();
        target.setId(IDUtils.snowID());
        target.setDvId(targetScene);
        target.setViewId(targetView);
        target.setViewDetails(source.getViewDetails());
        target.setCopyFrom(source.getId().toString());
        target.setCopyId(copyId.toString());
        extendDataRepository.saveAndFlush(target);
    }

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
