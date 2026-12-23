package io.dataease.exportCenter.manage;

import com.fasterxml.jackson.core.type.TypeReference;
import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.chart.constant.ChartConstants;
import io.dataease.chart.manage.ChartDataManage;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.chart.manage.ExcelExportContentService;
import io.dataease.constant.CommonConstants;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.manage.PermissionManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.exportCenter.util.ExportCenterUtils;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.view.dto.ChartExtRequest;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.utils.JsonUtil;
import io.dataease.visualization.manage.VisualizationTemplateExtendDataManage;
import jakarta.annotation.Resource;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleConsumer;
import java.util.stream.Collectors;

/**
 * 导出内容准备服务：为导出执行器逐页准备图表/明细数据。
 * 只依赖 manage/Repository/Provider，不依赖任何 *Server。
 */
@Component
public class ExportContentService {

    @Resource
    private DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private PermissionManage permissionManage;
    @Resource
    private VisualizationTemplateExtendDataManage extendDataManage;
    @Resource
    private ChartDataManage chartDataManage;
    @Resource
    private ChartViewManege chartViewManege;

    public ChartViewDTO findExcelData(ChartExcelRequest request) {
        ChartViewDTO chartViewInfo = new ChartViewDTO();
        try {
            ChartViewDTO viewDTO = request.getViewInfo();
            if(viewDTO.getChartExtRequest()==null)viewDTO.setChartExtRequest(new io.dataease.extensions.view.dto.ChartExtRequest());
            viewDTO.getChartExtRequest().setUser(io.dataease.permission.util.V3UserUtil.getUid());
            viewDTO.setIsExcelExport(true);
            viewDTO.setDownloadType(request.getDownloadType());
            //downloadType = dataset 为下载原始名字 这里做数据转换模拟 table-info类型图表导出
            if ("dataset".equals(request.getDownloadType())) {
                viewDTO.setExportDatasetOriginData(true);
                viewDTO.setResultMode(ChartConstants.VIEW_RESULT_MODE.ALL);
                viewDTO.setType("table-info");
                viewDTO.setRender("antv");
                // 要走明细表的逻辑
                viewDTO.setIsPlugin(false);
                List<DatasetTableFieldDTO> sourceFields = datasetTableFieldManage.selectByDatasetGroupId(viewDTO.getTableId());
                // Evaluate dependencies in their stored expression form, before transport encoding.
                sourceFields = permissionManage.filterColumnPermissions(sourceFields, new HashMap<>(), viewDTO.getTableId(), null);
                DatasetUtils.listEncode(sourceFields);
                TypeReference<List<ChartViewFieldDTO>> listTypeReference = new TypeReference<List<ChartViewFieldDTO>>() {
                };
                viewDTO.setXAxis(JsonUtil.parseList(JsonUtil.toJSONString(sourceFields).toString(), listTypeReference));
                viewDTO.getXAxis().forEach(x -> {
                    x.setHide(false);
                    x.setChartShowName(null);
                    if (x.getOrderChecked() != null && x.getOrderChecked()) {
                        x.setSort("asc");
                    }
                });
            }
            viewDTO.setResultCount(exportLimit(viewDTO, getExcelExportLimit(request.getDownloadType())));
            if (CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(viewDTO.getDataFrom())) {
                chartViewInfo = extendDataManage.getChartDataInfo(viewDTO.getId(), viewDTO);
            } else {
                chartViewInfo = chartDataManage.calcData(viewDTO);
            }
            List<Object[]> tableRow = (List) chartViewInfo.getData().get("sourceData");
            if ("dataset".equals(request.getDownloadType())) {
                applyDatasetProjection(request, chartViewInfo, tableRow);
            }
            viewDTO.setData(chartViewInfo.getData());
            request.setDetails(tableRow);
            request.setData(chartViewInfo.getData());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return chartViewInfo;
    }

    static int exportLimit(ChartViewDTO view, int limit) {
        if ("dataset".equals(view.getDownloadType())
                || !("table-info".equals(view.getType()) || "table-normal".equals(view.getType()))) return limit;
        var ext = view.getChartExtRequest();
        Integer cap = ext != null && "custom".equalsIgnoreCase(ext.getResultMode()) ? ext.getResultCount()
                : "custom".equalsIgnoreCase(view.getResultMode()) ? view.getResultCount() : null;
        return cap != null && cap > 0 ? Math.min(limit, cap) : limit;
    }

    public static boolean usesSheetWriter(ChartExcelRequest request) {
        return request.getSheets() != null || "dataset".equals(request.getDownloadType())
                || isTable(request.getViewInfo());
    }

    private static boolean isTable(ChartViewDTO view) {
        return "table-info".equalsIgnoreCase(view.getType()) || "table-normal".equalsIgnoreCase(view.getType());
    }

    /** Both the synchronous download and export center write one chart at a time, in dashboard order. */
    public void writeTable(ChartExcelRequest request, Workbook workbook, CellStyle style, int batchSize,
                           ExcelExportContentService writer, Runnable check, DoubleConsumer progress) {
        var sheets = request.getSheets();
        if (sheets == null) {
            writeSheet(request, null, workbook, style, batchSize, writer, check, progress);
            return;
        }
        check.run();
        var ids = sheets.stream().map(ChartExcelRequest.SheetRequest::getViewId).collect(Collectors.toSet());
        Long sceneId = Long.valueOf(request.getDvId());
        var views = chartViewManege.listBySceneId(sceneId, CommonConstants.RESOURCE_TABLE.CORE, ids)
                .stream().collect(Collectors.toMap(ChartViewDTO::getId, view -> view));
        for (int index = 0; index < sheets.size(); index++) {
            var sheet = sheets.get(index);
            var view = views.remove(sheet.getViewId());
            if (view == null || !Objects.equals(sceneId, view.getSceneId())
                    || !Objects.equals(view.getTableId(), sheet.getTableId())) {
                throw new IllegalStateException("Dashboard chart changed during export");
            }
            view.setChartExtRequest(sheet.getChartExtRequest());
            var part = new ChartExcelRequest();
            part.setViewInfo(view);
            int completed = index;
            writeSheet(part, sheet.getSheetName(), workbook, style, batchSize, writer, check,
                    fraction -> progress.accept((completed + fraction) / sheets.size()));
        }
    }

    private static Sheet createSheet(Workbook workbook, String title) {
        String base = title == null || title.isBlank() ? "数据" + (workbook.getNumberOfSheets() + 1) : title.strip();
        for (int number = 1; ; number++) {
            String suffix = number == 1 ? "" : " (" + number + ")";
            int end = Math.min(base.length(), 31 - suffix.length());
            if (Character.isHighSurrogate(base.charAt(end - 1))) end--;
            String name = WorkbookUtil.createSafeSheetName(base.substring(0, end) + suffix, '_');
            if (workbook.getSheet(name) == null) return workbook.createSheet(name);
        }
    }

    /** 同步和异步表格导出只读取每批一次，按最终授权投影写入，最后追加一条汇总。 */
    @SuppressWarnings("unchecked")
    private void writeSheet(ChartExcelRequest request, String title, Workbook workbook, CellStyle style,
                            int batchSize, ExcelExportContentService writer, Runnable check, DoubleConsumer progress) {
        var view = request.getViewInfo();
        if (view.getChartExtRequest() == null) view.setChartExtRequest(new ChartExtRequest());
        var ext = view.getChartExtRequest();
        boolean paged = isTable(view) || "dataset".equals(request.getDownloadType());
        ext.setPageSize(paged ? (long) Math.min(1_000_000, batchSize) : null);
        ext.setGoPage(paged ? 1L : null);
        ext.setMobileCityKey(null);
        // 屏幕上选择滚动展示的表也要分批查询。只改本次导出副本，保留图表的原始展示设置。
        var attr = new HashMap<String, Object>();
        if (view.getCustomAttr() != null) attr.putAll(view.getCustomAttr());
        var basic = new HashMap<String, Object>();
        if (attr.get("basicStyle") instanceof Map<?, ?> options) basic.putAll((Map<String, Object>) options);
        basic.put("tablePageMode", "page");
        attr.put("basicStyle", basic);
        view.setCustomAttr(attr);
        if (view.getExtStack() != null) view.setExtStack(view.getExtStack().stream().filter(f -> !f.isHide()).toList());
        check.run();
        var first = findExcelData(request);
        if (!paged && view.getType() != null && view.getType().startsWith("chart-mix")) {
            writer.writeMixedChart(createSheet(workbook, title), style, view, check);
            view.setData(null);
            request.setData(null);
            check.run();
            progress.accept(1);
            return;
        }
        long total = first.getTotalItems();
        long pages = paged ? Math.max(1, first.getTotalPage()) : 1;
        if (!paged && (!(first.getData().get("fields") instanceof List<?> fields) || fields.isEmpty())) {
            throw new IllegalStateException("Missing chart export projection");
        }
        var columns = writer.resolveExportFields(view, null);
        var keys = columns.stream().map(ChartViewFieldDTO::getDataeaseName).toList();
        boolean dataset = "dataset".equals(request.getDownloadType());
        var config = paged && !dataset && writer.isSummaryEnabled(view) ? writer.parseSummaryConfig(view) : null;
        Map<?, ?> empty = !dataset && view.getSenior() != null && view.getSenior().get("functionCfg") instanceof Map<?, ?> cfg
                ? cfg : Map.of();
        var controlled = empty.get("emptyDataFieldCtrl") instanceof List<?> fields ? fields : List.of();
        var emptyColumns = new ArrayList<Integer>();
        for (int i = 0; i < keys.size(); i++) if (controlled.contains(keys.get(i))) emptyColumns.add(i);
        var stats = new ExcelExportContentService.SummaryAccumulator();
        var custom = (Map<String, BigDecimal>) first.getData().get("customSumResult");
        Object[] header = columns.stream().map(field -> dataset ? field.getName() : writer.getExportFieldName(field)).toArray();
        var hidden = new ArrayList<Integer>();
        for (int i = 0; i < columns.size(); i++) if (columns.get(i).isHide()) hidden.add(i);
        if (!paged) {
            request.setExcelTypes(columns.stream().filter(field -> !field.isHide())
                    .map(ChartViewFieldDTO::getDeType).toArray(Integer[]::new));
        }
        Sheet sheet = null;
        var state = new ExcelExportContentService.TablePageState();
        int written = 0;
        for (long index = 1; index <= pages; index++) {
            if (index > 1) {
                check.run();
                ext.setGoPage(index);
                var current = findExcelData(request);
                if (current.getTotalItems() != total ||
                        !keys.equals(writer.resolveExportFields(view, null).stream().map(ChartViewFieldDTO::getDataeaseName).toList())) {
                    throw new IllegalStateException("Table projection or size changed during export");
                }
            }
            check.run();
            var details = new ArrayList<>(request.getDetails());
            if (details.stream().anyMatch(row -> row == null || row.length != columns.size())) {
                throw new IllegalStateException("Table column count changed during export");
            }
            if (!emptyColumns.isEmpty()) {
                if ("ignoreData".equals(empty.get("emptyDataStrategy"))) {
                    details.removeIf(row -> {
                        for (int i : emptyColumns) if (row[i] == null) return true;
                        return false;
                    });
                } else if ("setZero".equals(empty.get("emptyDataStrategy"))) {
                    for (var row : details) {
                        for (int i : emptyColumns) if (row[i] == null) row[i] = "0";
                    }
                }
            }
            if (config != null) writer.accumulatePageStats(stats, details, columns, config);
            boolean summary = index == pages && config != null && stats.totalCount > 0;
            if (summary) details.add(writer.buildSummaryRow(columns, config, stats, custom));
            if (sheet == null) sheet = createSheet(workbook, title);
            written += details.size();
            boolean finish = index == pages || written + ext.getPageSize() > 1_000_000;
            if (!details.isEmpty() || finish) {
                details.addFirst(header);
                ExportCenterDownLoadManage.removeColumn(details, hidden);
                writer.writePage(sheet, style, header, details, request.getDetailFields(), request.getExcelTypes(),
                        view, workbook, summary, state, finish);
            }
            if (finish) {
                sheet = null;
                written = 0;
                state = new ExcelExportContentService.TablePageState();
            }
            request.setDetails(null);
            request.setData(null);
            view.setData(null);
            check.run();
            progress.accept((double) index / pages);
        }
    }

    // Use exactly the final authorized SQL projection, never the pre-query field
    // list or a client-supplied header. Reject mismatched rows rather than writing
    // values under the wrong column, including on a policy change between checks.
    static void applyDatasetProjection(ChartExcelRequest request, ChartViewDTO result, List<Object[]> rows) {
        Object metadata = result.getData().get("fields");
        if (!(metadata instanceof List<?> fields) || fields.isEmpty()
                || fields.stream().anyMatch(field -> !(field instanceof ChartViewFieldDTO))
                || rows == null || rows.stream().anyMatch(row -> row == null || row.length != fields.size())) {
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,
                    "i18n_error_version_conflict");
        }
        var projected = fields.stream().map(ChartViewFieldDTO.class::cast).toList();
        request.setHeader(projected.stream().map(ChartViewFieldDTO::getName).toArray(String[]::new));
        request.setExcelTypes(projected.stream().map(ChartViewFieldDTO::getDeType).toArray(Integer[]::new));
        request.setDetailFields(null);
    }

    private int getExcelExportLimit(String downloadType) {
        long viewLimit = ExportCenterUtils.getExportLimit("view");
        if ("dataset".equals(downloadType)) {
            long datasetLimit = ExportCenterUtils.getExportLimit("dataset");
            return Math.toIntExact(Math.min(viewLimit, datasetLimit));
        }
        return Math.toIntExact(viewLimit);
    }
}
