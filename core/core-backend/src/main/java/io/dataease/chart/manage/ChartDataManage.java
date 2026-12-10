package io.dataease.chart.manage;

import io.dataease.api.chart.request.ChartCalcFieldValidateRequest;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.api.permissions.dataset.dto.DataSetRowPermissionsTreeDTO;
import io.dataease.chart.charts.ChartHandlerManager;
import io.dataease.chart.constant.ChartConstants;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.constant.DeTypeConstants;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.dataset.manage.DatasetSQLManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.datasource.utils.DatasourceUtils;
import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.*;
import io.dataease.engine.utils.Utils;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.dto.TableFieldWithValue;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.*;
import io.dataease.extensions.view.factory.PluginsChartFactory;
import io.dataease.extensions.view.filter.FilterTreeItem;
import io.dataease.extensions.view.filter.FilterTreeObj;
import io.dataease.extensions.view.plugin.AbstractChartPlugin;
import io.dataease.extensions.view.util.FieldUtil;
import io.dataease.i18n.Translator;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.result.ResultCode;
import io.dataease.system.manage.CorePermissionManage;
import io.dataease.utils.BeanUtils;
import io.dataease.utils.IDUtils;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * @Author Junjun
 */
@Component
public class ChartDataManage {
    @Resource
    private DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private DatasetGroupManage datasetGroupManage;
    @Resource
    private DatasetSQLManage datasetSQLManage;
    @Resource
    private ChartViewQueryManage chartViewQueryManage;
    @Resource
    private PermissionManage permissionManage;
    @Resource
    private ChartFilterTreeService chartFilterTreeService;
    @Resource
    private ChartHandlerManager chartHandlerManager;

    @Resource
    private CorePermissionManage corePermissionManage;
    @Autowired(required = false)
    private PluginManageApi pluginManage;

    public static final String START_END_SEPARATOR = "_START_END_SPLIT";

    private static final Logger logger = LoggerFactory.getLogger(ChartDataManage.class);

    public void validateCalcField(ChartCalcFieldValidateRequest request) throws Exception {
        if (request.getDatasetId() == null || request.getChartId() == null) {
            DEException.throwException(Translator.get("i18n_no_id"));
        }
        if (StringUtils.isBlank(request.getOriginName())) {
            DEException.throwException(Translator.get("i18n_sql_not_empty"));
        }
        BusiPerCheckDTO permission = new BusiPerCheckDTO(request.getDatasetId(), BusiResourceEnum.DATASET, AuthEnum.READ);
        if (!corePermissionManage.checkAuth(permission)) {
            DEException.throwException(Translator.get("i18n_no_dataset_permission"));
        }
        DatasetGroupInfoDTO dataset = datasetGroupManage.getDatasetGroupInfoDTO(request.getDatasetId(), null);
        if (dataset == null || CollectionUtils.isEmpty(dataset.getAllFields())) {
            DEException.throwException(Translator.get("i18n_no_ds"));
        }

        Long userId = V3UserUtil.getUid();
        List<DatasetTableFieldDTO> allFields = new ArrayList<>(dataset.getAllFields());
        allFields.addAll(datasetTableFieldManage.getChartCalcFields(request.getChartId()));
        List<DataSetRowPermissionsTreeDTO> rowPermissionsTree = permissionManage.getRowPermissionsTree(dataset.getId(), userId);

        // 临时字段不保存，只投影当前公式；其他字段用于解析引用和计算参数。
        ChartViewFieldDTO field = new ChartViewFieldDTO();
        field.setId(IDUtils.snowID());
        field.setDatasetGroupId(dataset.getId());
        field.setChartId(request.getChartId());
        field.setDataeaseName("validation_" + field.getId());
        field.setOriginName(request.getOriginName());
        field.setExtField(ExtFieldConstant.EXT_CALC);
        field.setDeType(DeTypeConstants.DE_FLOAT);
        field.setParams(request.getParams());
        List<DatasetTableFieldDTO> candidates = new ArrayList<>(allFields);
        candidates.add(field);
        var masks = new HashMap<String, ColumnPermissionItem>();
        List<DatasetTableFieldDTO> fields = permissionManage.filterColumnPermissions(candidates, masks, dataset.getId(), userId);
        // Evaluate dependencies before SQL generation. A denied or masked
        // formula must never reach JDBC even when validation returns no rows.
        if (fields.stream().noneMatch(candidate -> Objects.equals(candidate.getId(), field.getId()))
                || masks.containsKey(field.getDataeaseName())) {
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
        }

        ChartExtRequest chartExtRequest = new ChartExtRequest();
        chartExtRequest.setUser(userId);
        Map<String, Object> sqlMap = datasetSQLManage.getUnionSQLForStoredDataset(dataset.getId(), chartExtRequest);
        Map<Long, DatasourceSchemaDTO> dsMap = (Map<Long, DatasourceSchemaDTO>) sqlMap.get("dsMap");
        DatasourceUtils.checkDsStatus(dsMap);
        boolean crossDs = dataset.getIsCross();
        String sql = (String) sqlMap.get("sql");
        Provider provider;
        if (crossDs) {
            provider = ProviderFactory.getDefaultProvider();
        } else {
            sql = Utils.replaceSchemaAlias(sql, dsMap);
            provider = ProviderFactory.getProvider(dsMap.values().iterator().next().getType());
        }

        SQLMeta sqlMeta = new SQLMeta();
        Table2SQLObj.table2sqlobj(sqlMeta, null, "(" + sql + ")", crossDs);
        // 行权限条件可能引用隐藏列，使用完整字段解析；公式仅能引用经过列权限过滤的字段。
        WhereTree2Str.transFilterTrees(sqlMeta, rowPermissionsTree, allFields, crossDs, dsMap, Utils.getParams(allFields), request.getParams(), pluginManage);
        Quota2SQLObj.quota2sqlObj(sqlMeta, Collections.singletonList(field), fields, crossDs, dsMap, Utils.getParams(fields), request.getParams(), pluginManage);
        boolean needOrder = Utils.isNeedOrder(dsMap.values().stream().map(DatasourceSchemaDTO::getType).toList());
        ChartViewDTO view = new ChartViewDTO();
        view.setResultMode(ChartConstants.VIEW_RESULT_MODE.CUSTOM);
        view.setResultCount(1);
        String querySql = SQLProvider.createQuerySQL(sqlMeta, false, needOrder, view);
        querySql = provider.rebuildSQL(querySql, sqlMeta, crossDs, dsMap);

        DatasourceRequest datasourceRequest = new DatasourceRequest();
        datasourceRequest.setQuery(querySql);
        datasourceRequest.setDsList(dsMap);
        datasourceRequest.setIsCross(crossDs);
        // SQL 数据集的预编译参数必须随查询传递。
        List<TableFieldWithValue> tableFieldWithValues = (List<TableFieldWithValue>) sqlMap.get("tableFieldWithValues");
        if (CollectionUtils.isNotEmpty(tableFieldWithValues)) {
            datasourceRequest.setTableFieldWithValues(tableFieldWithValues.stream().map(TableFieldWithValue::copy).toList());
        }
        provider.fetchResultField(datasourceRequest);
    }

