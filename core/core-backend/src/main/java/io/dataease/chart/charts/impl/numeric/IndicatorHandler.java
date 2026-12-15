package io.dataease.chart.charts.impl.numeric;

import io.dataease.chart.charts.impl.YoyChartHandler;
import io.dataease.chart.utils.ChartDataBuild;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.*;
import lombok.Getter;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class IndicatorHandler extends YoyChartHandler {
    @Getter
    private String render = "custom";
    @Getter
    private String type = "indicator";

    @Override
    public Map<String, Object> buildNormalResult(ChartViewDTO view, AxisFormatResult formatResult, CustomFilterResult filterResult, List<String[]> data) {
        boolean isDrill = filterResult.getFilterList().stream().anyMatch(ele -> ele.getFilterType() == 1);
        var xAxis = formatResult.getAxisMap().get(ChartAxis.xAxis);
        var yAxis = formatResult.getAxisMap().get(ChartAxis.yAxis);
        return ChartDataBuild.transNormalChartData(xAxis, yAxis, view, data, isDrill);
    }

    @Override
    public <T extends ChartCalcDataResult> T calcChartResult(ChartViewDTO view, AxisFormatResult formatResult, CustomFilterResult filterResult, Map<String, Object> sqlMap, SQLMeta sqlMeta, Provider provider) {
        this.setIndicatorHandlerXAxis(formatResult, filterResult);
        return (T) super.calcChartResult(view, formatResult, filterResult, sqlMap, sqlMeta, provider);
    }

    @Override
    public AxisFormatResult formatAxis(ChartViewDTO view) {
        var axisMap = new HashMap<ChartAxis, List<ChartViewFieldDTO>>();
        var yAxis = new ArrayList<>(view.getYAxis());
        axisMap.put(ChartAxis.xAxis, new ArrayList<>());
        axisMap.put(ChartAxis.yAxis, yAxis);
        var context = new HashMap<String, Object>();
        return new AxisFormatResult(axisMap, context);
    }

    public static void requireComparisonDate(List<ChartViewFieldDTO> metrics,List<ChartViewFieldDTO> fields,Set<Long> permitted){
        if(metrics==null||metrics.isEmpty())return;
        var compare=metrics.getFirst().getCompareCalc();
        if(compare==null||compare.getType()==null||"none".equalsIgnoreCase(compare.getType())||compare.getType().isBlank())return;
        if(compare.getField()==null||permitted==null||!permitted.contains(compare.getField())||fields==null||
                fields.stream().noneMatch(f->Objects.equals(f.getId(),compare.getField())&&Objects.equals(f.getDeType(),1)))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
    }

    @SuppressWarnings("unchecked")
    void setIndicatorHandlerXAxis(AxisFormatResult formatResult, CustomFilterResult filterResult) {
        var xAxis = formatResult.getAxisMap().get(ChartAxis.xAxis);
        var yAxis = formatResult.getAxisMap().get(ChartAxis.yAxis);
        var allFields = (List<ChartViewFieldDTO>) filterResult.getContext().get("allFields");
        if(yAxis==null||yAxis.isEmpty())return;
        var compare=yAxis.getFirst().getCompareCalc();
        if(compare==null||compare.getType()==null||compare.getType().isBlank()||"none".equalsIgnoreCase(compare.getType()))return;
        var permitted=(Set<Long>)filterResult.getContext().get("filterableFieldIds");
        requireComparisonDate(yAxis,allFields,permitted);
        var date=allFields.stream().filter(f->Objects.equals(f.getId(),compare.getField())).findFirst().orElseThrow();
        var axis=new ChartViewFieldDTO();
        org.springframework.beans.BeanUtils.copyProperties(date,axis);
        axis.setGroupType("d");
        axis.setSummary("none");
        axis.setSort("desc");
        axis.setDateStyle(compare.getCustom()==null?"y_M_d":compare.getCustom().getTimeType());
        xAxis.clear();
        xAxis.add(axis);
    }
}
