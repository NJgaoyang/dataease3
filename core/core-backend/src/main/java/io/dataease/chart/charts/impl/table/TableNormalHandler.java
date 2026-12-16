package io.dataease.chart.charts.impl.table;
import io.dataease.utils.LogUtil;

import com.fasterxml.jackson.core.type.TypeReference;
import io.dataease.api.chart.dto.PageInfo;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.chart.charts.impl.DefaultChartHandler;
import io.dataease.chart.constant.ChartConstants;
import io.dataease.constant.DeTypeConstants;
import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.CustomWhere2Str;
import io.dataease.engine.trans.Dimension2SQLObj;
import io.dataease.engine.trans.ExtWhere2Str;
import io.dataease.engine.trans.Quota2SQLObj;
import io.dataease.engine.utils.Utils;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.*;
import io.dataease.extensions.view.filter.FilterTreeObj;
import io.dataease.extensions.view.util.ChartDataUtil;
import io.dataease.extensions.view.util.FieldUtil;
import io.dataease.utils.IDUtils;
import io.dataease.utils.JsonUtil;
import lombok.Getter;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author jianneng
 * @date 2024/9/11 11:37
 **/
@Component
public class TableNormalHandler extends DefaultChartHandler {
    @Getter
    private final String type = "table-normal";
    // Opt-in until the real StarRocks workload has been benchmarked.
    @org.springframework.beans.factory.annotation.Value("${dataease.query.starrocks.window-count:false}")
    private boolean windowCountEnabled;
    private enum AsyncCount { OFF, FIRST_SCREEN, ALL }
    private AsyncCount asyncCount = AsyncCount.FIRST_SCREEN;

    @org.springframework.beans.factory.annotation.Value("${dataease.query.starrocks.async-count:auto}")
    void configureAsyncCount(String setting) {
        if ("auto".equalsIgnoreCase(setting.trim())) {
            asyncCount = AsyncCount.FIRST_SCREEN;
        } else {
            // Keep the existing Spring boolean configuration, including explicit opt-out.
            Boolean enabled = DefaultConversionService.getSharedInstance().convert(setting, Boolean.class);
            asyncCount = Boolean.TRUE.equals(enabled) ? AsyncCount.ALL : AsyncCount.OFF;
        }
    }

    @Override
    public <T extends CustomFilterResult> T customFilter(ChartViewDTO view, List<ChartExtFilterDTO> filterList, AxisFormatResult formatResult) {
        var chartExtRequest = view.getChartExtRequest();
        Map<String, Object> mapAttr = view.getCustomAttr();
        Map<String, Object> basicStyle = (Map<String, Object>) mapAttr.get("basicStyle");
        var tablePageMode = (String) basicStyle.get("tablePageMode");
        formatResult.getContext().put("tablePageMode", tablePageMode);
        if (StringUtils.equalsIgnoreCase(tablePageMode, "page")) {
            if (chartExtRequest.getGoPage() == null) {
                chartExtRequest.setGoPage(1L);
            }
            if (chartExtRequest.getPageSize() == null) {
                int pageSize = (int) basicStyle.get("tablePageSize");
                if (StringUtils.equalsIgnoreCase(view.getResultMode(), "custom")) {
                    chartExtRequest.setPageSize(Math.min(pageSize, view.getResultCount().longValue()));
                } else {
                    chartExtRequest.setPageSize((long) pageSize);
                }
            }
        } else {
            if (StringUtils.equalsIgnoreCase(view.getResultMode(), "custom")) {
                chartExtRequest.setGoPage(1L);
                chartExtRequest.setPageSize(view.getResultCount().longValue());
            } else if (!view.getIsExcelExport()) {
                chartExtRequest.setGoPage(null);
                chartExtRequest.setPageSize(null);
            }
        }
        var yAxis = formatResult.getAxisMap().get(ChartAxis.yAxis);
        List<ChartExtFilterDTO> originFilter = CollectionUtils.isEmpty(filterList) ? new ArrayList<>() :
                JsonUtil.parseList(JsonUtil.toJSONString(filterList).toString(), new TypeReference<>() {});
        // 检查仪表板外部过滤组件条件
        boolean yoyFiltered = checkYoyFilter(originFilter, yAxis);
        if (yoyFiltered) {
            formatResult.getContext().put("expandedFilter", originFilter);
            formatResult.getContext().put("yoyFiltered", true);
        }

        // 检查汇总表自身配置的过滤器 (customFilter)
        if (ObjectUtils.isNotEmpty(view.getCustomFilter())) {
            FilterTreeObj expandedCustomFilter = getExpandedCustomFilter(view.getCustomFilter(), yAxis);
            if (expandedCustomFilter != null) {
                formatResult.getContext().put("expandedCustomFilter", expandedCustomFilter);
                formatResult.getContext().put("yoyFiltered", true);
            }
        }
        return (T) new CustomFilterResult(filterList, formatResult.getContext());
    }

