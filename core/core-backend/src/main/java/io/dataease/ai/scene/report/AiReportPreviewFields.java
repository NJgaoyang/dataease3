package io.dataease.ai.scene.report;

import io.dataease.ai.support.AiErrors;
import io.dataease.api.ai.conversation.AiReportPlan;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import org.springframework.beans.BeanUtils;

import java.util.*;

/** Carries validated, unsaved formulas through the ordinary native chart query. No ticket,
 * client DTO property, process-wide registry or thread-local grants this capability. */
public final class AiReportPreviewFields {
    private AiReportPreviewFields() {}

    private record Metric(Long id, String alias, AiReportPlan.Calculation formula) {}

    private static final class PreviewChart extends ChartViewDTO {
        private final Long datasetId;
        private final Long chartId;
        private final transient List<Metric> metrics;

        private PreviewChart(ChartViewDTO source, List<Metric> metrics) {
            BeanUtils.copyProperties(source, this);
            this.datasetId = source.getTableId();
            this.chartId = source.getId();
            this.metrics = List.copyOf(metrics);
        }
    }

    /** Package-private: only the already authorized and SQL-validated server assembly is eligible. */
    static ChartViewDTO bind(ChartViewDTO source, List<ChartViewFieldDTO> generated) {
        if (source.getId() == null || source.getId() <= 0 || source.getTableId() == null || source.getTableId() <= 0
                || generated.isEmpty() || generated.size() > 4 || source.getYAxis() == null) {
            throw AiErrors.error("invalid");
        }
        var metrics = new ArrayList<Metric>();
        for (var field : generated) {
            if (field.getId() == null || field.getId() <= 0 || !source.getId().equals(field.getChartId())
                    || !source.getTableId().equals(field.getDatasetGroupId()) || field.getAiFormulaTicket() != null
                    || !Objects.equals(field.getExtField(), 2) || !field.isAgg() || !"".equals(field.getSummary())
                    || !"q".equals(field.getGroupType()) || source.getYAxis().stream().noneMatch(axis -> axis == field)) {
                throw AiErrors.error("scope_changed");
            }
            // The native transport will encode/decode the axes in place. Keep an immutable original.
            metrics.add(new Metric(field.getId(), field.getDataeaseName(),
                    new AiReportPlan.Calculation(field.getName(), field.getOriginName())));
        }
        return new PreviewChart(source, metrics);
    }

    /** Called before the standard native dependency and masking checks. Regular clients can only
     * submit ChartViewDTO, whose axes and aiFormulaTicket never create additional readable fields. */
    public static List<DatasetTableFieldDTO> resolve(ChartViewDTO view, Long dataset, Long chart,
                                                     List<DatasetTableFieldDTO> stored) {
        if (!(view instanceof PreviewChart preview)) return List.of();
        if (preview.metrics == null || !preview.datasetId.equals(dataset) || !preview.chartId.equals(chart)
                || !preview.datasetId.equals(view.getTableId()) || !preview.chartId.equals(view.getId())
                || view.getSceneId() != null || !"dataset".equals(view.getDataFrom())
                || !Boolean.FALSE.equals(view.getIsPlugin()) || !Boolean.FALSE.equals(view.getIsExcelExport())) {
            throw AiErrors.error("scope_changed");
        }
        var ids = new HashSet<Long>();
        var aliases = new HashSet<String>();
        for (var field : stored) {
            ids.add(field.getId());
            aliases.add(field.getDataeaseName());
        }
        var fields = new HashMap<String, AiReportValidator.Field>();
        AiReportFields.allowed(dataset, stored).forEach((id, field) -> fields.put(id, AiReportFields.describe(field, "")));
        var resolved = new ArrayList<DatasetTableFieldDTO>();
        for (var metric : preview.metrics) {
            var checked = AiReportFormula.validate(metric.formula(), fields);
            var canonical = AiReportDraftService.calculatedAxis(checked, metric.id(), chart, dataset);
            if (!ids.add(metric.id()) || !aliases.add(metric.alias()) || !Objects.equals(metric.alias(), canonical.getDataeaseName())) {
                throw AiErrors.error("scope_changed");
            }
            resolved.add(canonical);
        }
        return List.copyOf(resolved);
    }
}
