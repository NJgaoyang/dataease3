package io.dataease.chart.server;

import io.dataease.api.chart.ChartViewApi;
import io.dataease.api.chart.vo.ChartBaseVO;
import io.dataease.api.chart.vo.ViewSelectorVO;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.constant.CommonConstants;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.exception.DEException;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.result.ResultCode;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * @Author Junjun
 */
@RestController
@RequestMapping("chart")
public class ChartViewServer implements ChartViewApi {
    @Resource
    private ChartViewManege chartViewManege;
    @Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard guard;
    @Resource
    private io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository fields;

    @Override
    public ChartViewDTO getData(Long id) throws Exception {
        guard.chart(id, "core", io.dataease.constant.AuthEnum.READ);
        try {
            return chartViewManege.getChart(id, CommonConstants.RESOURCE_TABLE.CORE);
        } catch (Exception e) {
            DEException.throwException(ResultCode.DATA_IS_WRONG.code(), e.getMessage());
        }
        return null;
    }

    @Override
    public Map<String, List<ChartViewFieldDTO>> listByDQ(Long id, Long chartId, ChartViewDTO dto) {
        guard.dataset(id, io.dataease.constant.AuthEnum.READ);
        if (dto != null) guard.checkChartInput(chartId, dto.getSceneId(), id, false);
        Map<String, List<ChartViewFieldDTO>> stringListMap = chartViewManege.listByDQ(id, chartId, dto);
        DatasetUtils.listEncode(stringListMap.get("dimensionList"));
        DatasetUtils.listEncode(stringListMap.get("quotaList"));
        return stringListMap;
    }

    @Override
    public ChartViewDTO save(ChartViewDTO dto) throws Exception {
        guard.checkChartInput(dto.getId(), dto.getSceneId(), dto.getTableId(), true);
        return chartViewManege.save(dto);
    }

    @Override
    public String checkSameDataSet(String viewIdSource, String viewIdTarget) {
        guard.editableChart(Long.valueOf(viewIdSource));
        guard.editableChart(Long.valueOf(viewIdTarget));
        return chartViewManege.checkSameDataSet(viewIdSource, viewIdTarget);
    }

    @Override
    public ChartViewDTO getDetail(Long id, String resourceTable) {
        guard.chart(id, resourceTable, io.dataease.constant.AuthEnum.READ);
        return chartViewManege.getDetails(id, resourceTable);
    }

    @Override
    public List<ViewSelectorVO> viewOption(Long resourceId) {
        guard.canvas(resourceId, io.dataease.constant.AuthEnum.READ);
        return chartViewManege.viewOption(resourceId);
    }

    @Override
    public void copyField(Long id, Long chartId) {
        guard.editableChart(chartId);
        var field = fields.findById(id).orElseThrow(() -> io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"));
        if (field.getChartId() != null) guard.editableChart(field.getChartId());
        if (field.getDatasetGroupId() != null) guard.dataset(field.getDatasetGroupId(), io.dataease.constant.AuthEnum.READ);
        chartViewManege.copyField(id, chartId);
    }

    @Override
    public void deleteField(Long id) {
        var field = fields.findById(id).orElseThrow(() -> io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden"));
        guard.editableChart(field.getChartId());
        chartViewManege.deleteField(id);
    }

    @Override
    public void deleteFieldByChart(Long chartId) {
        guard.editableChart(chartId);
        chartViewManege.deleteFieldByChartId(chartId);
    }

    @Override
    public ChartBaseVO chartBaseInfo(Long id, String resourceTable) {
        guard.chart(id, resourceTable, io.dataease.constant.AuthEnum.READ);
        return chartViewManege.chartBaseInfo(id, resourceTable);
    }
}