    @Override
    public <T extends ChartCalcDataResult> T calcChartResult(ChartViewDTO view, AxisFormatResult formatResult, CustomFilterResult filterResult, Map<String, Object> sqlMap, SQLMeta sqlMeta, Provider provider) {
        long buildStarted=System.nanoTime();
        var chartExtRequest = view.getChartExtRequest();
        var dsMap = (Map<Long, DatasourceSchemaDTO>) sqlMap.get("dsMap");
        List<String> dsList = new ArrayList<>();
        for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
            dsList.add(next.getValue().getType());
        }
        boolean crossDs = ((DatasetGroupInfoDTO) formatResult.getContext().get("dataset")).getIsCross();
        DatasourceRequest datasourceRequest = new DatasourceRequest();
        fillDatasourceRequest(datasourceRequest, crossDs, dsMap, sqlMap);
        datasourceRequest.setIsCross(crossDs);
        datasourceRequest.setDsList(dsMap);
        var xAxis = formatResult.getAxisMap().get(ChartAxis.xAxis);
        var yAxis = formatResult.getAxisMap().get(ChartAxis.yAxis);

        var allFields = (List<ChartViewFieldDTO>) filterResult.getContext().get("allFields");
        PageInfo pageInfo = new PageInfo();
        pageInfo.setGoPage(chartExtRequest.getGoPage());
        if (StringUtils.equalsIgnoreCase(view.getResultMode(), "custom")) {
            pageInfo.setPageSize(Math.min(view.getResultCount() - (chartExtRequest.getGoPage() - 1) * chartExtRequest.getPageSize(), chartExtRequest.getPageSize()));
        } else {
            pageInfo.setPageSize(chartExtRequest.getPageSize());
        }
        var originFields=FieldUtil.transFields(allFields);
        var fieldParams=Utils.getParams(originFields);
        Dimension2SQLObj.dimension2sqlObj(sqlMeta, xAxis, originFields, crossDs, dsMap, fieldParams, view.getCalParams(), pluginManage);
        Quota2SQLObj.quota2sqlObj(sqlMeta, yAxis, originFields, crossDs, dsMap, fieldParams, view.getCalParams(), pluginManage);
        String originSql = SQLProvider.createQuerySQL(sqlMeta, true, !StringUtils.equalsIgnoreCase(dsMap.values().iterator().next().getType(), "es"), view);// 分页强制加排序
        var tablePageMode = (String) filterResult.getContext().get("tablePageMode");
        // 原逻辑先按页查询再执行 quickCalc，跨月或跨年的对比行可能不在当前页，无法匹配时结果会被置空
        // 分页汇总表存在同环比指标时取消 SQL 分页，保留完整时间序列参与计算
        boolean periodComparePaged = StringUtils.equalsIgnoreCase(tablePageMode, "page") && yAxis.stream().anyMatch(axis -> {
            var compareCalc = axis.getCompareCalc();
            return ObjectUtils.isNotEmpty(compareCalc) && Arrays.asList(ChartConstants.M_Y).contains(compareCalc.getType());
        });
        String limit = ((pageInfo.getGoPage() != null && pageInfo.getPageSize() != null && !periodComparePaged) ? " LIMIT " + pageInfo.getPageSize() + " OFFSET " + (pageInfo.getGoPage() - 1) * chartExtRequest.getPageSize() : "");
        var querySql = originSql + limit;