    public ChartViewDTO calcData(ChartViewDTO view) throws Exception {
        ChartExtRequest chartExtRequest = view.getChartExtRequest();
        if (chartExtRequest == null) {
            chartExtRequest = new ChartExtRequest();
        }

        if (ObjectUtils.isEmpty(view)) {
            DEException.throwException(ResultCode.DATA_IS_WRONG.code(), Translator.get("i18n_chart_delete"));
        }
        if (ObjectUtils.isNotEmpty(V3UserUtil.getUid())) {
            chartExtRequest.setUser(V3UserUtil.getUid());
        }
        if (view.getChartExtRequest() == null) {
            view.setChartExtRequest(chartExtRequest);
        }

        chartViewQueryManage.checkLinkChart(view);

        //excel导出，如果是从仪表板获取图表数据，则仪表板的查询模式，查询结果的数量，覆盖图表对应的属性
        if (view.getIsExcelExport()) {
            view.setResultMode(ChartConstants.VIEW_RESULT_MODE.CUSTOM);
        } else if (ChartConstants.VIEW_RESULT_MODE.CUSTOM.equals(chartExtRequest.getResultMode())) {
            view.setResultMode(chartExtRequest.getResultMode());
            view.setResultCount(chartExtRequest.getResultCount());
        }

        AbstractChartPlugin chartHandler;
        if (BooleanUtils.isTrue(view.getIsPlugin())) {
            chartHandler = PluginsChartFactory.getInstance(view.getRender(), view.getType());
        } else {
            chartHandler = chartHandlerManager.getChartHandler(view.getRender(), view.getType());
        }
        if (chartHandler == null) {
            DEException.throwException(ResultCode.DATA_IS_WRONG.code(), Translator.get("i18n_chart_not_handler") + ": " + view.getRender() + "," + view.getType());
        }

        var drillAxis = new ArrayList<ChartViewFieldDTO>();
        long metadataStarted = System.nanoTime();
        DatasetGroupInfoDTO table = Boolean.TRUE.equals(view.getIsPlugin())
                ? datasetGroupManage.getDatasetGroupInfoDTO(view.getTableId(), null)
                : datasetGroupManage.getQueryDatasetInfo(view.getTableId());
        if (table == null) {
            DEException.throwException(ResultCode.DATA_IS_WRONG.code(), Translator.get("i18n_no_ds"));
        }
        // check permission
        BusiPerCheckDTO dto = new BusiPerCheckDTO(table.getId(), BusiResourceEnum.DATASET, AuthEnum.READ);
        boolean checked = corePermissionManage.checkAuth(dto);
        if (!checked) {
            DEException.throwException(Translator.get("i18n_no_dataset_permission"));
        }

        List<ChartViewFieldDTO> allFields = getAllChartFields(view);
        long metadataFinished = System.nanoTime();
        // column permission
        Map<String, ColumnPermissionItem> desensitizationList = new HashMap<>();
        List<DatasetTableFieldDTO> columnPermissionFields = permissionManage.filterColumnPermissions(transFields(allFields), desensitizationList, table.getId(), chartExtRequest.getUser());
        // row permission
        List<DataSetRowPermissionsTreeDTO> rowPermissionsTree = permissionManage.getRowPermissionsTree(table.getId(), chartExtRequest.getUser());
        // Bind all requested axes to stored, readable metadata before the renderer sees them.
        Set<Long> readableIds=columnPermissionFields.stream().map(DatasetTableFieldDTO::getId).collect(Collectors.toSet());
        Map<Long,ChartViewFieldDTO> trusted=new HashMap<>(datasetFieldMap(allFields.stream().filter(f->readableIds.contains(f.getId())).toList()));
        ChartViewFieldDTO count=new ChartViewFieldDTO();
        BeanUtils.copyBean(count,chartViewQueryManage.createCountField(view.getTableId()));
        trusted.put(-1L,count);
        view.setXAxis(bindDatasetFields(view.getXAxis(),trusted));
        view.setXAxisExt(bindDatasetFields(view.getXAxisExt(),trusted));
        view.setYAxis(bindDatasetFields(view.getYAxis(),trusted));
        view.setYAxisExt(bindDatasetFields(view.getYAxisExt(),trusted));
        view.setExtStack(bindDatasetFields(view.getExtStack(),trusted));
        view.setExtBubble(bindDatasetFields(view.getExtBubble(),trusted));
        view.setExtLabel(bindDatasetFields(view.getExtLabel(),trusted));
        view.setExtTooltip(bindDatasetFields(view.getExtTooltip(),trusted));
        view.setExtColor(bindDatasetFields(view.getExtColor(),trusted));
        view.setDrillFields(bindDatasetFields(view.getDrillFields(),trusted));
        AxisFormatResult formatResult = chartHandler.formatAxis(view);
        formatResult.getContext().put("dataset", table);
        formatResult.getContext().put("desensitizationList", desensitizationList);
        formatResult.getContext().put("allFields", allFields);
        long policyFinished = System.nanoTime();
        var axisMap = formatResult.getAxisMap();
        axisMap.replaceAll((axis,fields)->bindDatasetFields(fields,trusted));
        var xAxis = axisMap.get(ChartAxis.xAxis);
        var yAxis = axisMap.get(ChartAxis.yAxis);

        // Filtering by a prohibited or masked value can disclose it through counts.
        Set<Long> filterable=columnPermissionFields.stream()
                .filter(f->!desensitizationList.containsKey(f.getDataeaseName()))
                .map(DatasetTableFieldDTO::getId).collect(Collectors.toSet());
        if("indicator".equals(view.getType()))
            io.dataease.chart.charts.impl.numeric.IndicatorHandler.requireComparisonDate(yAxis,allFields,filterable);
        formatResult.getContext().put("filterableFieldIds",filterable);
        List<ChartExtFilterDTO> extFilterList = new ArrayList<>();
        //组件过滤条件
        boolean hasRequestFilters = ObjectUtils.isNotEmpty(chartExtRequest.getFilter())
                || ObjectUtils.isNotEmpty(chartExtRequest.getLinkageFilters())
                || ObjectUtils.isNotEmpty(chartExtRequest.getOuterParamsFilters())
                || ObjectUtils.isNotEmpty(chartExtRequest.getWebParamsFilters());
        List<SqlVariableDetails> sqlVariables = hasRequestFilters
                ? datasetGroupManage.getChartSqlParams(view.getTableId()) : Collections.emptyList();
        Map<String,List<SqlVariableDetails>> variableIndex=sqlVariables.stream()
                .collect(Collectors.groupingBy(SqlVariableDetails::getId));
        Set<String> variableIds=variableIndex.keySet();
        if (ObjectUtils.isNotEmpty(chartExtRequest.getFilter())) {
            for (ChartExtFilterDTO request : chartExtRequest.getFilter()) {
                // 解析多个fieldId,fieldId是一个逗号分隔的字符串
                String fieldId = request.getFieldId();
                if (request.getIsTree() == null) {
                    request.setIsTree(false);
                }

                boolean hasParameters = false;
                if (CollectionUtils.isNotEmpty(sqlVariables)) {
                    if(fieldId.indexOf("|DE|")>-1){
                        hasParameters = true;
                    }else{
                        for (SqlVariableDetails parameter : Optional.ofNullable(request.getParameters()).orElse(new ArrayList<>())) {
                            String parameterId = StringUtils.endsWith(parameter.getId(), START_END_SEPARATOR) ? parameter.getId().split(START_END_SEPARATOR)[0] : parameter.getId();
                            if (variableIds.contains(parameterId)) {
                                hasParameters = true;
                            }
                        }
                    }

                }

                if (hasParameters) {
                    continue;
                }

                if (StringUtils.isNotEmpty(fieldId)) {
                    List<Long> fieldIds = Arrays.stream(fieldId.split(",")).map(Long::valueOf).collect(Collectors.toList());

                    if (request.getIsTree()) {
                        ChartExtFilterDTO filterRequest = new ChartExtFilterDTO();
                        BeanUtils.copyBean(filterRequest, request);
                        filterRequest.setFilterType(0);
                        filterRequest.setDatasetTableFieldList(new ArrayList<>());
                        for (Long fId : fieldIds) {
                            DatasetTableFieldDTO datasetTableField = datasetTableFieldManage.selectById(fId);
                            if (datasetTableField == null) {
                                continue;
                            }
                            if (Objects.equals(datasetTableField.getDatasetGroupId(), view.getTableId())) {
                                requireFilterable(filterable,fId);
                                if (ObjectUtils.isNotEmpty(filterRequest.getViewIds())) {
                                    if (filterRequest.getViewIds().contains(view.getId())) {
                                        filterRequest.getDatasetTableFieldList().add(datasetTableField);
                                    }
                                } else {
                                    filterRequest.getDatasetTableFieldList().add(datasetTableField);
                                }
                            }
                        }
                        if (ObjectUtils.isNotEmpty(filterRequest.getDatasetTableFieldList())) {
                            extFilterList.add(filterRequest);
                        }
                    } else {
                        for (Long fId : fieldIds) {
                            ChartExtFilterDTO filterRequest = new ChartExtFilterDTO();
                            BeanUtils.copyBean(filterRequest, request);
                            filterRequest.setFilterType(0);
                            filterRequest.setFieldId(fId + "");

                            DatasetTableFieldDTO datasetTableField = datasetTableFieldManage.selectById(fId);
                            if (datasetTableField == null) {
                                continue;
                            }
                            filterRequest.setDatasetTableField(datasetTableField);
                            if (Objects.equals(datasetTableField.getDatasetGroupId(), view.getTableId())) {
                                requireFilterable(filterable,fId);
                                if (ObjectUtils.isNotEmpty(filterRequest.getViewIds())) {
                                    if (filterRequest.getViewIds().contains(view.getId())) {
                                        extFilterList.add(filterRequest);
                                    }
                                } else {
                                    extFilterList.add(filterRequest);
                                }
                            }
                        }
                    }
                }
            }
        }

        List<ChartExtFilterDTO> filters = new ArrayList<>();
        List<FilterTreeObj> customLinkageFilters = new ArrayList<>();
        // 联动条件
        if (ObjectUtils.isNotEmpty(chartExtRequest.getLinkageFilters())) {
            for (ChartExtFilterDTO linkageFilter : chartExtRequest.getLinkageFilters()) {
                if (linkageFilter == null) {
                    continue;
                }
                if (3 == linkageFilter.getFilterType()) {
                    if (linkageFilter.getCustomFilter() != null) {
                        customLinkageFilters.add(linkageFilter.getCustomFilter());
                    }
                } else {
                    filters.add(linkageFilter);
                }
            }
        }
        // 外部参数条件
        if (ObjectUtils.isNotEmpty(chartExtRequest.getOuterParamsFilters())) {
            filters.addAll(chartExtRequest.getOuterParamsFilters());
        }

        // web参数条件
        if (ObjectUtils.isNotEmpty(chartExtRequest.getWebParamsFilters())) {
            filters.addAll(chartExtRequest.getWebParamsFilters());
        }


        //联动过滤条件和外部参数过滤条件全部加上
        if (ObjectUtils.isNotEmpty(filters)) {
            for (ChartExtFilterDTO request : filters) {
                // 包含 DE 的为数据集参数
                if (request.getFieldId().contains("DE")) {
                    // 组装sql 参数原始数据
                    var matching=variableIndex.get(request.getFieldId());
                    if(CollectionUtils.isNotEmpty(matching)) {
                        if(CollectionUtils.isEmpty(request.getParameters()))request.setParameters(new ArrayList<>());
                        request.getParameters().addAll(matching);
                    }
                } else {
                    DatasetTableFieldDTO datasetTableField = datasetTableFieldManage.selectById(Long.valueOf(request.getFieldId()));
                    request.setDatasetTableField(datasetTableField);
                    request.setFilterType(2);
                    // 相同数据集
                    if (datasetTableField!=null&&Objects.equals(datasetTableField.getDatasetGroupId(), view.getTableId())) {
                        requireFilterable(filterable,datasetTableField.getId());
                        if (ObjectUtils.isNotEmpty(request.getViewIds())) {
                            if (request.getViewIds().contains(view.getId())) {
                                extFilterList.add(request);
                            }
                        } else {
                            extFilterList.add(request);
                        }
                    }

                }
            }
        }

        // 下钻
        List<ChartDrillRequest> drillRequestList = chartExtRequest.getDrill();
        var drill = formatResult.getAxisMap().get(ChartAxis.drill);
        if (ObjectUtils.isNotEmpty(drillRequestList) && (drill.size() > drillRequestList.size())) {
            var fields = xAxis.stream().map(ChartViewFieldDTO::getId).collect(Collectors.toSet());
            for (int i = 0; i < drillRequestList.size(); i++) {
                ChartDrillRequest request = drillRequestList.get(i);
                for (ChartDimensionDTO dim : request.getDimensionList()) {
                    ChartViewFieldDTO viewField = drill.get(i);
                    // 将钻取值作为条件传递，将所有钻取字段作为xAxis并加上下一个钻取字段
                    if (Objects.equals(dim.getId(), viewField.getId())) {
                        requireFilterable(filterable,dim.getId());
                        DatasetTableFieldDTO datasetTableField = datasetTableFieldManage.selectById(dim.getId());
                        ChartViewFieldDTO d = new ChartViewFieldDTO();
                        BeanUtils.copyBean(d, datasetTableField);

                        ChartExtFilterDTO drillFilter = new ChartExtFilterDTO();
                        drillFilter.setFieldId(String.valueOf(dim.getId()));
                        drillFilter.setDatasetTableField(datasetTableField);
                        drillFilter.setDatePattern(viewField.getDatePattern());
                        drillFilter.setDateStyle(viewField.getDateStyle());
                        drillFilter.setFilterType(1);
                        if (datasetTableField.getDeType() == 1) {
                            drillFilter.setOperator("between");
                            drillFilter.setOriginValue(Collections.singletonList(dim.getValue()));
                            // 把value类似过滤组件处理，获得start time和end time
                            Map<String, Long> stringLongMap = Utils.parseDateTimeValue(dim.getValue());
                            drillFilter.setValue(Arrays.asList(String.valueOf(stringLongMap.get("startTime")), String.valueOf(stringLongMap.get("endTime"))));
                        } else {
                            drillFilter.setOperator("in");
                            drillFilter.setValue(Collections.singletonList(dim.getValue()));
                        }
                        extFilterList.add(drillFilter);

                        if (!fields.contains(dim.getId())) {
                            viewField.setSource(FieldSource.DRILL);
                            xAxis.add(viewField);
                            drillAxis.add(viewField);
                            fields.add(dim.getId());
                        }
                        if (i == drillRequestList.size() - 1) {
                            ChartViewFieldDTO nextDrillField = drill.get(i + 1);
                            if (!fields.contains(nextDrillField.getId())) {
                                nextDrillField.setSource(FieldSource.DRILL);
                                xAxis.add(nextDrillField);
                                drillAxis.add(nextDrillField);
                                fields.add(nextDrillField.getId());
                            } else {
                                Optional<ChartViewFieldDTO> axis = xAxis.stream().filter(x -> Objects.equals(x.getId(), nextDrillField.getId())).findFirst();
                                axis.ifPresent(field -> {
                                    field.setSort(nextDrillField.getSort());
                                    field.setCustomSort(nextDrillField.getCustomSort());
                                });
                                drillAxis.add(nextDrillField);
                            }
                        }
                    }
                }
            }
        }

        formatResult.getContext().put("drillAxis", drillAxis);

        // 保留原始过滤值，SQL 字面量统一由条件构造器转义
        extFilterList = extFilterList.stream().peek(ele -> {
            if (ObjectUtils.isNotEmpty(ele.getValue())) {
                List<String> collect = new ArrayList<>(ele.getValue());
                if (CollectionUtils.isEmpty(ele.getOriginValue())) {
                    ele.setOriginValue(ele.getValue());
                }
                ele.setValue(collect);
            }
        }).collect(Collectors.toList());
        // 视图自定义过滤逻辑
        CustomFilterResult filterResult = chartHandler.customFilter(view, extFilterList, formatResult);

        if (ObjectUtils.isEmpty(xAxis) && ObjectUtils.isEmpty(yAxis)) {
            return emptyChartViewDTO(view);
        }
        FilterTreeObj fieldCustomFilter = resolveCustomFilter(view.getCustomFilter(), customLinkageFilters);
        requireFilterTree(fieldCustomFilter,filterable,0,new int[]{0});
        chartFilterTreeService.searchFieldAndSet(fieldCustomFilter);
        fieldCustomFilter = chartFilterTreeService.charReplace(fieldCustomFilter);
        // 获取dsMap,union sql
        long compileStarted = System.nanoTime();
        Map<String, Object> sqlMap = BooleanUtils.isTrue(view.getIsPlugin())
                ? datasetSQLManage.getUnionSQLForStoredDataset(table.getId(),chartExtRequest)
                : datasetSQLManage.getUnionSQLForChart(table.getId(),chartExtRequest);
        String sql = (String) sqlMap.get("sql");
        Map<Long, DatasourceSchemaDTO> dsMap = (Map<Long, DatasourceSchemaDTO>) sqlMap.get("dsMap");
        boolean crossDs = table.getIsCross();
        if (!crossDs) {
            sql = Utils.replaceSchemaAlias(sql, dsMap);
        }

        if (ObjectUtils.isEmpty(dsMap)) {
            DEException.throwException(ResultCode.DATA_IS_WRONG.code(), Translator.get("i18n_datasource_delete"));
        }
        for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
            DatasourceSchemaDTO ds = next.getValue();
            if (StringUtils.isNotEmpty(ds.getStatus()) && "Error".equalsIgnoreCase(ds.getStatus())) {
                DEException.throwException(ResultCode.DATA_IS_WRONG.code(), Translator.get("i18n_invalid_ds"));
            }
        }

