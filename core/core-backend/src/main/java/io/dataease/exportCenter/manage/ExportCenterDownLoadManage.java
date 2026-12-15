package io.dataease.exportCenter.manage;


import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.chart.dto.DeSortField;
import io.dataease.api.chart.dto.ViewDetailField;
import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.api.chart.request.ChartExcelRequestInner;
import io.dataease.api.dataset.dto.DataSetExportRequest;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.api.log.LogApi;
import io.dataease.api.log.dto.LogGridRequest;
import io.dataease.api.permissions.dataset.dto.DataSetRowPermissionsTreeDTO;
import io.dataease.api.permissions.org.api.OrgApi;
import io.dataease.api.permissions.user.api.UserApi;
import io.dataease.api.permissions.user.vo.UserFormVO;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.chart.manage.ExcelExportContentService;
import io.dataease.chart.server.ChartDataServer;
import io.dataease.commons.utils.ExcelWatermarkUtils;
import io.dataease.constant.DeTypeConstants;
import io.dataease.constant.LogOT;
import io.dataease.constant.LogST;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dao.auto.entity.CoreExportTask;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.manage.*;
import io.dataease.datasource.utils.DatasourceUtils;
import io.dataease.engine.sql.SQLProvider;
import io.dataease.engine.trans.*;
import io.dataease.engine.utils.Utils;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exportCenter.dao.auto.mapper.CoreExportTaskRepository;
import io.dataease.exportCenter.util.ExportCenterUtils;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.dto.DatasourceRequest;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.dto.TableFieldWithValue;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.datasource.provider.Provider;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.extensions.view.dto.ChartViewFieldDTO;
import io.dataease.extensions.view.dto.ColumnPermissionItem;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj;
import io.dataease.i18n.Translator;
import io.dataease.log.DeLog;
import io.dataease.model.ExportTaskDTO;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.*;
import io.dataease.visualization.dao.auto.entity.VisualizationWatermark;
import io.dataease.visualization.dao.auto.mapper.VisualizationWatermarkRepository;
import io.dataease.visualization.dto.WatermarkContentDTO;
import io.dataease.websocket.WsMessage;
import io.dataease.websocket.WsService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.DecimalFormat;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Component
@Transactional(rollbackFor = Exception.class)
public class ExportCenterDownLoadManage {
    private static final String PLAIN_NUMBER_FORMAT = "0";

    @Resource
    private PermissionManage permissionManage;
    @Resource
    private QueryPolicyGuard queryPolicy;
    @Autowired
    private WsService wsService;
    @Autowired(required = false)
    private PluginManageApi pluginManage;
    @Value("${dataease.export.core.size:10}")
    private int core;
    @Value("${dataease.export.max.size:10}")
    private int max;
    @Value("${dataease.export.queue.size:100}")
    private int queueSize;

    @Value("${dataease.path.exportData:${dataease.path.data:${dataease.home:${user.dir}}/data}/export/}")
    private String exportData_path;
    @Value("${dataease.export.page.size:50000}")
    private Integer extractPageSize;
    static private List<String> STATUS = Arrays.asList("SUCCESS", "FAILED", "PENDING", "IN_PROGRESS", "ALL");
    @Resource
    private ExportTaskExecutionService exportTaskExecutionService;
    @Resource
    private io.dataease.enterprise.security.EnterpriseExportSecurityService exportSecurity;
    @Resource
    private ExportNodeIdentity exportNodeIdentity;
    @Resource
    private ExcelExportContentService excelExportContentService;
    @Resource
    private ExportContentService exportContentService;
    @Resource
    private VisualizationWatermarkRepository watermarkRepository;
    @Resource
    private ObjectMapper objectMapper;
    @Resource
    private DatasetSQLManage datasetSQLManage;
    @Resource
    private DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private DatasetDataManage datasetDataManage;
    @Resource
    private CoreExportTaskRepository coreExportTaskRepository;
    private static final int SHEET_LIMIT = 1_000_000;
    @Autowired(required = false)
    private LogApi logApi = null;
    @Autowired(required = false)
    private OrgApi orgApi = null;
    @Resource
    private CoreChartViewRepository coreChartViewRepository;
    @Resource
    private CoreDatasetGroupRepository coreDatasetGroupRepository;
    @Resource
    private DatasetGroupManage datasetGroupManage;

    private void applyPreparedParams(DatasourceRequest datasourceRequest, Map<String, Object> sqlMap) {
        if (sqlMap == null) {
            return;
        }
        List<TableFieldWithValue> tableFieldWithValues = (List<TableFieldWithValue>) sqlMap.get("tableFieldWithValues");
        if (CollectionUtils.isEmpty(tableFieldWithValues)) {
            return;
        }
        datasourceRequest.setTableFieldWithValues(tableFieldWithValues.stream().map(TableFieldWithValue::copy).toList());
    }