        boolean paged=StringUtils.equalsIgnoreCase(tablePageMode,"page");
        boolean pageFirst=paged && !crossDs && dsMap.size()==1
                && "StarRocks".equals(dsMap.values().iterator().next().getType())
                && !periodComparePaged && filterResult.getContext().get("yoyFiltered")==null
                && !Boolean.TRUE.equals(view.getIsExcelExport())
                && Long.valueOf(1).equals(pageInfo.getGoPage()) && pageInfo.getPageSize()!=null
                && pageInfo.getPageSize()>0 && pageInfo.getPageSize()<=10000;
        Long customLimit=StringUtils.equalsIgnoreCase(view.getResultMode(),"custom") ? view.getResultCount().longValue():null;
        var mode=view.getPaginationCountMode();
        boolean countOnly="only".equals(mode);
        boolean canDefer = asyncCount != AsyncCount.OFF && pageFirst
                && io.dataease.enterprise.security.EnterpriseIdentityContext.verifiedActor() != null;
        boolean deferred = canDefer && ("defer-first".equals(mode)
                || (asyncCount == AsyncCount.ALL && "defer".equals(mode)));
        boolean windowCount=windowCountEnabled && pageFirst && !countOnly;
        view.setPaginationCountPending(null);
        if(countOnly) {
            if (!canDefer)
                throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            io.dataease.enterprise.service.PerformanceMonitor.stage("tableBuild",System.nanoTime()-buildStarted);
            countPage(view,pageInfo,sqlMeta,crossDs,dsMap,provider,datasourceRequest);
            view.setPaginationCountPending(false);
            io.dataease.enterprise.service.PerformanceMonitor.counter("countOnly",1);
            // The caller skips chart conversion and auxiliary data queries.
            T countResult=(T)new ChartCalcDataResult();
            countResult.setContext(new HashMap<>(Map.of("countOnly",true)));
            return countResult;
        }
        if(windowCount)querySql=SQLProvider.createQuerySQL(sqlMeta,true,true,view,true)
                +" LIMIT "+pageInfo.getPageSize()+" OFFSET 0";
        else if(pageFirst)querySql=originSql+" LIMIT "+firstPageFetchSize(pageInfo.getPageSize(),customLimit)+" OFFSET 0";
        io.dataease.enterprise.service.PerformanceMonitor.stage("tableBuild",System.nanoTime()-buildStarted);
        if(paged && !pageFirst) countPage(view,pageInfo,sqlMeta,crossDs,dsMap,provider,datasourceRequest);