        Provider provider;
        if (crossDs) {
            provider = ProviderFactory.getDefaultProvider();
        } else {
            provider = ProviderFactory.getProvider(dsMap.entrySet().iterator().next().getValue().getType());
        }

        List<DatasetTableFieldDTO> sqlFields = transFields(allFields);
        var sqlFieldParams = Utils.getParams(sqlFields);
        if (ObjectUtils.isEmpty(view.getCalParams())) {
            view.setCalParams(sqlFieldParams);
        }

        SQLMeta sqlMeta = new SQLMeta();
        Table2SQLObj.table2sqlobj(sqlMeta, null, "(" + sql + ")", crossDs);
        CustomWhere2Str.customWhere2sqlObj(sqlMeta, fieldCustomFilter, sqlFields, crossDs, dsMap, sqlFieldParams, view.getCalParams(), pluginManage);
        ExtWhere2Str.extWhere2sqlOjb(sqlMeta, extFilterList, sqlFields, crossDs, dsMap, sqlFieldParams, view.getCalParams(), pluginManage);
        WhereTree2Str.transFilterTrees(sqlMeta, rowPermissionsTree, sqlFields, crossDs, dsMap, sqlFieldParams, view.getCalParams(), pluginManage);
        if (BooleanUtils.isTrue(view.getIsPlugin())) {
            List<String> dsList = new ArrayList<>();
            for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
                dsList.add(next.getValue().getType());
            }
            boolean needOrder = Utils.isNeedOrder(dsList);
            Dimension2SQLObj.dimension2sqlObj(sqlMeta, xAxis, FieldUtil.transFields(allFields), crossDs, dsMap, Utils.getParams(FieldUtil.transFields(allFields)), view.getCalParams(), pluginManage);
            Quota2SQLObj.quota2sqlObj(sqlMeta, yAxis, FieldUtil.transFields(allFields), crossDs, dsMap, Utils.getParams(FieldUtil.transFields(allFields)), view.getCalParams(), pluginManage);
            String querySql = SQLProvider.createQuerySQL(sqlMeta, true, needOrder, view);
            querySql = provider.rebuildSQL(querySql, sqlMeta, crossDs, dsMap);
            filterResult.getContext().put("querySql", querySql);
        }

        long compileFinished = System.nanoTime();
        ChartCalcDataResult calcResult = chartHandler.calcChartResult(view, formatResult, filterResult, sqlMap, sqlMeta, provider);
        long queryFinished = System.nanoTime();
        ChartViewDTO result;
        if("only".equals(view.getPaginationCountMode()) && "table-normal".equals(view.getType())
                && calcResult.getContext()!=null && Boolean.TRUE.equals(calcResult.getContext().get("countOnly"))) {
            view.setData(null);
            result=view;
        } else result=chartHandler.buildChart(view, calcResult, formatResult, filterResult);
        io.dataease.enterprise.service.PerformanceMonitor.stage("metadata",metadataFinished-metadataStarted);
        io.dataease.enterprise.service.PerformanceMonitor.stage("policy",policyFinished-metadataFinished);
        io.dataease.enterprise.service.PerformanceMonitor.stage("filter",compileStarted-policyFinished);
        io.dataease.enterprise.service.PerformanceMonitor.stage("compile",compileFinished-compileStarted);
        io.dataease.enterprise.service.PerformanceMonitor.stage("provider",queryFinished-compileFinished);
        io.dataease.enterprise.service.PerformanceMonitor.stage("result",System.nanoTime()-queryFinished);
        logger.info("Chart calculation id={} metadata_ms={} policy_ms={} filter_ms={} compile_ms={} execute_ms={} result_ms={}",
                view.getId(), (metadataFinished-metadataStarted)/1_000_000,
                (policyFinished-metadataFinished)/1_000_000,(compileStarted-policyFinished)/1_000_000,
                (compileFinished-compileStarted)/1_000_000,(queryFinished-compileFinished)/1_000_000,
                (System.nanoTime()-queryFinished)/1_000_000);
        return result;
    }

    private List<ChartViewFieldDTO> getSizeField(ChartViewDTO view) throws Exception {
        List<ChartViewFieldDTO> list = new ArrayList<>();
        Map<String, Object> customAttr = view.getCustomAttr();

        Map<String, Object> size = (Map<String, Object>) customAttr.get("misc");

        ChartViewFieldDTO gaugeMinViewField = getDynamicField(size, "gaugeMinType", "gaugeMinField");
        if (gaugeMinViewField != null) {
            list.add(gaugeMinViewField);
        }
        ChartViewFieldDTO gaugeMaxViewField = getDynamicField(size, "gaugeMaxType", "gaugeMaxField");
        if (gaugeMaxViewField != null) {
            list.add(gaugeMaxViewField);
        }
        ChartViewFieldDTO liquidMaxViewField = getDynamicField(size, "liquidMaxType", "liquidMaxField");
        if (liquidMaxViewField != null) {
            list.add(liquidMaxViewField);
        }

        return list;
    }

    private ChartViewFieldDTO getDynamicField(Map<String, Object> sizeObj, String type, String field) {
        String maxType = (String) sizeObj.get(type);
        if (StringUtils.equalsIgnoreCase("dynamic", maxType)) {
            Map<String, Object> maxField = (Map<String, Object>) sizeObj.get(field);
            if (maxField == null || maxField.get("id") == null || StringUtils.isBlank(maxField.get("id").toString())) {
                resetDynamicField(sizeObj, type, field);
                return null;
            }
            long id;
            try {
                id = Long.parseLong(maxField.get("id").toString());
            } catch (NumberFormatException e) {
                resetDynamicField(sizeObj, type, field);
                return null;
            }
            String summary = (String) maxField.get("summary");
            DatasetTableFieldDTO datasetTableField = datasetTableFieldManage.selectById(id);
            if (ObjectUtils.isNotEmpty(datasetTableField)) {
                boolean isText = datasetTableField.getDeType() == 0 || datasetTableField.getDeType() == 1 || datasetTableField.getDeType() == 5;
                if (isText && !StringUtils.containsIgnoreCase(summary, "count")) {
                    DEException.throwException(Translator.get("i18n_gauge_field_change"));
                }
                ChartViewFieldDTO dto = new ChartViewFieldDTO();
                BeanUtils.copyBean(dto, datasetTableField);
                // 文本类型的计算字段避免后续 SQL 再套一层 count
                if (isText) {
                    String textSummary = (dto.getExtField() == 2 && StringUtils.isNotEmpty(dto.getOriginName()) &&
                            Pattern.compile("^(.*?)\\(\\[").matcher(dto.getOriginName()).find()) ? "" : "count";
                    dto.setSummary(textSummary);
                } else {
                    dto.setSummary(summary);
                }
                return dto;
            } else {
                resetDynamicField(sizeObj, type, field);
            }
        }
        return null;
    }

    private void resetDynamicField(Map<String, Object> sizeObj, String type, String field) {
        sizeObj.put(type, "fix");
        sizeObj.put(field, Map.of("id", "", "summary", ""));
        switch (type) {
            case "gaugeMinType":
                sizeObj.putIfAbsent("gaugeMin", 0);
                sizeObj.putIfAbsent("gaugeMin", 0);
                break;
            case "gaugeMaxType":
                sizeObj.putIfAbsent("gaugeMax", 100);
                sizeObj.putIfAbsent("gaugeMax", 100);
                break;
            case "liquidMaxType":
                sizeObj.putIfAbsent("liquidMax", 100);
                sizeObj.putIfAbsent("liquidMax", 100);
                break;
            default:
                break;
        }
    }

    private ChartViewDTO emptyChartViewDTO(ChartViewDTO view) {
        ChartViewDTO dto = new ChartViewDTO();
        BeanUtils.copyBean(dto, view);
        return dto;
    }

    private String getDrillSort(List<ChartViewFieldDTO> xAxis, ChartViewFieldDTO field) {
        String res = "";
        for (ChartViewFieldDTO f : xAxis) {
            if (Objects.equals(f.getId(), field.getId())) {
                if (StringUtils.equalsIgnoreCase(f.getSort(), "asc") || StringUtils.equalsIgnoreCase(f.getSort(), "desc")) {
                    res = f.getSort();
                    break;
                }
            }
        }
        return res;
    }

    private List<DatasetTableFieldDTO> transFields(List<? extends ChartViewFieldBaseDTO> list) {
        return list.stream().map(ele -> {
            DatasetTableFieldDTO dto = new DatasetTableFieldDTO();
            BeanUtils.copyBean(dto, ele);
            return dto;
        }).collect(Collectors.toList());
    }

    private static FilterTreeObj resolveCustomFilter(FilterTreeObj chartFilter, List<FilterTreeObj> linkageFilters) {
        if (linkageFilters.isEmpty()) {
            return chartFilter;
        }
        if (linkageFilters.size() == 1) {
            return linkageFilters.getFirst();
        }
        // 指标联动继续替换目标的自定义过滤，多个来源取交集并保留各自树内的逻辑。
        FilterTreeObj combined = new FilterTreeObj();
        combined.setLogic("and");
        combined.setItems(linkageFilters.stream().map(filter -> {
            FilterTreeItem item = new FilterTreeItem();
            item.setType("tree");
            item.setSubTree(filter);
            return item;
        }).toList());
        return combined;
    }

    // 对结果排序
    public List<String[]> resultCustomSort(List<ChartViewFieldDTO> xAxis, List<String[]> data) {
        List<String[]> res = new ArrayList<>(data);
        if (xAxis.size() > 0) {
            // 找到对应维度
            for (int i = 0; i < xAxis.size(); i++) {
                ChartViewFieldDTO item = xAxis.get(i);
                if (StringUtils.equalsIgnoreCase(item.getSort(), "custom_sort")) {
                    // 获取自定义值与data对应列的结果
                    if (i > 0) {
                        // 首先根据优先级高的字段分类，在每个前置字段相同的组里排序
                        Map<String, List<String[]>> map = new LinkedHashMap<>();
                        for (String[] d : res) {
                            StringBuilder stringBuilder = new StringBuilder();
                            for (int j = 0; j < i; j++) {
                                if (StringUtils.equalsIgnoreCase(xAxis.get(j).getSort(), "none")) {
                                    continue;
                                }
                                stringBuilder.append(d[j]);
                            }
                            if (ObjectUtils.isEmpty(map.get(stringBuilder.toString()))) {
                                map.put(stringBuilder.toString(), new ArrayList<>());
                            }
                            map.get(stringBuilder.toString()).add(d);
                        }
                        Iterator<Map.Entry<String, List<String[]>>> iterator = map.entrySet().iterator();
                        List<String[]> list = new ArrayList<>();
                        while (iterator.hasNext()) {
                            Map.Entry<String, List<String[]>> next = iterator.next();
                            list.addAll(customSort(Optional.ofNullable(item.getCustomSort()).orElse(new ArrayList<>()), next.getValue(), i));
                        }
                        res.clear();
                        res.addAll(list);
                    } else {
                        res = customSort(Optional.ofNullable(item.getCustomSort()).orElse(new ArrayList<>()), res, i);
                    }
                }
            }
        }
        return res;
    }

    public List<String[]> customSort(List<String> custom, List<String[]> data, int index) {
        List<String[]> res = new ArrayList<>();

        List<Integer> indexArr = new ArrayList<>();
        List<String[]> joinArr = new ArrayList<>();
        for (int i = 0; i < custom.size(); i++) {
            String ele = custom.get(i);
            for (int j = 0; j < data.size(); j++) {
                String[] d = data.get(j);
                if (StringUtils.equalsIgnoreCase(ele, d[index])) {
                    joinArr.add(d);
                    indexArr.add(j);
                }
            }
        }
        // 取得 joinArr 就是两者的交集
        List<Integer> indexArrData = new ArrayList<>();
        for (int i = 0; i < data.size(); i++) {
            indexArrData.add(i);
        }
        List<Integer> indexResult = new ArrayList<>();
        for (int i = 0; i < indexArrData.size(); i++) {
            if (!indexArr.contains(indexArrData.get(i))) {
                indexResult.add(indexArrData.get(i));
            }
        }

        List<String[]> subArr = new ArrayList<>();
        for (int i = 0; i < indexResult.size(); i++) {
            subArr.add(data.get(indexResult.get(i)));
        }
        res.addAll(joinArr);
        res.addAll(subArr);
        return res;
    }

    public List<String> getFieldData(ChartViewDTO view, Long fieldId, String fieldType) throws Exception {
        if (view == null || fieldType == null || fieldId == null)
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        List<ChartViewFieldDTO> fieldList = switch (fieldType) {
            case "xAxis" -> view.getXAxis();
            case "xAxisExt" -> view.getXAxisExt();
            case "extStack" -> view.getExtStack();
            default -> Collections.emptyList();
        };
        requireEnumerationTarget(fieldList, fieldId);
        RawEnumeration result = sqlData(view, fieldId);
        int index = enumerationIndex(result.dimensions(), fieldId);
        if (index < 0) return Collections.emptyList();
        return resultCustomSort(result.dimensions(), result.rows()).stream()
                .map(row -> row[index]).distinct().collect(Collectors.toList());
    }

    private record RawEnumeration(List<ChartViewFieldDTO> dimensions, List<String[]> rows) {}

    static int enumerationIndex(List<ChartViewFieldDTO> dimensions, Long fieldId) {
        for (int i = 0; i < dimensions.size(); i++) {
            if (Objects.equals(dimensions.get(i).getId(), fieldId)) return i;
        }
        return -1;
    }

    private RawEnumeration sqlData(ChartViewDTO view, Long fieldId) throws Exception {
        if (ObjectUtils.isEmpty(view)) {
            DEException.throwException(Translator.get("i18n_chart_delete"));
        }

        requireEnumerationDataset(view);
        List<ChartViewFieldDTO> allFields = getAllChartFields(view);
        Map<String, ColumnPermissionItem> masks = new HashMap<>();
        Set<Long> filterable = permissionManage.filterColumnPermissions(transFields(allFields), masks, view.getTableId(), null)
                .stream().filter(f -> !masks.containsKey(f.getDataeaseName()))
                .map(DatasetTableFieldDTO::getId).collect(Collectors.toSet());
        // Raw enumeration cannot publish masked values or silently shift axis positions.
        requireRawEnumerationFields(view, fieldId, filterable);
        Map<Long, ChartViewFieldDTO> datasetFields = new HashMap<>(datasetFieldMap(
                allFields.stream().filter(f -> filterable.contains(f.getId())).toList()));
        ChartViewFieldDTO count = new ChartViewFieldDTO();
        BeanUtils.copyBean(count, chartViewQueryManage.createCountField(view.getTableId()));
        datasetFields.put(-1L, count);

        // 针对分组切换堆叠时会遇到的问题
        if (StringUtils.equalsIgnoreCase(view.getType(), "bar-stack") || StringUtils.equalsIgnoreCase(view.getType(), "chart-mix-stack")) {
            view.setXAxisExt(new ArrayList<>());
        }

        List<ChartViewFieldDTO> xAxisBase = bindDatasetFields(view.getXAxis(), datasetFields);
        List<ChartViewFieldDTO> xAxis = new ArrayList<>(xAxisBase);
        List<ChartViewFieldDTO> xAxisExt = bindDatasetFields(view.getXAxisExt(), datasetFields);
        if (StringUtils.equalsIgnoreCase(view.getType(), "table-pivot")
                || StringUtils.containsIgnoreCase(view.getType(), "group")
                || ("antv".equalsIgnoreCase(view.getRender()) && "line".equalsIgnoreCase(view.getType()))
                || StringUtils.equalsIgnoreCase(view.getType(), "flow-map")
                || StringUtils.equalsIgnoreCase(view.getType(), "t-heatmap")
                || StringUtils.equalsIgnoreCase(view.getType(), "sankey")
                || StringUtils.equalsIgnoreCase(view.getType(), "box-plot")
        ) {
            xAxis.addAll(xAxisExt);
        }
        List<ChartViewFieldDTO> yAxis = bindDatasetFields(view.getYAxis(), datasetFields);
        if (StringUtils.containsIgnoreCase(view.getType(), "chart-mix")) {
            List<ChartViewFieldDTO> yAxisExt = bindDatasetFields(view.getYAxisExt(), datasetFields);
            yAxis.addAll(yAxisExt);
        }
        if (StringUtils.equalsIgnoreCase(view.getRender(), "antv") && StringUtils.equalsAnyIgnoreCase(view.getType(), "gauge", "liquid")) {
            List<ChartViewFieldDTO> sizeField = bindDatasetFields(getSizeField(view), datasetFields);
            yAxis.addAll(sizeField);
        }
        List<ChartViewFieldDTO> extStack = bindDatasetFields(view.getExtStack(), datasetFields);
        List<ChartViewFieldDTO> extBubble = bindDatasetFields(view.getExtBubble(), datasetFields);
        FilterTreeObj fieldCustomFilter = view.getCustomFilter();

        // 获取数据集,需校验权限
        DatasetGroupInfoDTO table = datasetGroupManage.getQueryDatasetInfo(view.getTableId());
        if (table == null) throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_dataset_permission");
        List<DataSetRowPermissionsTreeDTO> rowPermissionsTree = permissionManage.getRowPermissionsTree(table.getId(), null);

        chartFilterTreeService.searchFieldAndSet(fieldCustomFilter);

        if (ObjectUtils.isEmpty(xAxis) && ObjectUtils.isEmpty(yAxis)) {
            return new RawEnumeration(Collections.emptyList(), Collections.emptyList());
        }

        switch (view.getType()) {
            case "label":
                yAxis = new ArrayList<>();
                if (ObjectUtils.isEmpty(xAxis)) {
                    return new RawEnumeration(Collections.emptyList(), Collections.emptyList());
                }
                break;
            case "indicator":
            case "gauge":
            case "liquid":
                xAxis = new ArrayList<>();
                if (ObjectUtils.isEmpty(yAxis)) {
                    return new RawEnumeration(Collections.emptyList(), Collections.emptyList());
                }
                break;
            case "table-info":
                yAxis = new ArrayList<>();
                if (ObjectUtils.isEmpty(xAxis)) {
                    return new RawEnumeration(Collections.emptyList(), Collections.emptyList());
                }
                break;
            case "table-normal":
                break;
            case "bar-group":
            case "bar-group-stack":
            case "flow-map":
                break;
            default:
        }

        // 获取dsMap,union sql
        Map<String, Object> sqlMap = datasetSQLManage.getUnionSQLForStoredDataset(table.getId(), null);
        String sql = (String) sqlMap.get("sql");
        Map<Long, DatasourceSchemaDTO> dsMap = (Map<Long, DatasourceSchemaDTO>) sqlMap.get("dsMap");
        List<String> dsList = new ArrayList<>();
        for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
            dsList.add(next.getValue().getType());
        }
        boolean needOrder = Utils.isNeedOrder(dsList);
        boolean crossDs = table.getIsCross();
        if (!crossDs) {
            sql = Utils.replaceSchemaAlias(sql, dsMap);
        }

        // 调用数据源的calcite获得data
        DatasourceRequest datasourceRequest = new DatasourceRequest();
        datasourceRequest.setDsList(dsMap);
        datasourceRequest.setIsCross(crossDs);
        List<TableFieldWithValue> tableFieldWithValues = (List<TableFieldWithValue>) sqlMap.get("tableFieldWithValues");
        if (CollectionUtils.isNotEmpty(tableFieldWithValues)) {
            datasourceRequest.setTableFieldWithValues(tableFieldWithValues.stream().map(TableFieldWithValue::copy).toList());
        }

        Provider provider;
        if (crossDs) {
            provider = ProviderFactory.getDefaultProvider();
        } else {
            provider = ProviderFactory.getProvider(dsMap.entrySet().iterator().next().getValue().getType());
        }

        List<String[]> data = new ArrayList<>();

        String querySql = null;
        if (ObjectUtils.isEmpty(dsMap)) {
            DEException.throwException(Translator.get("i18n_datasource_delete"));
        }
        for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
            DatasourceSchemaDTO ds = next.getValue();
            if (StringUtils.isNotEmpty(ds.getStatus()) && "Error".equalsIgnoreCase(ds.getStatus())) {
                DEException.throwException(Translator.get("i18n_invalid_ds"));
            }
        }

        SQLMeta sqlMeta = new SQLMeta();
        Table2SQLObj.table2sqlobj(sqlMeta, null, "(" + sql + ")", crossDs);
        WhereTree2Str.transFilterTrees(sqlMeta, rowPermissionsTree, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);

        if (StringUtils.equalsAnyIgnoreCase(view.getType(), "indicator", "gauge", "liquid")) {
            Quota2SQLObj.quota2sqlObj(sqlMeta, yAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            querySql = SQLProvider.createQuerySQL(sqlMeta, true, needOrder, view);
        } else if (StringUtils.containsIgnoreCase(view.getType(), "stack")) {
            List<ChartViewFieldDTO> xFields = new ArrayList<>();
            xFields.addAll(xAxis);
            xFields.addAll(extStack);
            Dimension2SQLObj.dimension2sqlObj(sqlMeta, xFields, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            Quota2SQLObj.quota2sqlObj(sqlMeta, yAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            querySql = SQLProvider.createQuerySQL(sqlMeta, true, needOrder, view);
        } else if (StringUtils.containsIgnoreCase(view.getType(), "scatter")) {
            List<ChartViewFieldDTO> yFields = new ArrayList<>();
            yFields.addAll(yAxis);
            yFields.addAll(extBubble);
            Dimension2SQLObj.dimension2sqlObj(sqlMeta, xAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            Quota2SQLObj.quota2sqlObj(sqlMeta, yFields, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            querySql = SQLProvider.createQuerySQL(sqlMeta, true, needOrder, view);
        } else if (StringUtils.equalsIgnoreCase("table-info", view.getType())) {
            Dimension2SQLObj.dimension2sqlObj(sqlMeta, xAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            querySql = SQLProvider.createQuerySQL(sqlMeta, false, true, view);
        } else {
            Dimension2SQLObj.dimension2sqlObj(sqlMeta, xAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            Quota2SQLObj.quota2sqlObj(sqlMeta, yAxis, transFields(allFields), crossDs, dsMap, Utils.getParams(transFields(allFields)), view.getCalParams(), pluginManage);
            querySql = SQLProvider.createQuerySQL(sqlMeta, true, needOrder, view);
        }

        querySql = provider.rebuildSQL(querySql, sqlMeta, crossDs, dsMap);
        datasourceRequest.setQuery(querySql);
        logger.debug("calcite chart get field enum sql: " + querySql);

        data = (List<String[]>) provider.fetchResultField(datasourceRequest).get("data");
        List<ChartViewFieldDTO> projected = new ArrayList<>(xAxis);
        if (StringUtils.containsIgnoreCase(view.getType(), "stack")) projected.addAll(extStack);
        if (data.stream().anyMatch(row -> row == null || row.length < projected.size()))
            throw DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        return new RawEnumeration(projected, data);
    }

    private void requireEnumerationDataset(ChartViewDTO view) {
        if (view == null || view.getTableId() == null || !corePermissionManage.checkAuth(
                new BusiPerCheckDTO(view.getTableId(), BusiResourceEnum.DATASET, AuthEnum.READ)))
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
    }

    static void requireEnumerationTarget(List<ChartViewFieldDTO> axis, Long fieldId) {
        if (fieldId == null || axis == null || axis.stream().noneMatch(f -> f != null && Objects.equals(f.getId(), fieldId)))
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
    }

    static void requireRawEnumerationFields(ChartViewDTO view, Long fieldId, Set<Long> filterable) {
        if (fieldId == null || !filterable.contains(fieldId))
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
        for (var axis : Arrays.asList(view.getXAxis(), view.getXAxisExt(),
                view.getExtStack(), view.getExtBubble(), view.getDrillFields())) {
            if (axis == null) continue;
            for (var field : axis) {
                if (field == null || !filterable.contains(field.getId()))
                    throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
            }
        }
        // The built-in count metric is server-defined and is never an enumeration target.
        for (var axis : Arrays.asList(view.getYAxis(), view.getYAxisExt())) {
            if (axis == null) continue;
            for (var field : axis) {
                if (field == null || (!Objects.equals(field.getId(), -1L) && !filterable.contains(field.getId())))
                    throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
            }
        }
    }

    private List<ChartViewFieldDTO> getAllChartFields(ChartViewDTO view) {
        // get all fields
        Map<String, List<ChartViewFieldDTO>> stringListMap = chartViewQueryManage.listByDQ(view.getTableId(), view.getId(), view);
        List<ChartViewFieldDTO> dimensionList = stringListMap.get("dimensionList");
        List<ChartViewFieldDTO> quotaList = stringListMap.get("quotaList");
        List<ChartViewFieldDTO> allFields = new ArrayList<>();
        allFields.addAll(dimensionList);
        allFields.addAll(quotaList);
        return allFields.stream().filter(ele -> ele.getId() != -1L).collect(Collectors.toList());
    }

    private Map<Long, ChartViewFieldDTO> datasetFieldMap(List<ChartViewFieldDTO> allFields) {
        if (CollectionUtils.isEmpty(allFields)) {
            return Collections.emptyMap();
        }
        return allFields.stream().collect(Collectors.toMap(ChartViewFieldDTO::getId, field -> field, (a, b) -> a));
    }

    /**
     * 将请求体中的字段绑定到数据集元数据白名单：仅允许使用白名单字段的 dataeaseName / originName，
     * 其余展示属性仍保留请求值（如 customSort）。未命中白名单时返回 null。
     */
    private ChartViewFieldDTO bindDatasetField(ChartViewFieldDTO field, Map<Long, ChartViewFieldDTO> datasetFields) {
        if (field == null || field.getId() == null || datasetFields == null) {
            return null;
        }
        ChartViewFieldDTO trusted = datasetFields.get(field.getId());
        if (trusted == null) {
            return null;
        }
        ChartViewFieldDTO bound = new ChartViewFieldDTO();
        BeanUtils.copyBean(bound, field);
        // Preserve explicit chart aliases, not obsolete dataset display-name snapshots.
        synchronizeFieldDisplayName(bound, trusted);
        // Preserve presentation/sorting options, never the client-provided physical identity or expression.
        bound.setOriginName(trusted.getOriginName());
        bound.setDataeaseName(trusted.getDataeaseName());
        bound.setDatasetGroupId(trusted.getDatasetGroupId());
        bound.setDatasetTableId(trusted.getDatasetTableId());
        bound.setDatasourceId(trusted.getDatasourceId());
        bound.setChartId(trusted.getChartId());
        bound.setExtField(trusted.getExtField());
        bound.setType(trusted.getType());
        bound.setDeType(trusted.getDeType());
        bound.setDeExtractType(trusted.getDeExtractType());
        bound.setDateFormat(trusted.getDateFormat());
        bound.setDateFormatType(trusted.getDateFormatType());
        bound.setFieldShortName(trusted.getFieldShortName());
        bound.setDbFieldName(trusted.getDbFieldName());
        bound.setParams(trusted.getParams());
        bound.setGroupList(trusted.getGroupList());
        bound.setOtherGroup(trusted.getOtherGroup());
        bound.setDesensitized(trusted.getDesensitized());
        bound.setAgg(trusted.isAgg());
        return bound;
    }

    static void synchronizeFieldDisplayName(ChartViewFieldDTO field, ChartViewFieldDTO trusted) {
        if (StringUtils.isBlank(trusted.getName())) return;
        String oldName = field.getName();
        String alias = field.getChartShowName();
        // Older editors may have stored the inherited name as a chart alias.
        // A distinct nonblank alias remains a chart-local customization.
        if (StringUtils.isBlank(alias) || Objects.equals(alias, oldName)) {
            field.setChartShowName(null);
        }
        field.setName(trusted.getName());
    }

    private static void requireFilterable(Set<Long> permitted,Long id){
        if(id==null||!permitted.contains(id))
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
    }

    private static void requireFilterTree(FilterTreeObj tree,Set<Long> permitted,int depth,int[] count){
        if(tree==null)return;
        if(depth>32)throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        if(tree.getItems()==null)return;
        for(var item:tree.getItems()){
            if(item==null||++count[0]>1000)
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            if("tree".equalsIgnoreCase(item.getType()))requireFilterTree(item.getSubTree(),permitted,depth+1,count);
            else if("item".equalsIgnoreCase(item.getType()))requireFilterable(permitted,item.getFieldId());
            else throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        }
    }

    private List<ChartViewFieldDTO> bindDatasetFields(List<ChartViewFieldDTO> fields, Map<Long, ChartViewFieldDTO> datasetFields) {
        if (CollectionUtils.isEmpty(fields) || datasetFields == null) {
            return new ArrayList<>();
        }
        return fields.stream()
                .map(field -> bindDatasetField(field, datasetFields))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    public void saveChartViewFromVisualization(Set<Long> activeViewIds, Long sceneId, Map<Long, ChartViewDTO> chartViewsInfo) {
        if (MapUtils.isEmpty(chartViewsInfo)) {
            return;
        }
        for (ChartViewDTO view : chartViewsInfo.values()) {
            if (activeViewIds.contains(view.getId())) {
                try {
                    view.setSceneId(sceneId);
                    chartViewQueryManage.save(view);
                } catch (Exception e) {
                    DEException.throwException(e);
                }
            }
        }
    }

    public List<String> getDrillFieldData(ChartViewDTO view, Long fieldId) throws Exception {
        requireEnumerationDataset(view);
        List<ChartViewFieldDTO> drillField = view.getDrillFields();
        requireEnumerationTarget(drillField, fieldId);
        Map<Long, ChartViewFieldDTO> datasetFields = datasetFieldMap(getAllChartFields(view));
        ChartViewFieldDTO targetField = null;
        for (int i = 0; i < drillField.size(); i++) {
            ChartViewFieldDTO tmp = drillField.get(i);
            if (tmp != null && tmp.getId() != null && tmp.getId().equals(fieldId)) {
                targetField = tmp;
                break;
            }
        }
        ChartViewFieldDTO boundField = bindDatasetField(targetField, datasetFields);
        if (boundField == null) {
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
        }
        view.setXAxis(Collections.singletonList(boundField));

        RawEnumeration raw = sqlData(view, fieldId);
        int index = enumerationIndex(raw.dimensions(), fieldId);
        if (index < 0) return Collections.emptyList();
        List<String[]> result = customSort(Optional.ofNullable(boundField.getCustomSort()).orElse(new ArrayList<>()), raw.rows(), index);
        return result.stream().map(row -> row[index]).distinct().collect(Collectors.toList());
    }

    public void encodeData(ChartViewDTO chartViewDTO) {
        if (chartViewDTO.getData() != null) {
            if (chartViewDTO.getType().startsWith("chart-mix")) {
                DatasetUtils.listEncode((List<ChartViewFieldDTO>) ((Map<String, Object>) chartViewDTO.getData().get("left")).get("sourceFields"));
                DatasetUtils.listEncode((List<ChartViewFieldDTO>) ((Map<String, Object>) chartViewDTO.getData().get("right")).get("sourceFields"));
            } else {
                DatasetUtils.listEncode((List<ChartViewFieldDTO>) chartViewDTO.getData().get("sourceFields"));
            }
        }
    }
}