    private LogApi getLogApi() {
        return logApi;
    }

    @Scheduled(fixedRate = 5000)
    public void checkRunningTask() {
        pollCancelRequests();
        for (String taskId : exportTaskExecutionService.drainCompleted()) {
            try {
                CoreExportTask exportTask = coreExportTaskRepository.findById(taskId).orElse(null);
                if (exportTask == null) {
                    continue;
                }
                ExportTaskDTO exportTaskDTO = new ExportTaskDTO();
                BeanUtils.copyBean(exportTaskDTO, exportTask);
                setExportFromName(exportTaskDTO);
                WsMessage message = new WsMessage(exportTask.getUserId(), "/task-export-topic", exportTaskDTO);
                wsService.releaseMessage(message);
            } catch (Exception ignore) {
            }
        }
    }

    /**
     * 处理其他节点下发的取消标记：本节点任务收到 cancel_flag 后原子取消；
     * 排队任务取消后没有工作线程清理，需要在这里直接删除目录和记录。
     */
    private void pollCancelRequests() {
        List<CoreExportTask> cancelRequests = coreExportTaskRepository.findByCancelFlagTrue();
        String nodeId = exportNodeIdentity.currentInstanceId();
        for (CoreExportTask task : cancelRequests) {
            if (task.getExportMachineName() == null || !task.getExportMachineName().equals(nodeId)) {
                continue;
            }
            ExportTaskExecutionService.CancelResult result = exportTaskExecutionService.cancel(task.getId());
            if (result == ExportTaskExecutionService.CancelResult.QUEUED_CANCELLED
                    || result == ExportTaskExecutionService.CancelResult.NOT_FOUND) {
                cleanupCancelledTask(exportTarget(task.getId()));
            }
        }
    }

    private ExportTaskFileTarget exportTarget(String taskId) {
        Path base = Paths.get(exportData_path).toAbsolutePath().normalize();
        return new ExportTaskFileTarget(taskId, base.resolve(taskId).resolve(taskId + ".xlsx"));
    }

    private void setExportFromName(ExportTaskDTO exportTaskDTO) {
        if (exportTaskDTO.getExportFromType().equalsIgnoreCase("chart")) {
            exportTaskDTO.setExportFromName(coreChartViewRepository.findById(exportTaskDTO.getExportFrom()).orElse(new CoreChartView()).getTitle());
            if (StringUtils.isEmpty(exportTaskDTO.getExportFromName())) {
                ChartExcelRequest request = JsonUtil.parseObject(exportTaskDTO.getParams(), ChartExcelRequest.class);
                if (request.getViewInfo() != null && request.getViewInfo().getId() != null && request.getViewInfo().getId().equals(exportTaskDTO.getExportFrom())) {
                    exportTaskDTO.setExportFromName(request.getViewInfo().getTitle());
                }
            }
        }
        if (exportTaskDTO.getExportFromType().equalsIgnoreCase("dataset")) {
            exportTaskDTO.setExportFromName(coreDatasetGroupRepository.findById(exportTaskDTO.getExportFrom()).orElse(new CoreDatasetGroup()).getName());
        }
        if (exportTaskDTO.getExportFromType().equalsIgnoreCase("log")) {
            exportTaskDTO.setExportFromName("操作日志");
        }
    }