        long pageStarted=System.nanoTime();
        querySql = provider.rebuildSQL(querySql, sqlMeta, crossDs, dsMap);
        datasourceRequest.setQuery(querySql);
        datasourceRequest.setTotalPageFlag(false);
        logger.debug("calcite chart sql: {}", querySql);
        long pageBuilt=System.nanoTime();
        List<String[]> data = (List<String[]>) provider.fetchResultField(datasourceRequest).get("data");
        long pageFetched=System.nanoTime();
        io.dataease.enterprise.service.PerformanceMonitor.stage("pageSql",pageBuilt-pageStarted);
        io.dataease.enterprise.service.PerformanceMonitor.stage("pageFetch",pageFetched-pageBuilt);
        if(windowCount) {
            var counted=extractWindowCount(data);
            data=counted.rows();
            setPageTotal(view,pageInfo,counted.total());
            io.dataease.enterprise.service.PerformanceMonitor.counter("countMerged",1);
        } else if(pageFirst) {
            var total=exactFirstPageTotal(pageInfo.getPageSize(),data.size(),customLimit);
            if(data.size()>pageInfo.getPageSize())
                data=new ArrayList<>(data.subList(0,Math.toIntExact(pageInfo.getPageSize())));
            if(total!=null) {
                setPageTotal(view,pageInfo,total);
                io.dataease.enterprise.service.PerformanceMonitor.counter("countSkipped",1);
            } else if(deferred) {
                // The total is unknown, not zero and not an estimate. A capable
                // renderer must explicitly display the pending state.
                view.setTotalItems(0L);
                view.setTotalPage(0L);
                view.setPaginationCountPending(true);
                io.dataease.enterprise.service.PerformanceMonitor.counter("countDeferred",1);
            } else countPage(view,pageInfo,sqlMeta,crossDs,dsMap,provider,datasourceRequest);
        }
        long postStarted=System.nanoTime();
        //自定义排序
        data = ChartDataUtil.resultCustomSort(xAxis, yAxis, view.getSortPriority(), data);