    public void startLogTask(CoreExportTask exportTask, ExportTaskFileTarget exportTarget, Long userId, HashMap<String, Object> request) {
        if (ObjectUtils.isEmpty(getLogApi())) {
            return;
        }
        exportTarget.createParentDirectory();
        String clientIp = IPUtils.get();
        Object proxyObj = request.get("proxy");
        Long proxyOid = ObjectUtils.isNotEmpty(proxyObj) ? Long.parseLong(proxyObj.toString()) : null;
        final List<Long> scope = resolveLogScope(request);
        exportTaskExecutionService.submit(exportTarget.taskId(), () -> {
            coreExportTaskRepository.saveAndFlush(exportTask);
            exportSecurity.installAndRequire(exportTask);
            if (ObjectUtils.isNotEmpty(proxyOid) && proxyOid > 0) {
                V3UserUtil.setProxy(proxyOid);
            }
            IPUtils.set(clientIp);
            LocaleContextHolder.setLocale(parseLocale(request));
            try {
                updateExportTask(exportTarget.taskId(), "IN_PROGRESS", null, null, null, null);
                LogGridRequest logGridRequest = JsonUtil.parseObject(request.get("logGridRequest").toString(), LogGridRequest.class);
                getLogApi().writeExcel(exportTarget.filePath(), logGridRequest, scope);
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    exportSecurity.requireSnapshot(exportTask, exportTask.getUserId(), exportTask.getOrganizationId());
                    updateExportTaskSuccess(exportTarget, "100");
                }
            } catch (Exception e) {
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    LogUtil.error("Failed to export data", e);
                    updateExportTask(exportTarget.taskId(), "FAILED", null, e.getMessage(), null, null);
                }
            } finally {
                LocaleContextHolder.resetLocaleContext();
                IPUtils.remove();
                V3UserUtil.clear();
                io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
            }
        });
    }

    private List<Long> resolveLogScope(HashMap<String, Object> request) {
        Object scopeObj = request.get("logScope");
        if (scopeObj != null) {
            // 新任务:export() 已序列化 JSON 字符串,三态可区分("null"/"[]"/"[...]")
            return JsonUtil.parseObject(scopeObj.toString(), new TypeReference<List<Long>>() {
            });
        }
        if (orgApi != null) {
            // 旧任务兼容:HTTP 线程按页面查询同逻辑重算
            return orgApi.logScope();
        }
        return null;
    }

    private Locale parseLocale(HashMap<String, Object> request) {
        Object localeValue = request.get("locale");
        if (ObjectUtils.isNotEmpty(localeValue)) {
            try {
                return Locale.forLanguageTag(localeValue.toString().replace('_', '-'));
            } catch (Exception e) {
                LogUtil.error(e.getMessage());
            }
        }
        return Locale.getDefault();
    }

    @DeLog(id = "#p2", ot = LogOT.EXPORT, st = LogST.DATASET)
    public void startDatasetTask(CoreExportTask exportTask, ExportTaskFileTarget exportTarget, Long exportFrom, DataSetExportRequest request) {
        exportTarget.createParentDirectory();
        Long uid = V3UserUtil.getUid();
        Long proxyOid = V3UserUtil.getProxy().getProxyOid();
        String clientIp = IPUtils.get();
        exportTaskExecutionService.submit(exportTarget.taskId(), () -> {
            try {
                exportSecurity.installAndRequire(exportTask);
                if (ObjectUtils.isNotEmpty(proxyOid) && proxyOid > 0) {
                    V3UserUtil.setProxy(proxyOid);
                }
                IPUtils.set(clientIp);
                coreExportTaskRepository.saveAndFlush(exportTask);
                updateExportTask(exportTarget.taskId(), "IN_PROGRESS", null, null, null, null);
                try (Workbook wb = new SXSSFWorkbook()) {
                    writeDataset(wb, exportFrom, request, exportTarget.taskId());
                    try (OutputStream out = exportTarget.newOutputStream()) {
                        wb.write(out);
                    }
                }
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    exportSecurity.requireSnapshot(exportTask, exportTask.getUserId(), exportTask.getOrganizationId());
                    updateExportTaskSuccess(exportTarget, "100");
                }

            } catch (Exception e) {
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    LogUtil.error("Failed to export data", e);
                    updateExportTask(exportTarget.taskId(), "FAILED", null, e.getMessage(), null, null);
                }
            } finally {
                IPUtils.remove();
                V3UserUtil.clear();
                io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
            }
        });
    }

    @DeLog(id = "#p2.viewId", ot = LogOT.EXPORT, st = LogST.PANEL)
    public void startPanelViewTask(CoreExportTask exportTask, ExportTaskFileTarget exportTarget, ChartExcelRequest request) {
        startViewTask(exportTask, exportTarget, request);
    }

    @DeLog(id = "#p2.viewId", ot = LogOT.EXPORT, st = LogST.SCREEN)
    public void startDataVViewTask(CoreExportTask exportTask, ExportTaskFileTarget exportTarget, ChartExcelRequest request) {
        startViewTask(exportTask, exportTarget, request);
    }

    public static void removeColumn(List<Object[]> list, List<Integer> columnIndexs) {
        if (list == null || list.isEmpty() || columnIndexs == null || columnIndexs.isEmpty()) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            Object[] originalRow = list.get(i);
            Object[] newRow = new Object[originalRow.length - columnIndexs.size()];
            int newIndex = 0;
            for (int j = 0; j < originalRow.length; j++) {
                if (!columnIndexs.contains(j)) {
                    newRow[newIndex++] = originalRow[j];
                }
            }
            list.set(i, newRow);
        }
    }

    public void startViewTask(CoreExportTask exportTask, ExportTaskFileTarget exportTarget, ChartExcelRequest request) {
        exportTarget.createParentDirectory();
        Long uid = V3UserUtil.getUid();
        Long proxyOid = V3UserUtil.getProxy().getProxyOid();
        String clientIp = IPUtils.get();
        exportTaskExecutionService.submit(exportTarget.taskId(), () -> {
            try {
                exportSecurity.installAndRequire(exportTask);
                if (ObjectUtils.isNotEmpty(proxyOid) && proxyOid > 0) {
                    V3UserUtil.setProxy(proxyOid);
                }
                IPUtils.set(clientIp);
                coreExportTaskRepository.saveAndFlush(exportTask);
                updateExportTask(exportTarget.taskId(), "IN_PROGRESS", null, null, null, null);
                try (Workbook wb = new SXSSFWorkbook()) {
                    CellStyle cellStyle = wb.createCellStyle();
                    Font font = wb.createFont();
                    font.setFontHeightInPoints((short) 12);
                    font.setBold(true);
                    cellStyle.setFont(font);
                    cellStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
                    cellStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

                    List<Object[]> details = new ArrayList<>();
                    Sheet detailsSheet;
                    Integer sheetIndex = 1;
                    if ("dataset".equals(request.getDownloadType()) || request.getViewInfo().getType().equalsIgnoreCase("table-info") || request.getViewInfo().getType().equalsIgnoreCase("table-normal")) {
                        boolean summaryEnabled = !"dataset".equals(request.getDownloadType()) && excelExportContentService.isSummaryEnabled(request.getViewInfo());
                        ExcelExportContentService.SummaryConfig summaryConfig = null;
                        ExcelExportContentService.SummaryAccumulator summaryAcc = null;
                        List<ChartViewFieldDTO> allExportColumns = null;
                        Map<String, java.math.BigDecimal> customSumResult = null;
                        if (summaryEnabled) {
                            summaryConfig = excelExportContentService.parseSummaryConfig(request.getViewInfo());
                            summaryAcc = new ExcelExportContentService.SummaryAccumulator();
                            allExportColumns = excelExportContentService.getAllExportColumns(request.getViewInfo());
                        }

                        request.getViewInfo().getChartExtRequest().setPageSize(Long.valueOf(extractPageSize));
                        ChartViewDTO chartViewDTO = exportContentService.findExcelData(request);
                        for (long i = 1; i < chartViewDTO.getTotalPage() + 1; i++) {
                            request.getViewInfo().getChartExtRequest().setGoPage(i);
                            request.getViewInfo().setExtStack(request.getViewInfo().getExtStack().stream().filter(ele -> !ele.isHide()).collect(Collectors.toList()));
                            ChartViewDTO pageDto = exportContentService.findExcelData(request);
                            details.addAll(request.getDetails());

                            if (summaryEnabled) {
                                excelExportContentService.accumulatePageStats(summaryAcc, request.getDetails(), allExportColumns, summaryConfig);
                                if (i == chartViewDTO.getTotalPage() && pageDto.getData() != null && pageDto.getData().get("customSumResult") != null) {
                                    customSumResult = (Map<String, java.math.BigDecimal>) pageDto.getData().get("customSumResult");
                                }
                            }

                            if (((details.size() + extractPageSize) > SHEET_LIMIT) || i == chartViewDTO.getTotalPage()) {
                                boolean hasSummaryRow = i == chartViewDTO.getTotalPage() && summaryEnabled && summaryAcc.totalCount > 0;
                                if (hasSummaryRow) {
                                    Object[] totalRow = excelExportContentService.buildSummaryRow(allExportColumns, summaryConfig, summaryAcc, customSumResult);
                                    details.add(totalRow);
                                }

                                detailsSheet = wb.createSheet("数据" + sheetIndex);
                                Integer[] excelTypes = request.getExcelTypes();
                                ViewDetailField[] detailFields = request.getDetailFields();
                                Object[] header = excelExportContentService.filterExportHeader(request.getHeader(), request.getViewInfo());
                                details.add(0, header);
                                List<Integer> columnIndexs = excelExportContentService.getHiddenExportColumnIndexes(header, request.getViewInfo());
                                removeColumn(details, columnIndexs);
                                excelExportContentService.setExcelData(detailsSheet, cellStyle, header, details, detailFields, excelTypes, null, request.getViewInfo(), wb, hasSummaryRow);
                                sheetIndex++;
                                details.clear();
                            }
                            double exportProgress = (double) ((double) i / (chartViewDTO.getTotalPage()));
                            DecimalFormat df = new DecimalFormat("#.##");
                            String formattedResult = df.format((exportProgress) * 100);
                            updateExportTask(exportTarget.taskId(), "IN_PROGRESS", formattedResult, null, null, null);
                        }
                    } else {
                        downloadNotTableInfoData(request, wb);
                    }
                    this.addWatermarkTools(wb);

                    try (OutputStream outputStream = exportTarget.newOutputStream()) {
                        wb.write(outputStream);
                        outputStream.flush();
                    }
                }
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    exportSecurity.requireSnapshot(exportTask, exportTask.getUserId(), exportTask.getOrganizationId());
                    updateExportTaskSuccess(exportTarget, "100");
                }
            } catch (Exception e) {
                if (isCancelled(exportTarget.taskId())) {
                    cleanupCancelledTask(exportTarget);
                } else {
                    LogUtil.error("Failed to export data", e);
                    updateExportTask(exportTarget.taskId(), "FAILED", null, e.getMessage(), null, null);
                }
            } finally {
                IPUtils.remove();
                V3UserUtil.clear();
                io.dataease.enterprise.security.EnterpriseIdentityContext.clear();
            }
        });
    }

    private void updateExportTask(String taskId, String exportStatus, String exportProgress, String msg, Double fileSize, String fileSizeUnit) {
        CoreExportTask exportTask = coreExportTaskRepository.findById(taskId).orElse(null);
        if (exportTask == null) return;
        exportTask.setExportStatus(exportStatus);
        if (exportProgress != null) exportTask.setExportProgress(exportProgress);
        if (msg != null) exportTask.setMsg(msg);
        if (fileSize != null) exportTask.setFileSize(fileSize);
        if (fileSizeUnit != null) exportTask.setFileSizeUnit(fileSizeUnit);
        coreExportTaskRepository.saveAndFlush(exportTask);
    }

    private void downloadNotTableInfoData(ChartExcelRequest request, Workbook wb) {
        exportContentService.findExcelData(request);
        //给单元格设置样式
        CellStyle cellStyle = wb.createCellStyle();
        Font font = wb.createFont();
        //设置字体大小
        font.setFontHeightInPoints((short) 12);
        //设置字体加粗
        font.setBold(true);
        //给字体设置样式
        cellStyle.setFont(font);
        //设置单元格背景颜色
        cellStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        //设置单元格填充样式(使用纯色背景颜色填充)
        cellStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        if (CollectionUtils.isEmpty(request.getMultiInfo())) {
            if (request.getViewInfo().getType().equalsIgnoreCase("chart-mix-dual-line")) {
            } else {
                List<Object[]> details = request.getDetails();
                Integer[] excelTypes = request.getExcelTypes();
                details.add(0, request.getHeader());
                ViewDetailField[] detailFields = request.getDetailFields();
                Object[] header = request.getHeader();
                Sheet detailsSheet = wb.createSheet("数据");
                if (request.getViewInfo().getType().equalsIgnoreCase("table-normal")) {
                    excelExportContentService.setExcelData(detailsSheet, cellStyle, header, details, detailFields, excelTypes, request.getViewInfo(), wb);
                } else {
                    excelExportContentService.setExcelData(detailsSheet, cellStyle, header, details, detailFields, excelTypes, request.getViewInfo(), null);
                }
            }
        } else {
            //多个sheet
            for (int i = 0; i < request.getMultiInfo().size(); i++) {
                ChartExcelRequestInner requestInner = request.getMultiInfo().get(i);

                List<Object[]> details = requestInner.getDetails();
                Integer[] excelTypes = requestInner.getExcelTypes();
                details.add(0, requestInner.getHeader());
                ViewDetailField[] detailFields = requestInner.getDetailFields();
                Object[] header = requestInner.getHeader();
                //明细sheet
                Sheet detailsSheet = wb.createSheet("数据 " + (i + 1));
                excelExportContentService.setExcelData(detailsSheet, cellStyle, header, details, detailFields, excelTypes, request.getViewInfo(), null);
            }
        }
    }

    private void updateExportTaskSuccess(ExportTaskFileTarget exportTarget, String exportProgress) {
        try {
            ExportTaskFileTarget.FileSize fileSize = exportTarget.readFileSize();
            updateExportTask(exportTarget.taskId(), "SUCCESS", exportProgress, null, fileSize.size(), fileSize.unit());
        } catch (IOException e) {
            DEException.throwException(e);
        }
    }

    private boolean isCancelled(String taskId) {
        ExportTaskExecutionService.ExportTaskHandle handle = exportTaskExecutionService.get(taskId);
        return handle == null
                || handle.state == ExportTaskState.CANCELLING
                || handle.state == ExportTaskState.CANCELLED;
    }

    private void cleanupCancelledTask(ExportTaskFileTarget exportTarget) {
        String taskId = exportTarget.taskId();
        try {
            Path exportBasePath = Paths.get(exportData_path).toAbsolutePath().normalize();
            Path exportTaskPath = exportBasePath.resolve(taskId).normalize();
            if (exportTaskPath.startsWith(exportBasePath) && Files.exists(exportTaskPath)) {
                Files.walkFileTree(exportTaskPath, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        Files.deleteIfExists(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                        if (exc != null) {
                            throw exc;
                        }
                        Files.deleteIfExists(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
        } catch (IOException e) {
            LogUtil.error("Failed to cleanup cancelled export task " + taskId, e);
        }
        coreExportTaskRepository.deleteById(taskId);
    }

    public void addWatermarkTools(Workbook wb) {
        addWatermarkTools(wb, null);
    }

    public void addWatermarkTools(Workbook wb, Map<Sheet, int[]> sheetBounds) {
        VisualizationWatermark watermark = watermarkRepository.findById("system_default").orElse(null);
        if (watermark == null || StringUtils.isBlank(watermark.getSettingContent())) {
            return;
        }
        WatermarkContentDTO watermarkContent;
        try {
            // 配置损坏必须中止导出，不能与合法 JSON null 一样跳过水印。
            watermarkContent = objectMapper.readerFor(WatermarkContentDTO.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(watermark.getSettingContent());
        } catch (JsonProcessingException e) {
            throw DEException.getException(Translator.get("i18n_watermark_config_invalid"));
        }
        if (watermarkContent == null || !Boolean.TRUE.equals(watermarkContent.getEnable()) || !Boolean.TRUE.equals(watermarkContent.getExcelEnable())) {
            return;
        }
        UserFormVO userInfo = CommonBeanFactory.getBean(UserApi.class).queryById(V3UserUtil.getUid());
        // 在主逻辑中添加水印
        int watermarkPictureIdx = ExcelWatermarkUtils.addWatermarkImage(wb, watermarkContent, userInfo); // 生成水印图片并获取 ID
        for (Sheet sheet : wb) {
            int[] bounds = sheetBounds == null ? null : sheetBounds.get(sheet);
            if (bounds == null) {
                ExcelWatermarkUtils.addWatermarkToSheet(sheet, watermarkPictureIdx);
            } else {
                ExcelWatermarkUtils.addWatermarkToSheet(sheet, watermarkPictureIdx, bounds[0], bounds[1]);
            }
        }
    }

    public void download(ExportTaskFileTarget exportTarget, String downloadFileName, HttpServletResponse response) throws Exception {
        response.setContentType("application/octet-stream");
        String encodedFileName = URLEncoder.encode(downloadFileName, StandardCharsets.UTF_8);
        response.setHeader("Content-Disposition", "attachment; filename=\"" + encodedFileName + "\"; filename*=utf-8''" + encodedFileName);
        try (InputStream fileInputStream = exportTarget.newInputStream(); OutputStream outputStream = response.getOutputStream()) {
            fileInputStream.transferTo(outputStream);
            outputStream.flush();
            response.flushBuffer();
        } catch (IOException e) {
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void downloadDataset(DataSetExportRequest request, HttpServletResponse response,
                                QueryPolicyGuard.Snapshot snapshot) throws Exception {
        try (Workbook wb = new SXSSFWorkbook()) {
            writeDataset(wb, request.getId(), request, null);
            // Check the live session and committed policy after all queries and watermark work.
            queryPolicy.requireCurrent(snapshot, request.getId());
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setHeader("Content-disposition", "attachment;filename="
                    + URLEncoder.encode(request.getFilename(), StandardCharsets.UTF_8) + ".xlsx");
            OutputStream out = response.getOutputStream();
            wb.write(out);
            out.flush();
        } catch (DEException failure) {
            throw failure;
        } catch (Exception e) {
            DEException.throwException(e);
        }
    }

    void writeDataset(Workbook wb, Long exportFrom, DataSetExportRequest request, String taskId) throws Exception {
        CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(exportFrom).orElse(null);
        if (coreDatasetGroup == null) {
            throw new Exception("Not found dataset group: " + exportFrom);
        }
        DatasetGroupInfoDTO dto = new DatasetGroupInfoDTO();
        BeanUtils.copyBean(dto, coreDatasetGroup);
        dto.setUnionSql(null);
        List<UnionDTO> unionDTOList = JsonUtil.parseList(coreDatasetGroup.getInfo(), new TypeReference<>() {
        });
        dto.setUnion(unionDTOList);
        List<DatasetTableFieldDTO> dsFields = datasetTableFieldManage.selectByDatasetGroupId(exportFrom);
        List<DatasetTableFieldDTO> allFields = dsFields.stream().map(ele -> {
            DatasetTableFieldDTO datasetTableFieldDTO = new DatasetTableFieldDTO();
            BeanUtils.copyBean(datasetTableFieldDTO, ele);
            datasetTableFieldDTO.setFieldShortName(ele.getDataeaseName());
            return datasetTableFieldDTO;
        }).collect(Collectors.toList());
        if (ObjectUtils.isEmpty(allFields)) {
            DEException.throwException(Translator.get("i18n_no_fields"));
        }
        dto.setAllFields(allFields);

        Map<String, Object> sqlMap = datasetSQLManage.getUnionSQLForStoredDataset(dto.getId(), null);
        String sql = (String) sqlMap.get("sql");
        Map<String, ColumnPermissionItem> desensitizationList = new HashMap<>();
        allFields = permissionManage.filterColumnPermissions(allFields, desensitizationList, dto.getId(), null);
        if (ObjectUtils.isEmpty(allFields)) {
            DEException.throwException(Translator.get("i18n_no_column_permission"));
        }
        dto.setAllFields(allFields);
        datasetDataManage.buildFieldName(sqlMap, allFields);
        Map<Long, DatasourceSchemaDTO> dsMap = (Map<Long, DatasourceSchemaDTO>) sqlMap.get("dsMap");
        DatasourceUtils.checkDsStatus(dsMap);
        List<String> dsList = new ArrayList<>();
        for (Map.Entry<Long, DatasourceSchemaDTO> next : dsMap.entrySet()) {
            dsList.add(next.getValue().getType());
        }
        boolean needOrder = Utils.isNeedOrder(dsList);
        boolean crossDs = dto.getIsCross();
        if (!crossDs) {
            if (datasetDataManage.notFullDs.contains(dsMap.entrySet().iterator().next().getValue().getType()) && (boolean) sqlMap.get("isFullJoin")) {
                DEException.throwException(Translator.get("i18n_not_full"));
            }
            sql = Utils.replaceSchemaAlias(sql, dsMap);
        }
        List<DataSetRowPermissionsTreeDTO> rowPermissionsTree =
                new ArrayList<>(permissionManage.getRowPermissionsTree(dto.getId(), null));
        if (StringUtils.isNotEmpty(request.getExpressionTree())) {
            DatasetRowPermissionsTreeObj datasetRowPermissionsTreeObj = JsonUtil.parseObject(request.getExpressionTree(), DatasetRowPermissionsTreeObj.class);
            permissionManage.validateExportFilter(datasetRowPermissionsTreeObj, dto.getId(), allFields, desensitizationList);
            DataSetRowPermissionsTreeDTO dataSetRowPermissionsTreeDTO = new DataSetRowPermissionsTreeDTO();
            dataSetRowPermissionsTreeDTO.setTree(datasetRowPermissionsTreeObj);
            dataSetRowPermissionsTreeDTO.setExportData(true);
            rowPermissionsTree.add(dataSetRowPermissionsTreeDTO);
        }

        Provider provider;
        if (crossDs) {
            provider = ProviderFactory.getDefaultProvider();
        } else {
            provider = ProviderFactory.getProvider(dsList.getFirst());
        }
        SQLMeta sqlMeta = new SQLMeta();
        Table2SQLObj.table2sqlobj(sqlMeta, null, "(" + sql + ")", crossDs);
        Field2SQLObj.field2sqlObj(sqlMeta, allFields, allFields, crossDs, dsMap, Utils.getParams(allFields), null, pluginManage);
        WhereTree2Str.transFilterTrees(sqlMeta, rowPermissionsTree, allFields, crossDs, dsMap, Utils.getParams(allFields), null, pluginManage);
        List<DeSortField> sortFields = new ArrayList<>();
        for (DatasetTableFieldDTO field : allFields) {
            if (field.getOrderChecked() != null && field.getOrderChecked()) {
                DeSortField sortField = new DeSortField();
                BeanUtils.copyBean(sortField, field);
                sortField.setOrderDirection("asc");
                sortFields.add(sortField);
            }
        }
        dto.setSortFields(sortFields);
        DatasetOrder2SQLObj.getOrders(sqlMeta, dto.getSortFields(), allFields);
        String replaceSql = provider.rebuildSQL(SQLProvider.createQuerySQL(sqlMeta, false, false, false), sqlMeta, crossDs, dsMap);
        Long totalCount = datasetDataManage.countExportRows(dto, replaceSql, sqlMap);
        long rows = Math.min(totalCount, ExportCenterUtils.getExportLimit("dataset"));
        boolean paged = rows > Math.min(SHEET_LIMIT, extractPageSize);
        if (paged && !crossDs && dsList.stream().anyMatch("StarRocks"::equalsIgnoreCase)) {
            // Break ties on distributed LIMIT/OFFSET pages using only the allowed projection.
            List<DeSortField> ties = new ArrayList<>();
            for (DatasetTableFieldDTO field : allFields) {
                if (!Boolean.TRUE.equals(field.getOrderChecked())) {
                    DeSortField sort = new DeSortField();
                    sort.setId(field.getId());
                    sort.setOrderDirection("asc");
                    ties.add(sort);
                }
            }
            DatasetOrder2SQLObj.getOrders(sqlMeta, ties, allFields);
        }
        boolean ordered = needOrder || paged;
        writeDatasetRows(wb, allFields, rows, extractPageSize, (offset, count) -> {
            if (taskId != null && isCancelled(taskId)) {
                throw new java.util.concurrent.CancellationException();
            }
            String querySQL = SQLProvider.createQuerySQLWithLimit(sqlMeta, false, ordered, false, offset, count);
            DatasourceRequest source = new DatasourceRequest();
            source.setQuery(provider.rebuildSQL(querySQL, sqlMeta, crossDs, dsMap));
            source.setDsList(dsMap);
            source.setIsCross(crossDs);
            applyPreparedParams(source, sqlMap);
            var preview = datasetDataManage.buildExportData(provider.fetchResultField(source),
                    dto.getAllFields(), desensitizationList);
            return (List<Map<String, Object>>) preview.get("data");
        }, written -> {
            if (taskId != null) {
                String progress = new DecimalFormat("#.##").format(written * 100.0 / rows);
                updateExportTask(taskId, "IN_PROGRESS", progress, null, null, null);
            }
        });
        addWatermarkTools(wb);
    }

    @FunctionalInterface
    interface DatasetPage {
        List<Map<String, Object>> fetch(int offset, int count) throws Exception;
    }

    static void writeDatasetRows(Workbook wb, List<DatasetTableFieldDTO> fields, long rows, int pageSize,
                                 DatasetPage source, java.util.function.LongConsumer progress) throws Exception {
        if (pageSize < 1 || rows < 0 || rows > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid dataset export size");
        }
        CellStyle header = wb.createCellStyle();
        Font font = wb.createFont();
        font.setFontHeightInPoints((short) 12);
        font.setBold(true);
        header.setFont(font);
        header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        CellStyle integer = wb.createCellStyle();
        integer.setDataFormat(wb.createDataFormat().getFormat(PLAIN_NUMBER_FORMAT));

        // The SQL offset is global. Only the Excel row index restarts at each sheet.
        int offset = 0;
        do {
            Sheet sheet = wb.createSheet("数据" + (wb.getNumberOfSheets() + 1));
            Row title = sheet.createRow(0);
            for (int j = 0; j < fields.size(); j++) {
                Cell cell = title.createCell(j);
                cell.setCellValue(fields.get(j).getName());
                cell.setCellStyle(header);
                sheet.setColumnWidth(j, 255 * 20);
            }
            int end = offset + (int) Math.min(SHEET_LIMIT, rows - offset);
            int rowIndex = 1;
            while (offset < end) {
                int count = Math.min(pageSize, end - offset);
                List<Map<String, Object>> page = source.fetch(offset, count);
                if (page.size() != count) {
                    throw DEException.of(io.dataease.exception.ErrorCategory.CONFLICT, "i18n_error_version_conflict");
                }
                for (var values : page) {
                    Row row = sheet.createRow(rowIndex++);
                    for (int j = 0; j < fields.size(); j++) {
                        var field = fields.get(j);
                        String value = Objects.toString(values.get(field.getDataeaseName()), null);
                        setDatasetCellValue(row.createCell(j), field, value, integer);
                    }
                }
                offset += count;
                progress.accept(offset);
            }
        } while (offset < rows);
    }

    private static void setDatasetCellValue(Cell cell, DatasetTableFieldDTO field, String value, CellStyle integer) {
        boolean integral = Objects.equals(field.getDeType(), DeTypeConstants.DE_INT);
        if ((integral || Objects.equals(field.getDeType(), DeTypeConstants.DE_FLOAT)) && StringUtils.isNotEmpty(value)) {
            try {
                BigDecimal number = new BigDecimal(value);
                if (integral) {
                    cell.setCellStyle(integer);
                }
                ExcelExportContentService.setNumericCellValue(cell, number, value);
                return;
            } catch (NumberFormatException ignored) {
                // Preserve masked values and non-numeric source text.
            }
        }
        cell.setCellValue(value);
    }
}