        var yoyFiltered = filterResult.getContext().get("yoyFiltered") != null;
        if (yoyFiltered) {
            // 这里没加分页，因为加了分页参数可能会把原始数据挤出去
            String originCustomWheres = sqlMeta.getCustomWheres();
            Map<String, String> originCustomWheresDialect = sqlMeta.getCustomWheresDialect();
            String originExtWheres = sqlMeta.getExtWheres();
            Map<String, String> originExtWheresDialect = sqlMeta.getExtWheresDialect();

            var expandedFilter = (List<ChartExtFilterDTO>) filterResult.getContext().get("expandedFilter");
            if (expandedFilter != null) {
                ExtWhere2Str.extWhere2sqlOjb(sqlMeta, expandedFilter, originFields, crossDs, dsMap, fieldParams, view.getCalParams(), pluginManage);
            }
            var expandedCustomFilter = (FilterTreeObj) filterResult.getContext().get("expandedCustomFilter");
            if (expandedCustomFilter != null) {
                CustomWhere2Str.customWhere2sqlObj(sqlMeta, expandedCustomFilter, originFields, crossDs, dsMap, fieldParams, view.getCalParams(), pluginManage);
            }
            var expandedSql = SQLProvider.createQuerySQL(sqlMeta, true, !StringUtils.equalsIgnoreCase(dsMap.values().iterator().next().getType(), "es"), view);
            expandedSql = provider.rebuildSQL(expandedSql, sqlMeta, crossDs, dsMap);

            // 还原 sqlMeta 的原始过滤条件，避免影响后续辅助线或自定义汇总计算
            sqlMeta.setCustomWheres(originCustomWheres);
            sqlMeta.setCustomWheresDialect(originCustomWheresDialect);
            sqlMeta.setExtWheres(originExtWheres);
            sqlMeta.setExtWheresDialect(originExtWheresDialect);
            var expandedReq = new DatasourceRequest();
            expandedReq.setIsCross(crossDs);
            expandedReq.setDsList(dsMap);
            expandedReq.setQuery(expandedSql);
            logger.debug("expanded sql: " + expandedSql);
            var expandedData = (List<String[]>) provider.fetchResultField(expandedReq).get("data");
            logger.debug("expanded data: " + expandedData);
            var tmpAxis = (String) JsonUtil.toJSONString(yAxis);
            var yoyAxis = JsonUtil.parseList(tmpAxis, new TypeReference<List<ChartViewFieldDTO>>() {
            });
            // 只计算同环比
            yoyAxis.forEach(axis -> {
                var calc = axis.getCompareCalc();
                if (ObjectUtils.isEmpty(calc)) {
                    return;
                }
                if (Arrays.asList("accumulate", "percent").contains(calc.getType())){
                    calc.setType("none");
                }
            });
            quickCalc(xAxis, yoyAxis, Collections.emptyList(), Collections.emptyList(), view.getType(), expandedData);
            var resultData = new ArrayList<String[]>();
            var expendedDataCache = new HashMap<String, String[]>();
            for (String[] originDataLine : data) {
                var originDim = new StringBuilder();
                for (int i = 0; i < xAxis.size(); i++) {
                    originDim.append(originDataLine[i]);
                }
                var targetData = expendedDataCache.get(originDim.toString());
                if (targetData != null) {
                    resultData.add(targetData);
                    continue;
                }
                for (String[] expandedDataLine : expandedData) {
                    var expandedDim = new StringBuilder();
                    for (int i = 0; i < xAxis.size(); i++) {
                        expandedDim.append(expandedDataLine[i]);
                    }
                    expendedDataCache.putIfAbsent(expandedDim.toString(), expandedDataLine);
                    if (StringUtils.equals(originDim, expandedDim)) {
                        resultData.add(expandedDataLine);
                        break;
                    }
                }
            }
            data = resultData;
            // 只计算其他快速计算
            var quickCalcAxis = JsonUtil.parseList(tmpAxis, new TypeReference<List<ChartViewFieldDTO>>() {
            });
            quickCalcAxis.forEach(axis -> {
                var calc = axis.getCompareCalc();
                if (ObjectUtils.isEmpty(calc)) {
                    return;
                }
                if (Arrays.asList(ChartConstants.M_Y).contains(calc.getType())) {
                    calc.setType("none");
                }
            });
            quickCalc(xAxis, quickCalcAxis, Collections.emptyList(), Collections.emptyList(), view.getType(), data);
        } else {
            quickCalc(xAxis, yAxis, Collections.emptyList(), Collections.emptyList(), view.getType(), data);
        }
        // 完整序列完成同环比计算后再按原页码截取，保证计算正确且保持分页返回条数
        if (periodComparePaged) {
            long fromIndex = (pageInfo.getGoPage() - 1) * chartExtRequest.getPageSize();
            long toIndex = Math.min(fromIndex + pageInfo.getPageSize(), data.size());
            data = fromIndex < data.size()
                    ? new ArrayList<>(data.subList(Math.toIntExact(fromIndex), Math.toIntExact(toIndex)))
                    : new ArrayList<>();
        }
        //数据重组逻辑可重载
        var result = this.buildResult(view, formatResult, filterResult, data);
        MobileCitySummary.append(view, formatResult, originSql, datasourceRequest, result, sql -> {
            var summaryRequest = new DatasourceRequest();
            fillDatasourceRequest(summaryRequest, crossDs, dsMap, sqlMap);
            summaryRequest.setQuery(provider.rebuildSQL(sql, sqlMeta, crossDs, dsMap));
            return (List<String[]>) provider.fetchResultField(summaryRequest).get("data");
        });
        T calcResult = (T) new ChartCalcDataResult();
        calcResult.setData(result);
        calcResult.setContext(filterResult.getContext());
        calcResult.setQuerySql(querySql);
        calcResult.setOriginData(data);
        io.dataease.enterprise.service.PerformanceMonitor.stage("tablePost",System.nanoTime()-postStarted);
        long assistStarted=System.nanoTime();
        try {
            var dynamicAssistFields = getDynamicThresholdFields(view);
            var assistFields = getAssistFields(dynamicAssistFields, yAxis, xAxis);
            if (CollectionUtils.isNotEmpty(assistFields)) {
                var req = new DatasourceRequest();
                req.setIsCross(crossDs);
                req.setDsList(dsMap);

                List<ChartSeniorAssistDTO> assists = dynamicAssistFields.stream().filter(ele -> !StringUtils.equalsIgnoreCase(ele.getSummary(), "last_item")).toList();
                if (ObjectUtils.isNotEmpty(assists)) {
                    var assistSql = assistSQL(originSql, assistFields, dsMap, crossDs);
                    var tmpSql = provider.rebuildSQL(assistSql, sqlMeta, crossDs, dsMap);
                    req.setQuery(tmpSql);
                    logger.debug("calcite assistSql sql: " + tmpSql);
                    var assistData = (List<String[]>) provider.fetchResultField(req).get("data");
                    calcResult.setAssistData(assistData);
                    calcResult.setDynamicAssistFields(assists);
                }

                List<ChartSeniorAssistDTO> assistsOriginList = dynamicAssistFields.stream().filter(ele -> StringUtils.equalsIgnoreCase(ele.getSummary(), "last_item")).toList();
                if (ObjectUtils.isNotEmpty(assistsOriginList)) {
                    var assistSqlOriginList = assistSQLOriginList(originSql, assistFields, dsMap, crossDs);
                    var tmpSql = provider.rebuildSQL(assistSqlOriginList, sqlMeta, crossDs, dsMap);
                    req.setQuery(tmpSql);
                    logger.debug("calcite assistSql sql origin list: " + tmpSql);
                    var assistDataOriginList = (List<String[]>) provider.fetchResultField(req).get("data");
                    calcResult.setAssistDataOriginList(assistDataOriginList);
                    calcResult.setDynamicAssistFieldsOriginList(assistsOriginList);
                }
            }
        } catch (Exception e) {
            LogUtil.error(e);
        }
        // 自定义汇总公式需要脱离当前维度单独聚合
        var basicStyle = (Map<String, Object>) view.getCustomAttr().get("basicStyle");
        var showSummary = BooleanUtils.isTrue((Boolean) basicStyle.get("showSummary"));
        if (showSummary) {
            var fieldList = (List) basicStyle.get("seriesSummary");
            if (CollectionUtils.isNotEmpty(fieldList)) {
                var customCalcFields = new ArrayList<ChartViewFieldDTO>();
                var seriesList = JsonUtil.parseList(JsonUtil.toJSONString(fieldList).toString(), new TypeReference<List<ChartViewFieldDTO>>() {
                });
                var quotaIds = allFields.stream().map(DatasetTableFieldDTO::getDataeaseName).collect(Collectors.toSet());
                seriesList.forEach(field -> {
                    if (!BooleanUtils.isTrue(field.getShow()) || !"custom".equalsIgnoreCase(field.getSummary())) {
                        return;
                    }
                    if (StringUtils.isBlank(field.getOriginName()) || !quotaIds.contains(field.getField())) {
                        return;
                    }
                    field.setSummary("");
                    field.setDeType(DeTypeConstants.DE_FLOAT);
                    field.setId(IDUtils.snowID());
                    field.setExtField(ExtFieldConstant.EXT_CALC);
                    customCalcFields.add(field);
                });
                if (CollectionUtils.isNotEmpty(customCalcFields)) {
                    var xFields = sqlMeta.getXFields();
                    var xOrders = sqlMeta.getXOrders();
                    sqlMeta.setXFields(Collections.emptyList());
                    sqlMeta.setXOrders(Collections.emptyList());
                    List<DatasetTableFieldDTO> tmpList = FieldUtil.transFields(allFields);
                    tmpList.addAll(customCalcFields);
                    Quota2SQLObj.quota2sqlObj(sqlMeta, customCalcFields, tmpList, crossDs, dsMap, Utils.getParams(FieldUtil.transFields(allFields)), view.getCalParams(), pluginManage);
                    String customSumSql = SQLProvider.createQuerySQL(sqlMeta, false, !StringUtils.equalsIgnoreCase(dsMap.values().iterator().next().getType(), "es"), view);
                    customSumSql = provider.rebuildSQL(customSumSql, sqlMeta, crossDs, dsMap);
                    var customSumReq = new DatasourceRequest();
                    fillDatasourceRequest(customSumReq, crossDs, dsMap, sqlMap);
                    customSumReq.setQuery(customSumSql);
                    var customSumData = (List<String[]>) provider.fetchResultField(customSumReq).get("data");
                    if (CollectionUtils.isNotEmpty(customSumData)) {
                        var customSumResult = new HashMap<String, BigDecimal>();
                        var customSumArr = customSumData.getFirst();
                        for (int i = 0; i < customSumArr.length; i++) {
                            if (customCalcFields.get(i) != null && customSumArr[i] != null) {
                                try {
                                    customSumResult.put(customCalcFields.get(i).getField(), new BigDecimal(customSumArr[i]));
                                } catch (Exception e) {
                                    customSumResult.put(customCalcFields.get(i).getField(), BigDecimal.ZERO);
                                }
                            }
                        }
                        result.put("customSumResult", customSumResult);
                    }
                    sqlMeta.setXFields(xFields);
                    sqlMeta.setXOrders(xOrders);
                }
            }
        }
        io.dataease.enterprise.service.PerformanceMonitor.stage("tableExtras",System.nanoTime()-assistStarted);
        return calcResult;
    }
    record CountedPage(List<String[]> rows,long total) {}
    static CountedPage extractWindowCount(List<String[]> rows) {
        long total=0;
        var output=new ArrayList<String[]>(rows.size());
        for(var row:rows) {
            if(row==null||row.length<2)throw new IllegalStateException("Missing page count");
            long current=Long.parseLong(row[row.length-1]);
            if(current<rows.size() || (!output.isEmpty()&&total!=current))
                throw new IllegalStateException("Inconsistent page count");
            total=current;
            output.add(Arrays.copyOf(row,row.length-1));
        }
        return new CountedPage(output,total);
    }

    /** Request at most one lookahead row, never beyond an explicit result cap. */
    static long firstPageFetchSize(long pageSize,Long customLimit) {
        return customLimit!=null && customLimit<=pageSize ? pageSize : pageSize+1;
    }
    static Long exactFirstPageTotal(long pageSize,int returned,Long customLimit) {
        if(pageSize<=0 || returned<0 || returned>pageSize)return null;
        // No lookahead row means the first page contains all available rows,
        // or the configured cap has been reached. No estimated total is returned.
        return (long)returned;
    }

    private void setPageTotal(ChartViewDTO view,PageInfo pageInfo,long total) {
        if(StringUtils.equalsIgnoreCase(view.getResultMode(),"custom"))
            total=Math.min(total,view.getResultCount().longValue());
        long pageSize=pageInfo.getPageSize();
        view.setTotalItems(total);
        view.setTotalPage(total/pageSize+(total%pageSize>0?1:0));
    }

    private void countPage(ChartViewDTO view,PageInfo pageInfo,SQLMeta sqlMeta,boolean crossDs,
                           Map<Long,DatasourceSchemaDTO> dsMap,Provider provider,DatasourceRequest request) {
        long started=System.nanoTime();
        String sql=provider.rebuildSQL("SELECT COUNT(*) FROM ("+
                SQLProvider.createQuerySQLNoSort(sqlMeta,true,view)+") COUNT_TEMP",sqlMeta,crossDs,dsMap);
        long built=System.nanoTime();
        request.setQuery(sql);
        request.setTotalPageFlag(true);
        logger.debug("calcite total sql: {}",sql);
        List<String[]> rows=(List<String[]>)provider.fetchResultField(request).get("data");
        io.dataease.enterprise.service.PerformanceMonitor.stage("countSql",built-started);
        io.dataease.enterprise.service.PerformanceMonitor.stage("countFetch",System.nanoTime()-built);
        setPageTotal(view,pageInfo,ObjectUtils.isEmpty(rows)?0L:Long.parseLong(rows.getFirst()[0]));
    }
}
