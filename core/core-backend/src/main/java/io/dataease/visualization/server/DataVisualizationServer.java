package io.dataease.visualization.server;
import io.dataease.utils.LogUtil;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.querydsl.core.Tuple;
import com.querydsl.core.types.Projections;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.permissions.auth.api.InteractiveAuthApi;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.api.permissions.auth.vo.PermissionValVO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.result.ResultCode;
import io.dataease.api.report.bo.DatasetPermissionTemplate;
import io.dataease.api.template.dto.TemplateManageFileDTO;
import io.dataease.api.template.dto.VisualizationTemplateExtendDataDTO;
import io.dataease.api.visualization.DataVisualizationApi;
import io.dataease.api.visualization.dto.VisualizationViewTableDTO;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.api.visualization.request.VisualizationAppExportRequest;
import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.visualization.vo.*;
import io.dataease.auth.DeLinkPermit;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.chart.manage.ChartDataManage;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.commons.constants.DataVisualizationConstants;
import io.dataease.commons.constants.OptConstants;
import io.dataease.commons.utils.EntityConverter;
import io.dataease.constant.CommonConstants;
import io.dataease.constant.LogOT;
import io.dataease.dao.auto.entity.*;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.dao.auto.repo.PerBusiResourceRepository;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetTableRepository;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.datasource.dao.auto.entity.QCoreDatasourceTask;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.datasource.provider.ExcelUtils;
import io.dataease.datasource.server.DatasourceServer;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.resource.RootFolderCreatePermissionManage;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.vo.DatasourceConfiguration;
import io.dataease.extensions.view.dto.ChartViewDTO;
import io.dataease.i18n.Translator;
import io.dataease.license.manage.CoreLicManage;
import io.dataease.license.utils.LicenseUtil;
import io.dataease.log.DeLog;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.BusiNodeVO;
import io.dataease.model.ResourceDeleteRequest;
import io.dataease.operation.manage.CoreOptRecentManage;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.result.PageResult;
import io.dataease.system.manage.CorePermissionManage;
import io.dataease.system.manage.CoreUserManage;
import io.dataease.template.dao.auto.entity.VisualizationTemplate;
import io.dataease.template.dao.auto.entity.VisualizationTemplateExtendData;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateExtendDataRepository;
import io.dataease.template.dao.auto.mapper.VisualizationTemplateRepository;
import io.dataease.template.manage.TemplateCenterManage;
import io.dataease.utils.*;
import io.dataease.visualization.dao.auto.entity.*;
import io.dataease.visualization.dao.auto.mapper.*;
import io.dataease.visualization.manage.*;
import io.dataease.visualization.utils.VisualizationUtils;
import io.dataease.visualization.utils.ImportReferenceRemapper;
import jakarta.annotation.Resource;
import jakarta.persistence.criteria.Predicate;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;
import java.util.stream.Collectors;


@RestController
@RequestMapping("/dataVisualization")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class DataVisualizationServer implements DataVisualizationApi {
    @Resource
    private RootFolderCreatePermissionManage rootFolderCreatePermissionManage;

    private BusiResourceEnum destinationType(String type) {
        if ("dashboard".equals(type)) return BusiResourceEnum.PANEL;
        if ("dataV".equals(type)) return BusiResourceEnum.SCREEN;
        throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
    }
    @Autowired
    private ImportedImageManage importedImages;
    @Resource
    private JPAQueryFactory queryFactory;
    @Resource
    private CoreChartViewRepository coreChartViewRepository;
    @Resource
    private SnapshotCoreChartViewRepository snapshotCoreChartViewRepository;
    @Resource
    private DataVisualizationInfoRepository dataVisualizationInfoRepository;

    @Resource
    private PerBusiResourceRepository perBusiResourceRepository;

    @Resource
    private ChartViewManege chartViewManege;

    @Resource
    private CoreVisualizationManage coreVisualizationManage;

    @Resource
    private VisualizationDraftManage visualizationDraftManage;

    @Resource
    private ChartDataManage chartDataManage;
    @Resource
    private io.dataease.ai.scene.report.AiReportFormulaCommitService aiReportFormulaCommit;
    // Resolve only when a canvas actually contains a combination component.
    // The AI draft service itself depends on this native visualization API.
    @Autowired
    private org.springframework.beans.factory.ObjectProvider<io.dataease.ai.scene.report.AiReportCombinationCanvasService> aiCombinationCanvas;

    @Resource
    private VisualizationTemplateRepository visualizationTemplateRepository;

    @Resource
    private TemplateCenterManage templateCenterManage;

    @Resource
    private StaticResourceServer staticResourceServer;

    @Resource
    private VisualizationTemplateExtendDataRepository templateExtendDataRepository;

    @Resource
    private CoreOptRecentManage coreOptRecentManage;

    @Resource
    private VisualizationWatermarkRepository visualizationWatermarkRepository;

    @Resource
    private DatasetGroupManage datasetGroupManage;

    @Resource
    private CoreDatasetGroupRepository coreDatasetGroupRepository;

    @Resource
    private CoreDatasetTableRepository coreDatasetTableRepository;

    @Resource
    private CoreDatasetTableFieldRepository coreDatasetTableFieldRepository;

    @Autowired
    private CoreDatasourceRepository coreDatasourceRepository;

    @Resource
    private CoreBusiManage coreBusiManage;

    @Resource
    private CoreLicManage coreLicManage;

    @Resource
    private CoreUserManage coreUserManage;
    @Resource
    private CorePermissionManage corePermissionManage;
    @Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard resourceGuard;
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService resourceAuthorization;
    @Resource
    private io.dataease.dataset.manage.DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision publicationPolicyRevision;
    @Resource
    private io.dataease.enterprise.service.PerformanceMonitor performanceMonitor;
    @Resource
    private DatasourceServer datasourceServer;

    @Resource
    private SnapshotDataVisualizationInfoRepository snapshotDataVisualizationInfoRepository;
    @Resource
    @Autowired
    private VisualizationLinkJumpRepository visualizationLinkJumpRepository;
    @Autowired
    private VisualizationLinkageRepository visualizationLinkageRepository;
    @Resource
    private VisualizationLinkJumpManage visualizationLinkJumpManage;

    @Resource
    private VisualizationLinkageManage visualizationLinkageManage;

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public DataVisualizationVO findCopyResource(Long dvId, String busiFlag) {
        DataVisualizationInfo resource = requireVisualizationDraftAccess(dvId);
        if (!Objects.equals(resource.getPid(), -1L)) {
            denyVisualizationRead();
        }
        DataVisualizationVO result = Objects.requireNonNull(CommonBeanFactory.proxy(this.getClass())).findById(new DataVisualizationBaseRequest(dvId, resource.getType(), CommonConstants.RESOURCE_TABLE.SNAPSHOT, DataVisualizationConstants.QUERY_SOURCE.MAIN_EDIT));
        if (result != null && result.getPid() == -1) {
            return result;
        } else {
            return null;
        }
    }

    @DeLinkPermit("#p0.id")
    @DeLog(id = "#p0.id", ot = LogOT.READ, stExp = "#p0.busiFlag")
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public DataVisualizationVO findById(DataVisualizationBaseRequest request) {
        if (request == null) throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        long canvasStarted=System.nanoTime();
        var permissionSnapshot = queryPolicy.capturePermissions();
        Long dvId = request.getId();
        String busiFlag = request.getBusiFlag();
        String resourceTable = StringUtils.defaultIfBlank(request.getResourceTable(), CommonConstants.RESOURCE_TABLE.CORE)
                .trim().toLowerCase(Locale.ROOT);
        if (!CommonConstants.RESOURCE_TABLE.CORE.equals(resourceTable)
                && !CommonConstants.RESOURCE_TABLE.SNAPSHOT.equals(resourceTable)) {
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        request.setResourceTable(resourceTable);
        boolean publishedRead = CommonConstants.RESOURCE_TABLE.CORE.equals(resourceTable)
                && !DataVisualizationConstants.QUERY_SOURCE.MAIN_EDIT.equals(request.getSource());
        long publicationBefore = publishedRead ? publicationPolicyRevision.publicationCurrent(dvId) : 0;
        DataVisualizationInfo visible = requireVisualizationPermission(dvId, AuthEnum.READ);
        busiFlag = visible.getType();
        request.setBusiFlag(busiFlag);
        if (CommonConstants.RESOURCE_TABLE.SNAPSHOT.equals(resourceTable)
                || DataVisualizationConstants.QUERY_SOURCE.MAIN_EDIT.equals(request.getSource())) {
            // Authorize before reading drafts or recovering a snapshot, regardless of the claimed source.
            DataVisualizationInfo resource = requireVisualizationDraftAccess(dvId);
            busiFlag = resource.getType();
            request.setBusiFlag(busiFlag);
        }
        if (DataVisualizationConstants.QUERY_SOURCE.MAIN_EDIT.equals(request.getSource())) {
            visualizationDraftManage.initializeSnapshot(dvId);
        }
        long canvasAuthorized=System.nanoTime();
        DataVisualizationVO result;
        if(CommonConstants.RESOURCE_TABLE.CORE.equals(resourceTable)
                && !DataVisualizationConstants.QUERY_SOURCE.MAIN_EDIT.equals(request.getSource())
                && Boolean.FALSE.equals(visible.getDeleteFlag())) {
            result=new DataVisualizationVO();
            BeanUtils.copyBean(result,visible);
        } else result=coreVisualizationManage.findDvInfo(dvId,busiFlag,resourceTable);
        long canvasRead=System.nanoTime();
        if (result != null) {
            if (CommonConstants.RESOURCE_TABLE.CORE.equals(resourceTable)
                    && !Objects.equals(result.getStatus(), CommonConstants.DV_STATUS.PUBLISHED)
                    && !Objects.equals(result.getStatus(), CommonConstants.DV_STATUS.SAVED_UNPUBLISHED)) {
                throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_resource_not_published");
            }
            // get creator
            String userName = null;
            if (StringUtils.isNotEmpty(result.getCreateBy())) {
                userName = coreUserManage.getUserName(Long.valueOf(result.getCreateBy()));
            }
            if (StringUtils.isNotBlank(userName)) {
                result.setCreatorName(userName);
            }
            //获取图表信息
            Set<Long> viewIds = VisualizationUtils.canvasViewIds(result.getComponentData());
            List<ChartViewDTO> chartViewDTOS = chartViewManege.listBySceneId(dvId, resourceTable, viewIds);
            if (!CollectionUtils.isEmpty(chartViewDTOS)) {
                Map<Long, ChartViewDTO> viewInfo = chartViewDTOS.stream()
                        .filter(item -> viewIds.contains(item.getId()))
                        .collect(Collectors.toMap(ChartViewDTO::getId, chartView -> chartView));
                result.setCanvasViewInfo(viewInfo);
            }
            long canvasCharts=System.nanoTime();
            VisualizationWatermark watermark = visualizationWatermarkRepository.findById("system_default").orElse(null);
            VisualizationWatermarkVO watermarkVO = new VisualizationWatermarkVO();
            BeanUtils.copyBean(watermarkVO, watermark);
            result.setWatermarkInfo(watermarkVO);

            // Scheduled reports are retired. A caller-supplied task ID must not
            // read legacy delivery filter settings through the normal canvas endpoint.
            if (ObjectUtils.isNotEmpty(request.getShowWatermark()) && !request.getShowWatermark()) {
                VisualizationWatermarkVO watermarkInfo = result.getWatermarkInfo();
                String settingContent = null;
                if (ObjectUtils.isNotEmpty(watermarkInfo) && StringUtils.isNotBlank(settingContent = watermarkInfo.getSettingContent())) {
                    Map map = JsonUtil.parse(settingContent, Map.class);
                    map.put("enable", false);
                    settingContent = JsonUtil.toJSONString(map).toString();
                    watermarkInfo.setSettingContent(settingContent);
                    result.setWatermarkInfo(watermarkInfo);
                }
            }
            // A public share is read-only; private copy placeholders have already
            // passed their owner/organization guard above.
            int weight = V3UserUtil.getLink() != null ? AuthEnum.READ.getWeight()
                    : Objects.equals(visible.getPid(), -1L) ? AuthEnum.MANAGE.getWeight()
                    : resourceAuthorization.currentPermission(destinationType(visible.getType()), dvId).getWeight();
            result.setWeight(weight);
            long canvasDecorated=System.nanoTime();
            queryPolicy.requireCurrent(permissionSnapshot);
            if (publishedRead) {
                if (publicationBefore != publicationPolicyRevision.publicationCurrent(dvId))
                    throw DEException.of(ErrorCategory.CONFLICT, "i18n_error_version_conflict");
                var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
                if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes http
                        && http.getResponse() != null)
                    http.getResponse().setHeader("X-DE-Canvas-Publication-Revision", dvId + ":" + publicationBefore);
            }
            long canvasFinished=System.nanoTime();
            LogUtil.info("Canvas load id="+dvId+" auth_ms="+(canvasAuthorized-canvasStarted)/1_000_000
                    +" read_ms="+(canvasRead-canvasAuthorized)/1_000_000
                    +" charts_ms="+(canvasCharts-canvasRead)/1_000_000
                    +" decorate_ms="+(canvasDecorated-canvasCharts)/1_000_000
                    +" recheck_ms="+(canvasFinished-canvasDecorated)/1_000_000);
            if(performanceMonitor!=null) {
                var attrs=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
                String trace=attrs instanceof org.springframework.web.context.request.ServletRequestAttributes http
                        ? http.getRequest().getHeader("X-DE-Monitor-Trace"):null;
                performanceMonitor.canvasServer(dvId,trace,(canvasFinished-canvasStarted)/1_000_000,Map.of(
                        "canvasAuth",(canvasAuthorized-canvasStarted)/1_000_000,
                        "canvasRead",(canvasRead-canvasAuthorized)/1_000_000,
                        "canvasCharts",(canvasCharts-canvasRead)/1_000_000,
                        "canvasDecorate",(canvasDecorated-canvasCharts)/1_000_000,
                        "canvasRecheck",(canvasFinished-canvasDecorated)/1_000_000));
            }
            return result;
        } else {
            DEException.throwException(Translator.get("i18n_resource_not_exists"));
        }
        return null;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public VisualizationNameVO findResourceName(DataVisualizationBaseRequest request) {
        DataVisualizationInfo resource = requireVisualizationPermission(request.getId(), AuthEnum.READ);
        // Always use the published resource identity, never the caller-selected snapshot.
        return new VisualizationNameVO(resource.getId(), resource.getName());
    }

    private DataVisualizationInfo requireVisualizationPermission(Long id, AuthEnum permission) {
        return resourceGuard.canvas(id, permission);
    }

    private void validateCombinationCanvas(String data,String type,boolean appImport){
        if(!io.dataease.ai.scene.report.AiReportCombinationCanvasService.definitions(data).isEmpty())
            aiCombinationCanvas.getObject().validateCanvas(data,type,appImport);
    }
    private void requireCanvasDatasetReferences(Long scene,Long org,boolean draft){
        Set<Long> datasets=new HashSet<>();
        if(draft)snapshotCoreChartViewRepository.findBySceneId(scene).forEach(chart->{if(chart.getTableId()!=null&&chart.getTableId()>0)datasets.add(chart.getTableId());});
        else coreChartViewRepository.findBySceneId(scene).forEach(chart->{if(chart.getTableId()!=null&&chart.getTableId()>0)datasets.add(chart.getTableId());});
        if(draft){
            snapshotDataVisualizationInfoRepository.findById(scene).ifPresent(snapshot->
                    validateCombinationCanvas(snapshot.getComponentData(),snapshot.getType(),false));
        }else{
            dataVisualizationInfoRepository.findById(scene).ifPresent(canvas->
                    validateCombinationCanvas(canvas.getComponentData(),canvas.getType(),false));
        }
        for(Long id:datasets){
            resourceGuard.dataset(id,AuthEnum.READ);
            resourceAuthorization.requireReferenceOrganization(BusiResourceEnum.DATASET,id,org);
        }
    }

    private DataVisualizationInfo requireVisualizationDraftAccess(Long id) {
        return resourceGuard.canvas(id, AuthEnum.MANAGE);
    }

    private void denyVisualizationRead() {
        DEException.throwException(ResultCode.PERMISSION_NO_ACCESS.code(), ResultCode.PERMISSION_NO_ACCESS.message());
    }

    @Override
    public DataVisualizationVO findNameById(DataVisualizationBaseRequest request) {
        String table = StringUtils.defaultIfBlank(request.getResourceTable(), CommonConstants.RESOURCE_TABLE.CORE);
        if (!CommonConstants.RESOURCE_TABLE.CORE.equals(table) && !CommonConstants.RESOURCE_TABLE.SNAPSHOT.equals(table))
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        var resource = requireVisualizationPermission(request.getId(),
                CommonConstants.RESOURCE_TABLE.SNAPSHOT.equals(table) ? AuthEnum.MANAGE : AuthEnum.READ);
        if (CommonConstants.RESOURCE_TABLE.CORE.equals(table)
                && Objects.equals(resource.getStatus(), CommonConstants.DV_STATUS.UNPUBLISHED))
            requireVisualizationDraftAccess(request.getId());
        return coreVisualizationManage.findDvInfo(resource.getId(), resource.getType(), table);
    }

    public void checkSaveDestination(DataVisualizationBaseRequest request) {
        rootFolderCreatePermissionManage.check(request.getPid(), destinationType(request.getType()));
        if (request.getAppData() != null) {
            rootFolderCreatePermissionManage.check(request.getDatasetFolderPid(),
                    BusiResourceEnum.DATASET);
        }
    }

    @DeLog(id = "#p0.id", pid = "#p0.pid", ot = LogOT.CREATE, stExp = "#p0.type")
    @Override
    @Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String saveCanvas(DataVisualizationBaseRequest request) throws Exception {
        resourceAuthorization.lockBusinessMutation();
        if (request == null) throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        if(io.dataease.ai.scene.report.AiReportFormulaCommitService.hasTickets(request))
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        checkSaveDestination(request);
        validateCombinationCanvas(request.getComponentData(),request.getType(),request.getAppData()!=null);
        if (!DataVisualizationConstants.RESOURCE_OPT_TYPE.COPY.equals(request.getOptType())
                && request.getAppData() == null) {
            request.setId(resourceGuard.initialTemplateCanvasId(request.getId(),
                    VisualizationUtils.canvasViewIds(request.getComponentData()), request.getCanvasViewInfo()));
        }
        resourceGuard.checkInitialCanvas(request.getId(), request.getType(),
                DataVisualizationConstants.RESOURCE_OPT_TYPE.COPY.equals(request.getOptType()),
                request.getId() != null && snapshotDataVisualizationInfoRepository.existsById(request.getId()));
        /*
         * 发布兼容逻辑
         * saveCanvas 为初次保存 包括 模板 应用 普通创建 所有变更操作都走snapshot表
         * 1.如果是文件夹直接保存在主表中，如果是仪表板（数据大屏），主表和镜像表各保存一份 主表仅作为权限和预览控制此时主表状态为‘未发布’
         * 2.编辑检查：如果存在未发布的仪表板snapshot，则默认加载snapshot进行编辑所有操作均为snapshot操作
         * 3.发布（重新发布）：将snapshot表中的所有数据复制到主表中，同时变更主表状态为‘已发布’
         * 4.如果对已发布的仪表板编辑并存在已保存的镜像，此时仪表板状态为‘已保存未发布’
         */
        boolean isAppSave = false;
        Long time = System.currentTimeMillis();
        // 如果是应用 则新进行应用校验 数据集名称和 数据源名称校验
        VisualizationExport2AppVO appData = request.getAppData();
        Map<Long, Long> dsGroupIdMap = new HashMap<>();
        List<DatasetGroupInfoDTO> newDsGroupInfo = new ArrayList<>();
        Map<Long, Long> dsTableIdMap = new HashMap<>();
        Map<Long, Long> dsTableFieldsIdMap = new HashMap<>();
        List<CoreDatasetTableField> dsTableFieldsList = new ArrayList();
        Map<Long, Long> datasourceIdMap = new HashMap<>();
        Map<Long, Map<String, String>> dsTableNamesMap = new HashMap<>();
        Map<Long, Map<String, String>> systemTableNamesMap = new HashMap<>();
        List<Long> newDatasourceId = new ArrayList<>();
        List<Long> excelDatasourceId = new ArrayList<>();
        Map<Long, Long> linkageIdMap = new HashMap<>();
        Map<Long, Long> linkageFieldIdMap = new HashMap<>();
        Map<Long, Long> linkJumpIdMap = new HashMap<>();
        Map<Long, Long> linkJumpInfoIdMap = new HashMap<>();
        Map<Long, Map<String, String>> excelTableNamesMap = new HashMap<>();
        if (appData != null) {
            isAppSave = true;
            try {
                List<AppCoreDatasourceVO> appCoreDatasourceVO = appData.getDatasourceInfo();

                //  app 数据源 excel 表名映射
                appCoreDatasourceVO.forEach(datasourceOld -> {
                    resourceAuthorization.requireReferenceOrganization(BusiResourceEnum.DATASOURCE,datasourceOld.getSystemDatasourceId(),io.dataease.enterprise.security.EnterpriseIdentityContext.require().organizationId());
                    resourceAuthorization.require(new BusiPerCheckDTO(datasourceOld.getSystemDatasourceId(),BusiResourceEnum.DATASOURCE,AuthEnum.USER));
                    newDatasourceId.add(datasourceOld.getSystemDatasourceId());
                    // Excel 数据表明映射
                    if (StringUtils.isNotEmpty(datasourceOld.getConfiguration())) {
                        if (datasourceOld.getType().equals(DatasourceConfiguration.DatasourceType.API.name())) {
                            DEException.throwException(Translator.get("i18n_app_error_no_api"));
                        } else if (datasourceOld.getType().equals(DatasourceConfiguration.DatasourceType.Excel.name()) || datasourceOld.getType().equals(DatasourceConfiguration.DatasourceType.ExcelRemote.name())) {
                            dsTableNamesMap.put(datasourceOld.getId(), ExcelUtils.getTableNamesMap(datasourceOld.getType(), datasourceOld.getConfiguration()));
                        } else if (datasourceOld.getType().contains(DatasourceConfiguration.DatasourceType.API.name())) {
                            dsTableNamesMap.put(datasourceOld.getId(), (Map<String, String>) datasourceServer.invokeMethod(datasourceOld.getType(), "getTableNamesMap", String.class, datasourceOld.getConfiguration()));
                        }
                    }
                });

                List<CoreDatasource> systemDatasource = coreDatasourceRepository.findAllById(newDatasourceId);
                systemDatasource.forEach(datasourceNew -> {
                    // Excel 数据表明映射
                    if (StringUtils.isNotEmpty(datasourceNew.getConfiguration())) {
                        if (datasourceNew.getType().equals(DatasourceConfiguration.DatasourceType.Excel.name()) || datasourceNew.getType().equals(DatasourceConfiguration.DatasourceType.ExcelRemote.name())) {
                            systemTableNamesMap.put(datasourceNew.getId(), ExcelUtils.getTableNamesMap(datasourceNew.getType(), datasourceNew.getConfiguration()));
                        } else if (datasourceNew.getType().contains(DatasourceConfiguration.DatasourceType.API.name())) {
                            systemTableNamesMap.put(datasourceNew.getId(), (Map<String, String>) datasourceServer.invokeMethod(datasourceNew.getType(), "getTableNamesMap", String.class, datasourceNew.getConfiguration()));
                        }
                    }
                });
                datasourceIdMap.putAll(appData.getDatasourceInfo().stream().collect(Collectors.toMap(AppCoreDatasourceVO::getId, AppCoreDatasourceVO::getSystemDatasourceId)));
                Long datasetFolderPid = request.getDatasetFolderPid();
                String datasetFolderName = request.getDatasetFolderName();
                //新建数据集分组
                DatasetGroupInfoDTO datasetFolderNewRequest = new DatasetGroupInfoDTO();
                datasetFolderNewRequest.setName(datasetFolderName);
                datasetFolderNewRequest.setNodeType("folder");
                datasetFolderNewRequest.setPid(datasetFolderPid);
                DatasetGroupInfoDTO datasetFolderNew = datasetGroupManage.save(datasetFolderNewRequest, false, false);
                Long datasetFolderNewId = datasetFolderNew.getId();
                //新建数据集
                appData.getDatasetGroupsInfo().forEach(appDatasetGroup -> {
                    if ("dataset".equals(appDatasetGroup.getNodeType())) {
                        Long oldId = appDatasetGroup.getId();
                        Long newId = IDUtils.snowID();
                        DatasetGroupInfoDTO datasetNewRequest = new DatasetGroupInfoDTO();
                        BeanUtils.copyBean(datasetNewRequest, appDatasetGroup);
                        datasetNewRequest.setId(newId);
                        datasetNewRequest.setCreateBy(V3UserUtil.getUid() + "");
                        datasetNewRequest.setUpdateBy(V3UserUtil.getUid() + "");
                        datasetNewRequest.setCreateTime(time);
                        datasetNewRequest.setLastUpdateTime(time);
                        datasetNewRequest.setPid(datasetFolderNewId);
                        try {
                            newDsGroupInfo.add(datasetNewRequest);
                            dsGroupIdMap.put(oldId, newId);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }

                });
                // Resolve physical Excel table identities separately from numeric IDs.
                datasourceIdMap.forEach((key,value) -> {
                    Map<String,String> oldNames=dsTableNamesMap.get(key);
                    Map<String,String> newNames=systemTableNamesMap.get(value);
                    if(MapUtils.isNotEmpty(oldNames))oldNames.forEach((name,physical) -> {
                        String mapped=MapUtils.isNotEmpty(newNames)
                                ? oldNames.size()==1&&newNames.size()==1?newNames.values().iterator().next():newNames.get(name)
                                : null;
                        if(StringUtils.isBlank(mapped))throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
                        String previous=excelTableNamesMap.computeIfAbsent(key,ignored->new HashMap<>()).putIfAbsent(physical,mapped);
                        if(previous!=null&&!previous.equals(mapped))throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
                    });
                });
                // 新建数据集表
                appData.getDatasetTablesInfo().forEach(appCoreDatasetTableVO -> {
                    Long oldId = appCoreDatasetTableVO.getId();
                    Long newId = IDUtils.snowID();
                    CoreDatasetTable datasetTable = new CoreDatasetTable();
                    BeanUtils.copyBean(datasetTable, appCoreDatasetTableVO);
                    datasetTable.setDatasetGroupId(dsGroupIdMap.get(datasetTable.getDatasetGroupId()));
                    datasetTable.setId(newId);
                    Long originalSource=datasetTable.getDatasourceId();
                    Map<String,String> sourceNames=excelTableNamesMap.getOrDefault(originalSource,Map.of());
                    datasetTable.setDatasourceId(datasourceIdMap.get(originalSource));
                    if (sourceNames.containsKey(datasetTable.getTableName()))
                        datasetTable.setTableName(sourceNames.get(datasetTable.getTableName()));
                    datasetTable.setInfo(ImportReferenceRemapper.tableInfo(datasetTable.getInfo(),sourceNames));
                    coreDatasetTableRepository.saveAndFlush(datasetTable);
                    dsTableIdMap.put(oldId, newId);

                });
                // 新建数据字段
                appData.getDatasetTableFieldsInfo().forEach(appDsTableFields -> {
                    Long oldId = appDsTableFields.getId();
                    Long newId = IDUtils.snowID();
                    CoreDatasetTableField dsDsField = new CoreDatasetTableField();
                    BeanUtils.copyBean(dsDsField, appDsTableFields);
                    dsDsField.setDatasetGroupId(dsGroupIdMap.get(dsDsField.getDatasetGroupId()));
                    dsDsField.setDatasetTableId(dsTableIdMap.get(dsDsField.getDatasetTableId()));
                    dsDsField.setDatasourceId(datasourceIdMap.get(dsDsField.getDatasourceId()));
                    dsDsField.setId(newId);
                    dsTableFieldsList.add(dsDsField);
                    dsTableFieldsIdMap.put(oldId, newId);
                });

                // dsTableFields 中存在计算字段在OriginName中 也需要替换
                dsTableFieldsList.forEach(dsTableFields -> {
                    if (Objects.equals(dsTableFields.getExtField(), 2))
                        dsTableFields.setOriginName(ImportReferenceRemapper.expression(dsTableFields.getOriginName(), dsTableFieldsIdMap));
                    coreDatasetTableFieldRepository.saveAndFlush(dsTableFields);
                });

                List<String> dsGroupNameSave = new ArrayList<>();
                // 持久化数据集
                newDsGroupInfo.forEach(dsGroup -> {
                    dsGroup.setInfo(ImportReferenceRemapper.datasetTree(dsGroup.getInfo(),
                            new ImportReferenceRemapper.Ids(dsGroupIdMap,dsTableIdMap,dsTableFieldsIdMap,datasourceIdMap,Map.of(),Map.of()),
                            excelTableNamesMap));
                    // Rebuild the in-memory union from the same mapped representation.
                    dsGroup.setUnion(JsonUtil.parseList(dsGroup.getInfo(), new TypeReference<>() {}));
                    if (dsGroupNameSave.contains(dsGroup.getName())) {
                        dsGroup.setName(dsGroup.getName() + "-" + UUID.randomUUID().toString());
                    }
                    dsGroupNameSave.add(dsGroup.getName());
                    if (dsGroup.getIsCross() == null) {
                        if (dsGroup.getUnion() == null) {
                            dsGroup.setUnion(JsonUtil.parseList(dsGroup.getInfo(), new TypeReference<>() {
                            }));
                        }
                        datasetGroupManage.mergeDatasetCrossDefault(dsGroup);
                    }
                    datasetGroupManage.innerSave(dsGroup);
                });

            } catch (Exception e) {
                LogUtil.error(e);
                DEException.throwException(e);
            }
            // 更换主数据内容
            request.setComponentData(ImportReferenceRemapper.canvas(request.getComponentData(),
                    new ImportReferenceRemapper.Ids(dsGroupIdMap,dsTableIdMap,dsTableFieldsIdMap,datasourceIdMap,Map.of(),Map.of())));
        }
        DataVisualizationInfo visualizationInfo = new DataVisualizationInfo();
        BeanUtils.copyBean(visualizationInfo, request);
        visualizationInfo.setNodeType(request.getNodeType() == null ? DataVisualizationConstants.NODE_TYPE.LEAF : request.getNodeType());
        if (request.getSelfWatermarkStatus() != null && request.getSelfWatermarkStatus()) {
            visualizationInfo.setSelfWatermarkStatus(true);
        } else {
            visualizationInfo.setSelfWatermarkStatus(false);
        }
        boolean finalizeCopy = DataVisualizationConstants.RESOURCE_OPT_TYPE.COPY.equals(request.getOptType());
        if (finalizeCopy) {
            // The private copy already owns a catalog row. Finalize its existing identity.
            visualizationInfo.setNodeType(DataVisualizationConstants.NODE_TYPE.LEAF);
        }
        // 文件夹走默认发布 非文件夹默认未发布
        visualizationInfo.setStatus(DataVisualizationConstants.NODE_TYPE.FOLDER.equals(visualizationInfo.getNodeType()) ? CommonConstants.DV_STATUS.PUBLISHED : CommonConstants.DV_STATUS.UNPUBLISHED);
        Long newDvId = finalizeCopy ? coreVisualizationManage.finalizeCopy(visualizationInfo)
                : coreVisualizationManage.innerSave(visualizationInfo);
        request.setId(newDvId);
        // 还原ID信息
        Map<Long, ChartViewDTO> canvasViews = request.getCanvasViewInfo();
        if (isAppSave) {
            var mappedViews = new HashMap<Long,ChartViewDTO>();
            var ids = new ImportReferenceRemapper.Ids(dsGroupIdMap,dsTableIdMap,dsTableFieldsIdMap,datasourceIdMap,Map.of(),Map.of());
            canvasViews.forEach((viewId,viewInfo)->mappedViews.put(viewId,ImportReferenceRemapper.chart(viewInfo,ids)));
            canvasViews=mappedViews;
            canvasViews.forEach((key, viewInfo) -> {
                viewInfo.setDataFrom("dataset");
                if (viewInfo.getTableId() == null) {
                    viewInfo.setTableId(viewInfo.getSourceTableId());
                }
            });
            Map<Long, Long> viewIdMap = appData.getViewIdMap();
            // visualization_linkage
            appData.getLinkages().forEach(visualizationLinkageVO -> {
                Long oldId = visualizationLinkageVO.getId();
                Long newId = IDUtils.snowID();
                VisualizationLinkage visualizationLinkage = new VisualizationLinkage();
                BeanUtils.copyBean(visualizationLinkage, visualizationLinkageVO);
                visualizationLinkage.setDvId(newDvId);
                visualizationLinkage.setId(newId);
                visualizationLinkage.setSourceViewId(viewIdMap.get(visualizationLinkage.getSourceViewId()));
                linkageIdMap.put(oldId, newId);
            });

            // visualization_linkage_field
            appData.getLinkageFields().forEach(visualizationLinkageFieldVO -> {
                Long oldId = visualizationLinkageFieldVO.getId();
                Long newId = IDUtils.snowID();
                VisualizationLinkageField visualizationLinkageField = new VisualizationLinkageField();
                BeanUtils.copyBean(visualizationLinkageField, visualizationLinkageFieldVO);
                visualizationLinkageField.setId(newId);
                visualizationLinkageField.setLinkageId(linkageIdMap.get(visualizationLinkageField.getLinkageId()));
                visualizationLinkageField.setSourceField(dsTableFieldsIdMap.get(visualizationLinkageField.getSourceField()));
                visualizationLinkageField.setTargetField(dsTableFieldsIdMap.get(visualizationLinkageField.getTargetField()));
                linkageFieldIdMap.put(oldId, newId);
            });

            // visualization_link_jump
            appData.getLinkJumps().forEach(visualizationLinkJumpVO -> {
                Long oldId = visualizationLinkJumpVO.getId();
                Long newId = IDUtils.snowID();
                VisualizationLinkJump visualizationLinkJump = new VisualizationLinkJump();
                BeanUtils.copyBean(visualizationLinkJump, visualizationLinkJumpVO);
                visualizationLinkJump.setId(newId);
                visualizationLinkJump.setSourceDvId(newDvId);
                visualizationLinkJump.setSourceViewId(viewIdMap.get(visualizationLinkJump.getSourceViewId()));
                linkJumpIdMap.put(oldId, newId);
            });

            appData.getLinkJumpInfos().forEach(visualizationLinkJumpInfoVO -> {
                Long oldId = visualizationLinkJumpInfoVO.getId();
                Long newId = IDUtils.snowID();
                VisualizationLinkJumpInfo visualizationLinkJumpInfo = new VisualizationLinkJumpInfo();
                BeanUtils.copyBean(visualizationLinkJumpInfo, visualizationLinkJumpInfoVO);
                visualizationLinkJumpInfo.setId(newId);
                visualizationLinkJumpInfo.setLinkJumpId(linkJumpIdMap.get(visualizationLinkJumpInfo.getLinkJumpId()));
                linkJumpInfoIdMap.put(oldId, newId);
            });

            // visualization_link_jump_target_view_info
            appData.getLinkJumpTargetInfos().forEach(visualizationLinkJumpTargetViewInfoVO -> {
                Long oldId = visualizationLinkJumpTargetViewInfoVO.getTargetId();
                Long newId = IDUtils.snowID();
                VisualizationLinkJumpTargetViewInfo visualizationLinkJumpTargetViewInfo = new VisualizationLinkJumpTargetViewInfo();
                BeanUtils.copyBean(visualizationLinkJumpTargetViewInfo, visualizationLinkJumpTargetViewInfoVO);
                visualizationLinkJumpTargetViewInfo.setTargetId(newId);
                visualizationLinkJumpTargetViewInfo.setLinkJumpInfoId(linkJumpInfoIdMap.get(visualizationLinkJumpTargetViewInfoVO.getLinkJumpInfoId()));
                try{
                    visualizationLinkJumpTargetViewInfoVO.setTargetFieldId(String.valueOf(dsTableFieldsIdMap.get(Long.valueOf(visualizationLinkJumpTargetViewInfoVO.getTargetFieldId()))));
                }catch (Exception e){
                    LogUtil.warn(e);
                }
            });
        }
        //保存图表信息
        chartDataManage.saveChartViewFromVisualization(VisualizationUtils.canvasViewIds(request.getComponentData()), newDvId, canvasViews);
        // Consume the preview in the same transaction as the initial resource save.
        resourceGuard.finishTemplatePreview(newDvId);
        return newDvId.toString();
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String appCanvasNameCheck(DataVisualizationBaseRequest request) throws Exception {
        if(request==null||StringUtils.isBlank(request.getDatasetFolderName()))
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        Long datasetFolderPid = request.getDatasetFolderPid()==null?0L:request.getDatasetFolderPid();
        rootFolderCreatePermissionManage.check(datasetFolderPid,BusiResourceEnum.DATASET);
        Long organizationId=io.dataease.enterprise.security.EnterpriseIdentityContext.require().organizationId();
        String datasetFolderName = request.getDatasetFolderName();
        Specification<CoreDatasetGroup> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("pid"), datasetFolderPid));
            predicates.add(cb.equal(root.get("name"), datasetFolderName));
            predicates.add(cb.equal(root.get("nodeType"), DataVisualizationConstants.NODE_TYPE.FOLDER));
            var catalog=query.subquery(Long.class);
            var entry=catalog.from(io.dataease.enterprise.domain.ResourceEntity.class);
            catalog.select(entry.get("id")).where(cb.equal(entry.get("resourceType"),"dataset"),
                    cb.equal(entry.get("resourceId"),root.get("id")),cb.equal(entry.get("organizationId"),organizationId));
            predicates.add(cb.exists(catalog));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        if (coreDatasetGroupRepository.exists(spec)) {
            return "repeat";
        } else {
            return "success";
        }
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String checkCanvasChange(DataVisualizationBaseRequest request) {
        requireVisualizationDraftAccess(request.getId());
        Long dvId = request.getId();
        if (dvId == null) {
            DEException.throwException("ID can not be null");
        }
        // 内容ID校验
        Specification<DataVisualizationInfo> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("id"), dvId));
            predicates.add(cb.equal(root.get("contentId"), request.getContentId()));
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        if (!dataVisualizationInfoRepository.exists(spec)) {
            return "Repeat";
        }
        return "Success";
    }

    @DeLog(id = "#p0.id", ot = LogOT.MODIFY, stExp = "#p0.type")
    @Override
    @Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public DataVisualizationVO updateCanvas(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        requireVisualizationDraftAccess(request.getId());
        DataVisualizationInfo saved = visualizationDraftManage.lockAndCheck(request);
        request.setType(saved.getType());
        if (request.getCanvasViewInfo() == null || request.getPid() == null) {
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        if (!java.util.Objects.equals(saved.getPid(), request.getPid())) {
            rootFolderCreatePermissionManage.check(request.getPid(), destinationType(saved.getType()));
        }
        for (Map.Entry<Long, ChartViewDTO> ele : request.getCanvasViewInfo().entrySet()) {
            DatasetUtils.viewDecode(ele.getValue());
        }
        Long dvId = request.getId();
        validateCombinationCanvas(request.getComponentData(),request.getType(),false);
        Set<Long> viewIds = VisualizationUtils.canvasViewIds(request.getComponentData());
        boolean stagedAiFields=io.dataease.ai.scene.report.AiReportFormulaCommitService.hasTickets(request);
        if(stagedAiFields&&!Boolean.TRUE.equals(request.getCheckHistory()))
            throw DEException.of(ErrorCategory.CONFLICT,"i18n_error_conflict");
        var generated=stagedAiFields?aiReportFormulaCommit.prepare(request,viewIds):
                java.util.List.<io.dataease.extensions.view.dto.ChartViewFieldDTO>of();
        DataVisualizationInfo visualizationInfo = new DataVisualizationInfo();
        BeanUtils.copyBean(visualizationInfo, request);
        if (request.getSelfWatermarkStatus() != null && request.getSelfWatermarkStatus()) {
            visualizationInfo.setSelfWatermarkStatus(true);
        } else {
            visualizationInfo.setSelfWatermarkStatus(false);
        }

        // 检查当前节点的pid是否一致如果不一致 需要调用move 接口(预存 可能会出现pid =-1的情况)
        if (request.getPid() != -1) {
            Specification<DataVisualizationInfo> spec = (root, query, cb) -> {
                List<Predicate> predicates = new ArrayList<>();
                predicates.add(cb.equal(root.get("id"), dvId));
                predicates.add(cb.equal(root.get("pid"), request.getPid()));
                return cb.and(predicates.toArray(new Predicate[0]));
            };
            if (!dataVisualizationInfoRepository.exists(spec)) {
                request.setMoveFromUpdate(true);
                coreVisualizationManage.move(request);
            }
        }
        // 状态修改统一为后端操作：历史状态检查 如果 状态为 0（未发布） 或者 2（已发布未保存）则状态不变
        // 如果当前状态为 1 则状态修改为  2（已发布未保存）
        Integer curStatus = dataVisualizationInfoRepository.findDvInfoStats(dvId);
        visualizationInfo.setStatus(curStatus == 1 ? CommonConstants.DV_STATUS.SAVED_UNPUBLISHED : curStatus);
        coreVisualizationManage.innerEditDraft(visualizationInfo);
        //保存图表信息
        chartDataManage.saveChartViewFromVisualization(viewIds, dvId, request.getCanvasViewInfo());
        if(!generated.isEmpty())aiReportFormulaCommit.persist(generated);
        return new DataVisualizationVO(visualizationInfo.getStatus());
    }

    @Override
    @Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void updatePublishStatus(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        if(request==null)throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var stored=requireVisualizationDraftAccess(request.getId());
        if (request == null || request.getId() == null || StringUtils.isBlank(request.getName())
                || request.getStatus() == null || request.getStatus() < CommonConstants.DV_STATUS.UNPUBLISHED
                || request.getStatus() > CommonConstants.DV_STATUS.SAVED_UNPUBLISHED) {
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        visualizationDraftManage.lockAndCheck(request);
        Long dvId = request.getId();
        Integer status = request.getStatus();
        if(status==CommonConstants.DV_STATUS.PUBLISHED)
            requireCanvasDatasetReferences(dvId,stored.getOrgId(),true);
        if (status == CommonConstants.DV_STATUS.PUBLISHED
                && snapshotDataVisualizationInfoRepository.findSnapshotDvInfoEntity(dvId, null).isEmpty()) {
            throw DEException.of(ErrorCategory.NOT_FOUND, "i18n_error_not_found");
        }

        long previousSecurity = publicationPolicyRevision.securityCurrentInMutation();
        boolean unchanged = status == CommonConstants.DV_STATUS.PUBLISHED
                && Objects.equals(stored.getName(), request.getName())
                && coreVisualizationManage.publicationContentUnchanged(dvId, request.getMobileLayout());
        boolean presentationOnly = !unchanged && status == CommonConstants.DV_STATUS.PUBLISHED
                && Objects.equals(stored.getName(), request.getName())
                && coreVisualizationManage.publicationPresentationOnly(dvId, request.getMobileLayout());
        DataVisualizationInfo visualizationInfo = new DataVisualizationInfo();
        visualizationInfo.setMobileLayout(request.getMobileLayout());
        visualizationInfo.setId(dvId);
        visualizationInfo.setName(request.getName());
        visualizationInfo.setStatus(status);
        if (unchanged || presentationOnly) coreVisualizationManage.innerEditDraft(visualizationInfo);
        else coreVisualizationManage.innerEdit(visualizationInfo);
        if (status == CommonConstants.DV_STATUS.PUBLISHED) {
            Set<Long> activeViewIds = coreVisualizationManage.dvRestore(dvId);
            chartViewManege.publishThreshold(dvId, new ArrayList<>(activeViewIds));
        } else if (status == CommonConstants.DV_STATUS.UNPUBLISHED) {
            chartViewManege.publishThreshold(dvId, List.of());
        }
        // A publication version is committed atomically with its published snapshot.
        if (!unchanged) publicationPolicyRevision.bumpPublication(dvId);
        // The response is usable only after transaction success. Do not infer
        // unchanged authorization from the client request or snapshot alone:
        // the catalog update may itself have advanced the security generation.
        if ((unchanged || presentationOnly) && previousSecurity == publicationPolicyRevision.securityCurrentInMutation()) {
            var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attributes instanceof org.springframework.web.context.request.ServletRequestAttributes http
                    && http.getResponse() != null) {
                http.getResponse().setHeader("X-DE-Canvas-Policy-Impact", "unchanged");
            }
        }
    }

    @Override
    @Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void recoverToPublished(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        requireVisualizationDraftAccess(request.getId());
        DataVisualizationInfo current = visualizationDraftManage.lockAndCheck(request);
        if (!Objects.equals(current.getStatus(), CommonConstants.DV_STATUS.PUBLISHED)
                && !Objects.equals(current.getStatus(), CommonConstants.DV_STATUS.SAVED_UNPUBLISHED)) {
            throw DEException.of(ErrorCategory.CONFLICT, "i18n_resource_not_published");
        }
        coreVisualizationManage.dvSnapshotRecover(current.getId());
        DataVisualizationInfo visualizationInfo = new DataVisualizationInfo();
        visualizationInfo.setId(current.getId());
        visualizationInfo.setName(current.getName());
        visualizationInfo.setContentId(UUID.randomUUID().toString());
        visualizationInfo.setStatus(CommonConstants.DV_STATUS.PUBLISHED);
        coreVisualizationManage.innerEditDraft(visualizationInfo);
    }

    /**
     * @Description: 更新基础信息；
     * 为什么单独接口：1.基础信息更新频繁数据且数据载量较小；2.防止出现更新过多信息的情况，造成图表的误删等操作
     */
    @DeLog(id = "#p0.id", ot = LogOT.MODIFY, stExp = "#p0.type")
    @Override
    @Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void updateBase(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        requireVisualizationDraftAccess(request.getId());
        if (request.getId() != null) {
            var saved=visualizationDraftManage.lock(request.getId());
            if(request.getPid()!=null&&!Objects.equals(saved.getPid(),request.getPid()))
                rootFolderCreatePermissionManage.check(request.getPid(),destinationType(saved.getType()));
            // Base metadata updates must not publish drafts or replace canvas data.
            DataVisualizationInfo patch=new DataVisualizationInfo();
            patch.setId(saved.getId());
            patch.setName(request.getName());
            patch.setPid(request.getPid());
            patch.setRemark(request.getRemark());
            coreVisualizationManage.innerEdit(patch);
        } else {
            DEException.throwException("Id can not be null");
        }
    }

    /**
     * @Description: 逻辑删除可视化信息；将delete_flag 置为0
     */
    @DeLog(id = "#p0.id", ot = LogOT.DELETE, stExp = "#p0.busiFlag")
    @Transactional
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void deleteLogic(ResourceDeleteRequest request) {
        resourceAuthorization.lockBusinessMutation();
        if (request==null||request.getId()==null||Boolean.TRUE.equals(request.getRootOrgNode())) throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        var stored=requireVisualizationPermission(request.getId(), AuthEnum.MANAGE);
        resourceAuthorization.requireDeleteSubtree(resourceGuard.type(stored),stored.getId(),dataVisualizationInfoRepository::queryChildrenId);
        coreVisualizationManage.delete(request.getId(), false);
    }

    private void resourceTreeTypeAdaptor(List<BusiNodeVO> tree, String type) {
        if (!CollectionUtils.isEmpty(tree)) {
            tree.forEach(busiNodeVO -> {
                busiNodeVO.setType(type);
                resourceTreeTypeAdaptor(busiNodeVO.getChildren(), type);
            });
        }
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<BusiNodeVO> tree(BusiNodeRequest request) {
        if (StringUtils.isEmpty(request.getResourceTable())) {
            request.setResourceTable(CommonConstants.RESOURCE_TABLE.SNAPSHOT);
        }
        String busiFlag = request.getBusiFlag();
        if (busiFlag.equals("dashboard-dataV")) {
            BusiNodeRequest requestDv = new BusiNodeRequest();
            BeanUtils.copyBean(requestDv, request);
            requestDv.setBusiFlag("dashboard");
            List<BusiNodeVO> dashboardResult = coreVisualizationManage.tree(requestDv);
            requestDv.setBusiFlag("dataV");
            List<BusiNodeVO> dataVResult = coreVisualizationManage.tree(requestDv);
            List<BusiNodeVO> result = new ArrayList<>();
            if (!CollectionUtils.isEmpty(dashboardResult)) {
                resourceTreeTypeAdaptor(dashboardResult, "dashboard");
                BusiNodeVO dashboardResultParent = new BusiNodeVO();
                dashboardResultParent.setName(Translator.get("i18n_menu.panel"));
                dashboardResultParent.setId(-101L);
                if (dashboardResult.get(0).getId() == 0) {
                    dashboardResultParent.setChildren(dashboardResult.get(0).getChildren());
                } else {
                    dashboardResultParent.setChildren(dashboardResult);
                }
                result.add(dashboardResultParent);
            }
            if (!CollectionUtils.isEmpty(dataVResult)) {
                resourceTreeTypeAdaptor(dataVResult, "dataV");
                BusiNodeVO dataVResultParent = new BusiNodeVO();
                dataVResultParent.setName(Translator.get("i18n_menu.screen"));
                dataVResultParent.setId(-102L);
                if (dataVResult.get(0).getId() == 0) {
                    dataVResultParent.setChildren(dataVResult.get(0).getChildren());
                } else {
                    dataVResultParent.setChildren(dataVResult);
                }
                result.add(dataVResultParent);
            }
            return result;
        } else {
            return coreVisualizationManage.tree(request);
        }
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public Map<String, List<BusiNodeVO>> interactiveTree(Map<String, BusiNodeRequest> requestMap) {
        var snapshot = queryPolicy.capturePermissions();
        var result = coreBusiManage.interactiveTree(requestMap);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @DeLog(id = "#p0.id", pid = "#p0.pid", ot = LogOT.MODIFY, stExp = "#p0.type")
    @Transactional
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void move(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        if (request == null || request.getId() == null || request.getPid() == null || request.getPid() < 0)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        DataVisualizationInfo resource = requireVisualizationPermission(request.getId(), AuthEnum.MANAGE);
        request.setType(resource.getType());
        request.setMoveFromUpdate(false); // Internal update flag must not be accepted from a move request.
        rootFolderCreatePermissionManage.check(request.getPid(), destinationType(resource.getType()));
        coreVisualizationManage.move(request);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<VisualizationResourceVO> findRecent(@RequestBody VisualizationWorkbranchQueryRequest request) {
        var securitySnapshot = queryPolicy.capture();
        request.setQueryFrom("recent");
        PageResult<VisualizationResourceVO> result = coreVisualizationManage.query(1, 20, request);
        List<VisualizationResourceVO> resourceVOS = result.getRecords();
        if (!CollectionUtils.isEmpty(resourceVOS)) {
            resourceVOS.forEach(item -> {
                item.setCreator(StringUtils.equals(item.getCreator(), "1") ? Translator.get("i18n_sys_admin") : item.getCreator());
                item.setLastEditor(StringUtils.equals(item.getLastEditor(), "1") ? Translator.get("i18n_sys_admin") : item.getLastEditor());
            });
        }
        queryPolicy.requireCurrent(securitySnapshot);
        return resourceVOS;
    }

    /** All readable resources, independently of recent visits and favorites. */
    @org.springframework.web.bind.annotation.PostMapping("/findAll/{page}/{size}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public PageResult<VisualizationResourceVO> findAllResources(
            @org.springframework.web.bind.annotation.PathVariable("page") int page,
            @org.springframework.web.bind.annotation.PathVariable("size") int size,
            @RequestBody VisualizationWorkbranchQueryRequest request) {
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.require();
        if (!actor.mfaVerified() || V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy())
            throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        if (request == null || page < 1 || size < 1 || size > 100)
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        request.setQueryFrom("all");
        var securitySnapshot = queryPolicy.capture();
        PageResult<VisualizationResourceVO> result = coreVisualizationManage.query(page, size, request);
        result.getRecords().forEach(item -> {
            item.setCreator(StringUtils.equals(item.getCreator(), "1") ? Translator.get("i18n_sys_admin") : item.getCreator());
            item.setLastEditor(StringUtils.equals(item.getLastEditor(), "1") ? Translator.get("i18n_sys_admin") : item.getLastEditor());
        });
        queryPolicy.requireCurrent(securitySnapshot);
        return result;
    }

    /**
     * @Description: 复制仪表板
     * 复制步骤 1.复制基础可视化数据；2.复制图表数据；3.附加数据（包括联动信息，跳转信息，外部参数信息等仪表板附加信息）
     */
    @Transactional
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String copy(DataVisualizationBaseRequest request) {
        resourceAuthorization.lockBusinessMutation();
        if(request==null||StringUtils.isBlank(request.getName()))
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        DataVisualizationInfo original = requireVisualizationPermission(request.getId(), AuthEnum.MANAGE);
        var actor=io.dataease.enterprise.security.EnterpriseIdentityContext.require();
        if(!Objects.equals(original.getOrgId(),actor.organizationId())||!"leaf".equals(original.getNodeType()))
            throw DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        requireCanvasDatasetReferences(original.getId(),actor.organizationId(),false);
        requireCanvasDatasetReferences(original.getId(),actor.organizationId(),true);
        rootFolderCreatePermissionManage.check(request.getPid(), destinationType(original.getType()));
        Long sourceDvId = request.getId(); //源仪表板ID
        Long newDvId = IDUtils.snowID(); //目标仪表板ID
        Long copyId = IDUtils.snowID() / 100; // 本次复制执行ID
        // 复制仪表板
        DataVisualizationInfo source = dataVisualizationInfoRepository.findById(sourceDvId).orElse(null);
        DataVisualizationInfo newDv = new DataVisualizationInfo();
        BeanUtils.copyBean(newDv, source);
        newDv.setName(request.getName());
        newDv.setId(newDvId);
        newDv.setPid(request.getPid());
        newDv.setCreateTime(System.currentTimeMillis());
        newDv.setStatus(CommonConstants.DV_STATUS.UNPUBLISHED);
        newDv.setContentId(UUID.randomUUID().toString());
        // 复制图表 chart_view
        chartViewManege.viewCopyWithDv(sourceDvId, newDvId, copyId, CommonConstants.RESOURCE_TABLE.CORE);
        chartViewManege.viewCopyWithDv(sourceDvId, newDvId, copyId, CommonConstants.RESOURCE_TABLE.SNAPSHOT);
        QCoreChartView coreChartView = QCoreChartView.coreChartView;
        // 替换画布中的图表引用只需复制前后的 ID，避免重复加载完整配置。
        List<Tuple> viewList = queryFactory
                .select(coreChartView.id, coreChartView.copyFrom)
                .from(coreChartView)
                .where(coreChartView.copyId.eq(copyId).and(coreChartView.sceneId.eq(newDvId)))
                .fetch();
        if (!CollectionUtils.isEmpty(viewList)) {
            Map<Long, Long> viewIdMap = new HashMap<>();
            for (Tuple viewInfo : viewList) {
                Long sourceViewId = viewInfo.get(coreChartView.copyFrom);
                Long targetViewId = viewInfo.get(coreChartView.id);
                if (sourceViewId != null && targetViewId != null) viewIdMap.put(sourceViewId, targetViewId);
            }
            newDv.setComponentData(VisualizationUtils.remapCanvasViewIds(newDv.getComponentData(), viewIdMap));
        }
        // 复制图表联动信息
        visualizationLinkageManage.copyLinkage(copyId);
        visualizationLinkageManage.copyLinkageField(copyId);
        // 复制图表跳转信息
        visualizationLinkJumpManage.copyLinkJump(copyId);
        visualizationLinkJumpManage.copyLinkJumpInfo(copyId);
        visualizationLinkJumpManage.copyLinkJumpTargetInfo(copyId);
        DataVisualizationInfo visualizationInfoTarget = new DataVisualizationInfo();
        BeanUtils.copyBean(visualizationInfoTarget, newDv);
        visualizationInfoTarget.setPid(-1L);
        coreVisualizationManage.preInnerSave(visualizationInfoTarget);
        return String.valueOf(newDvId);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String findDvType(Long dvId) {
        return requireVisualizationPermission(dvId, AuthEnum.READ).getType();

    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String updateCheckVersion(Long dvId) {
        requireVisualizationDraftAccess(dvId);
        dataVisualizationInfoRepository.updateCheckVersionById(dvId, coreLicManage.getVersion());
        return "";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public DataVisualizationVO decompression(DataVisualizationBaseRequest request) throws Exception {
        // Public links must not create private template-preview identities.
        if (V3UserUtil.getLink() != null) throw DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        io.dataease.enterprise.security.EnterpriseIdentityContext.require();
        try {
            Long newDvId = IDUtils.snowID();
            String newFrom = request.getNewFrom();
            Map<Long,Long> viewIdsMap = new HashMap<>();
            String templateStyle = null;
            String templateData = null;
            String dynamicData = null;
            String staticResource = null;
            String appDataStr = null;
            String name = null;
            String dvType = null;
            Integer version = null;
            //内部模板新建
            if (DataVisualizationConstants.NEW_PANEL_FROM.NEW_INNER_TEMPLATE.equals(newFrom)) {
                VisualizationTemplate visualizationTemplate = visualizationTemplateRepository.findById(request.getTemplateId()).orElse(null);
                templateStyle = visualizationTemplate.getTemplateStyle();
                templateData = visualizationTemplate.getTemplateData();
                dynamicData = visualizationTemplate.getDynamicData();
                name = visualizationTemplate.getName();
                dvType = visualizationTemplate.getDvType();
                version = visualizationTemplate.getVersion();
                appDataStr = visualizationTemplate.getAppData();
                // 模板市场记录
                coreOptRecentManage.saveOpt(request.getTemplateId(), OptConstants.OPT_RESOURCE_TYPE.TEMPLATE, OptConstants.OPT_TYPE.NEW);
                VisualizationTemplate visualizationTemplateUpdate = new VisualizationTemplate();
                visualizationTemplateUpdate.setId(visualizationTemplate.getId());
                visualizationTemplateUpdate.setUseCount(visualizationTemplate.getUseCount() == null ? 0 : visualizationTemplate.getUseCount() + 1);
                visualizationTemplateRepository.saveAndFlush(visualizationTemplateUpdate);
            } else if (DataVisualizationConstants.NEW_PANEL_FROM.NEW_OUTER_TEMPLATE.equals(newFrom)) {
                templateStyle = request.getCanvasStyleData();
                templateData = request.getComponentData();
                dynamicData = request.getDynamicData();
                staticResource = request.getStaticResource();
                name = request.getName();
                dvType = request.getType();
            } else if (DataVisualizationConstants.NEW_PANEL_FROM.NEW_MARKET_TEMPLATE.equals(newFrom)) {
                TemplateManageFileDTO templateFileInfo = templateCenterManage.getTemplateFromMarketV2(request.getResourceName());
                if (templateFileInfo == null) {
                    DEException.throwException("Can't find the template's info from market,please check");
                }
                if (templateFileInfo.getMaterialBundle() != null) {
                    importedImages.validatePreview(templateFileInfo.getMaterialBundle(),
                            templateFileInfo.getCanvasStyleData(), templateFileInfo.getComponentData());
                    request.setMaterialBundle(templateFileInfo.getMaterialBundle());
                }
                templateStyle = templateFileInfo.getCanvasStyleData();
                templateData = templateFileInfo.getComponentData();
                dynamicData = templateFileInfo.getDynamicData();
                staticResource = templateFileInfo.getStaticResource();
                name = templateFileInfo.getName();
                dvType = templateFileInfo.getDvType();
                version = templateFileInfo.getVersion();
                appDataStr = templateFileInfo.getAppData();
                // 模板市场记录
                coreOptRecentManage.saveOpt(request.getResourceName(), OptConstants.OPT_RESOURCE_TYPE.TEMPLATE, OptConstants.OPT_TYPE.NEW);
            }
            if (StringUtils.isNotEmpty(appDataStr) && appDataStr.length() > 10) {
                try {
                    VisualizationExport2AppVO appDataFormat = JsonUtil.parseObject(appDataStr, VisualizationExport2AppVO.class);
                    appDataFormat.setVisualizationInfo(ImportReferenceRemapper.visualizationInfo(appDataFormat.getVisualizationInfo(),newDvId));
                    // Keep relation IDs in the source namespace until final app import consumes viewIdMap.
                    appDataStr = String.valueOf(JsonUtil.toJSONString(appDataFormat));
                } catch (Exception e) {
                    LogUtil.error(e);
                    appDataStr = null;
                }
            } else {
                appDataStr = null;
            }
            // 解析动态数据
            Map<String, String> dynamicDataMap = JsonUtil.parseObject(dynamicData, Map.class);
            List<ChartViewDTO> chartViews = new ArrayList<>();
            Map<Long, ChartViewDTO> canvasViewInfo = new HashMap<>();
            Map<Long, VisualizationTemplateExtendDataDTO> extendDataInfo = new HashMap<>();
            for (Map.Entry<String, String> entry : dynamicDataMap.entrySet()) {
                String originViewId = entry.getKey();
                Object viewInfo = entry.getValue();
                try {
                    // 旧模板图表过滤器适配
                    if (viewInfo instanceof Map && ((Map) viewInfo).get("customFilter") instanceof ArrayList) {
                        ((Map) viewInfo).put("customFilter", new HashMap<>());
                    }
                } catch (Exception e) {
                    LogUtil.error("History Adaptor Error", e);
                }
                String originViewData = JsonUtil.toJSONString(entry.getValue()).toString();
                ChartViewDTO chartView = JsonUtil.parseObject(originViewData, ChartViewDTO.class);
                if (chartView == null) {
                    continue;
                }
                Long newViewId = IDUtils.snowID();
                chartView.setId(newViewId);
                chartView.setSceneId(newDvId);
                chartView.setSourceTableId(chartView.getTableId());
                chartView.setTableId(null);

                chartView.setDataFrom(CommonConstants.VIEW_DATA_FROM.TEMPLATE);
                // 数据处理 1.替换viewId 2.加入模板view data数据
                VisualizationTemplateExtendDataDTO extendDataDTO = new VisualizationTemplateExtendDataDTO(newDvId, newViewId, originViewData);
                extendDataInfo.put(newViewId, extendDataDTO);
                viewIdsMap.put(Long.valueOf(originViewId),newViewId);
                if (StringUtils.isNotEmpty(appDataStr)) {
                    chartView.setTableId(chartView.getSourceTableId());
                }
                canvasViewInfo.put(chartView.getId(), chartView);
                //插入模板数据 此处预先插入减少数据交互量
                VisualizationTemplateExtendData extendData = new VisualizationTemplateExtendData();
                templateExtendDataRepository.saveAndFlush(BeanUtils.copyBean(extendData, extendDataDTO));
            }
            templateData=VisualizationUtils.remapCanvasViewIds(templateData,viewIdsMap);
            var templateIds = new ImportReferenceRemapper.Ids(Map.of(),Map.of(),Map.of(),Map.of(),viewIdsMap,Map.of());
            canvasViewInfo.replaceAll((id,view)->{
                // The chart identity was allocated above; remap only its embedded chart references.
                ChartViewDTO mapped=ImportReferenceRemapper.chart(view,templateIds);
                mapped.setId(id);
                return mapped;
            });
            request.setComponentData(templateData);
            request.setCanvasStyleData(templateStyle);
            //Store static resource into the server
            staticResourceServer.saveFilesToServe(staticResource);
            DataVisualizationVO result = new DataVisualizationVO(newDvId, name, dvType, version, templateStyle, templateData, appDataStr, canvasViewInfo, null,viewIdsMap);
            result.setMaterialBundle(request.getMaterialBundle());
            if (DataVisualizationConstants.NEW_PANEL_FROM.NEW_INNER_TEMPLATE.equals(newFrom)) {
                result.setMaterialSourceTemplateId(request.getTemplateId());
            }
            resourceGuard.registerTemplatePreview(newDvId, canvasViewInfo.keySet());
            return result;
        } catch (DEException e) {
            throw e;
        } catch (Exception e) {
            LogUtil.error(e);
            DEException.throwException("解析错误");
            return null;
        }

    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public DataVisualizationVO decompressionLocalFile(MultipartFile file) {
        return null;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<VisualizationViewTableDTO> detailList(Long dvId) {
        // Canvas editing permission does not grant access to every underlying dataset.
        var securitySnapshot=queryPolicy.capture();
        requireVisualizationPermission(dvId, AuthEnum.MANAGE);
        QSnapshotCoreChartView snapshotCoreChartView = QSnapshotCoreChartView.snapshotCoreChartView;
        QCoreDatasetTableField coreDatasetTableField = QCoreDatasetTableField.coreDatasetTableField;

        List<VisualizationViewTableDTO> result = queryFactory.select(
                        Projections.fields(VisualizationViewTableDTO.class,
                                snapshotCoreChartView.id,
                                snapshotCoreChartView.title,
                                snapshotCoreChartView.sceneId,
                                snapshotCoreChartView.tableId,
                                snapshotCoreChartView.type,
                                snapshotCoreChartView.render,
                                snapshotCoreChartView.sceneId.as("visualizationId"),
                                coreDatasetTableField.id.as("fieldId"),
                                coreDatasetTableField.originName,
                                coreDatasetTableField.name.as("fieldName"),
                                coreDatasetTableField.type.as("fieldType"),
                                coreDatasetTableField.deType))
                .from(snapshotCoreChartView)
                .join(coreDatasetTableField).on(snapshotCoreChartView.tableId.eq(coreDatasetTableField.datasetGroupId))
                .where(snapshotCoreChartView.sceneId.eq(dvId)
                        .and(snapshotCoreChartView.id.isNotNull())
                        .and(snapshotCoreChartView.type.ne("VQuery"))).fetch();


        Map<Long,Set<Long>> permittedFields=new HashMap<>();
        result=result.stream().filter(row->{
            if(row.getTableId()==null||!resourceAuthorization.check(new BusiPerCheckDTO(row.getTableId(),BusiResourceEnum.DATASET,AuthEnum.READ)))return false;
            return permittedFields.computeIfAbsent(row.getTableId(),id->datasetTableFieldManage.listFieldsWithPermissions(id)
                    .stream().map(DatasetTableFieldDTO::getId).collect(Collectors.toSet())).contains(row.getFieldId());
        }).toList();
        List<VisualizationViewTableDTO> aggregatedResult = result.stream()
                .collect(Collectors.groupingBy(dto -> Arrays.asList(
                        dto.getId(),
                        dto.getTitle(),
                        dto.getSceneId(),
                        dto.getTableId(),
                        dto.getType(),
                        dto.getRender(),
                        dto.getVisualizationId()
                )))
                .entrySet().stream()
                .map(entry -> {
                    List<VisualizationViewTableDTO> group = entry.getValue();
                    VisualizationViewTableDTO first = group.get(0);

                    // 创建新的 DTO 对象
                    VisualizationViewTableDTO aggregatedDto = new VisualizationViewTableDTO();
                    aggregatedDto.setId(first.getId());
                    aggregatedDto.setTitle(first.getTitle());
                    aggregatedDto.setSceneId(first.getSceneId());
                    aggregatedDto.setTableId(first.getTableId());
                    aggregatedDto.setType(first.getType());
                    aggregatedDto.setRender(first.getRender());
                    aggregatedDto.setVisualizationId(first.getVisualizationId());

                    // 聚合字段信息
                    List<DatasetTableFieldDTO> tableFields = group.stream()
                            .map(dto -> {
                                DatasetTableFieldDTO fieldDto = new DatasetTableFieldDTO();
                                fieldDto.setId(dto.getFieldId());
                                fieldDto.setOriginName(dto.getOriginName());
                                fieldDto.setName(dto.getFieldName());
                                fieldDto.setType(dto.getFieldType());
                                fieldDto.setDeType(dto.getDeType());
                                return fieldDto;
                            })
                            .collect(Collectors.toList());

                    aggregatedDto.setTableFields(tableFields);
                    return aggregatedDto;
                })
                .collect(Collectors.toList());


        SnapshotDataVisualizationInfo dvInfo = snapshotDataVisualizationInfoRepository.findById(dvId).orElse(null);
        queryPolicy.requireCurrent(securitySnapshot);
        if (dvInfo != null && !CollectionUtils.isEmpty(result)) {
            Set<Long> activeChartIds = VisualizationUtils.activeChartIds(dvInfo.getComponentData());
            return aggregatedResult.stream().filter(item -> activeChartIds.contains(item.getId())).toList();
        }
        return List.of();
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public VisualizationExport2AppVO export2AppCheck(VisualizationAppExportRequest appExportRequest) {
        requireVisualizationPermission(appExportRequest.getDvId(), AuthEnum.MANAGE);
        List<Long> viewIds = appExportRequest.getViewIds();
        List<Long> dsIds = CollectionUtils.emptyIfNull(appExportRequest.getDsIds()).stream()
                .filter(Objects::nonNull)
                .toList();
        Long dvId = appExportRequest.getDvId();
        List<AppCoreChartViewVO> chartViewVOInfo = null;
        List<AppCoreDatasetGroupVO> datasetGroupVOInfo = null;
        List<AppCoreDatasetTableVO> datasetTableVOInfo = null;
        List<AppCoreDatasetTableFieldVO> datasetTableFieldVOInfo = null;
        List<AppCoreDatasourceVO> datasourceVOInfo = null;
        List<AppCoreDatasourceTaskVO> datasourceTaskVOInfo = null;

        // 校验仪表板/大屏管理权限
        requireVisualizationPermission(dvId, AuthEnum.MANAGE);
        // 校验请求数据集均具备 READ 权限
        if (CollectionUtils.isNotEmpty(dsIds)) {
            for (Long dsId : dsIds) {
                if (!corePermissionManage.checkAuth(new BusiPerCheckDTO(dsId, BusiResourceEnum.DATASET, AuthEnum.MANAGE))) {
                    denyVisualizationRead();
                }
            }
        }

        //获取所有视图信息
        if (!CollectionUtils.isEmpty(viewIds)) {
            chartViewVOInfo = coreChartViewRepository.findAllById(viewIds).stream()
                    .filter(item -> Objects.equals(item.getSceneId(), dvId))
                    .map(item -> {
                        return BeanUtils.copyBean(new AppCoreChartViewVO(), item);
                    }).collect(Collectors.toList());
        }
        if (!CollectionUtils.isEmpty(dsIds)) {
            QCoreDatasetGroup coreDatasetGroup = QCoreDatasetGroup.coreDatasetGroup;
            datasetGroupVOInfo = EntityConverter.convertList(queryFactory.selectFrom(coreDatasetGroup).where(coreDatasetGroup.id.in(dsIds)).fetch(), AppCoreDatasetGroupVO.class);

            QCoreDatasetTable coreDatasetTable = QCoreDatasetTable.coreDatasetTable;
            datasetTableVOInfo = EntityConverter.convertList(queryFactory.selectFrom(coreDatasetTable).where(coreDatasetTable.datasetGroupId.in(dsIds)).fetch(), AppCoreDatasetTableVO.class);

            QCoreDatasetTableField coreDatasetTableField = QCoreDatasetTableField.coreDatasetTableField;
            datasetTableFieldVOInfo = EntityConverter.convertList(queryFactory.selectFrom(coreDatasetTableField)
                    .where(coreDatasetTableField.datasetGroupId.in(dsIds)).fetch(), AppCoreDatasetTableFieldVO.class);

            QCoreDatasourceTask coreDatasourceTask = QCoreDatasourceTask.coreDatasourceTask;
            QCoreDatasource coreDatasource = QCoreDatasource.coreDatasource;

            datasourceVOInfo = EntityConverter.convertList(queryFactory.selectFrom(coreDatasource)
                    .innerJoin(coreDatasetTable).on(coreDatasetTable.datasourceId.eq(coreDatasource.id))
                    .where(coreDatasetTable.datasetGroupId.in(dsIds)).fetch(), AppCoreDatasourceVO.class);

            if (CollectionUtils.isNotEmpty(datasourceVOInfo)) {
                datasourceVOInfo.forEach(this::maskDatasourceConfiguration);
            }

            datasourceTaskVOInfo = EntityConverter.convertList(queryFactory.selectFrom(coreDatasourceTask)
                    .innerJoin(coreDatasource).on(coreDatasourceTask.dsId.eq(coreDatasource.id))
                    .innerJoin(coreDatasetTable).on(coreDatasetTable.datasourceId.eq(coreDatasource.id))
                    .where(coreDatasetTable.datasetGroupId.in(dsIds))
                    .fetch(), AppCoreDatasourceTaskVO.class);


        }

        if (CollectionUtils.isEmpty(datasourceVOInfo)) {
            DEException.throwException("当前不存在数据源无法导出");
        } else if (datasourceVOInfo.stream().anyMatch(datasource -> DatasourceConfiguration.DatasourceType.API.name().equals(datasource.getType()))) {
            DEException.throwException(Translator.get("i18n_app_error_no_api"));
        }


        List<VisualizationLinkageVO> linkageVOInfo = visualizationLinkageRepository.findByDvId(dvId).stream().map(item -> {
            VisualizationLinkageVO linkageVO = BeanUtils.copyBean(new VisualizationLinkageVO(), item);
            return linkageVO;
        }).collect(Collectors.toList());

        QVisualizationLinkageField visualizationLinkageField = QVisualizationLinkageField.visualizationLinkageField;
        QVisualizationLinkage visualizationLinkage = QVisualizationLinkage.visualizationLinkage;

        List<VisualizationLinkageFieldVO> linkageFieldVOInfo = EntityConverter.convertList(queryFactory.selectFrom(visualizationLinkageField)
                .innerJoin(visualizationLinkage).on(visualizationLinkageField.linkageId.eq(visualizationLinkage.id))
                .where(visualizationLinkage.dvId.eq(dvId)).fetch(), VisualizationLinkageFieldVO.class);

        List<VisualizationLinkJumpVO> linkJumpVOInfo = visualizationLinkJumpRepository.findBySourceDvId(dvId).stream().map(item -> {
            VisualizationLinkJumpVO linkJumpVO = BeanUtils.copyBean(new VisualizationLinkJumpVO(), item);
            return linkJumpVO;
        }).collect(Collectors.toList());

        QVisualizationLinkJumpInfo visualizationLinkJumpInfo = QVisualizationLinkJumpInfo.visualizationLinkJumpInfo;
        QVisualizationLinkJump visualizationLinkJump = QVisualizationLinkJump.visualizationLinkJump;

        List<VisualizationLinkJumpInfoVO> linkJumpInfoVOInfo = EntityConverter.convertList(queryFactory.selectFrom(visualizationLinkJumpInfo)
                .innerJoin(visualizationLinkJump).on(visualizationLinkJumpInfo.linkJumpId.eq(visualizationLinkJump.id))
                .where(visualizationLinkJump.sourceDvId.eq(dvId)).fetch(), VisualizationLinkJumpInfoVO.class);

        QVisualizationLinkJumpTargetViewInfo visualizationLinkJumpTargetViewInfo = QVisualizationLinkJumpTargetViewInfo.visualizationLinkJumpTargetViewInfo;
        List<VisualizationLinkJumpTargetViewInfoVO> listJumpTargetViewInfoVO = EntityConverter.convertList(queryFactory.selectFrom(visualizationLinkJumpTargetViewInfo)
                .innerJoin(visualizationLinkJumpInfo).on(visualizationLinkJumpTargetViewInfo.linkJumpInfoId.eq(visualizationLinkJumpInfo.id))
                .innerJoin(visualizationLinkJump).on(visualizationLinkJump.id.eq(visualizationLinkJumpInfo.linkJumpId))
                .where(visualizationLinkJump.sourceDvId.eq(dvId))
                .fetch(), VisualizationLinkJumpTargetViewInfoVO.class);


        return new VisualizationExport2AppVO(chartViewVOInfo, datasetGroupVOInfo, datasetTableVOInfo, datasetTableFieldVOInfo, datasourceVOInfo, datasourceTaskVOInfo, linkJumpVOInfo, linkJumpInfoVOInfo, listJumpTargetViewInfoVO, linkageVOInfo, linkageFieldVOInfo);
    }

    private void maskDatasourceConfiguration(AppCoreDatasourceVO datasource) {
        if (datasource == null || StringUtils.isBlank(datasource.getConfiguration())) {
            return;
        }
        String type = datasource.getType();
        if (type == null || DatasourceConfiguration.DatasourceType.Excel.name().equals(type)
                || DatasourceConfiguration.DatasourceType.ExcelRemote.name().equals(type)
                || DatasourceConfiguration.DatasourceType.API.name().equals(type)) {
            return;
        }
        try {
            JsonNode configNode = JsonUtil.parseObject(datasource.getConfiguration(), JsonNode.class);
            datasource.setConfiguration(ConfigurationCredentials.mask(configNode).toString());
        } catch (Exception e) {
            LogUtil.error("Failed to mask datasource configuration for export2AppCheck", e);
            datasource.setConfiguration(null);
        }
    }


    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void nameCheck(DataVisualizationBaseRequest request) {
        if(request==null||StringUtils.isBlank(request.getName()))
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var actor=io.dataease.enterprise.security.EnterpriseIdentityContext.require();
        boolean existingOperation=Set.of("move","rename","edit","copy").contains(StringUtils.defaultString(request.getOpt()));
        var stored=existingOperation?requireVisualizationPermission(request.getId(),AuthEnum.MANAGE):null;
        if(stored!=null){
            request.setType(stored.getType());
            request.setNodeType(stored.getNodeType());
            if(request.getPid()==null)request.setPid(stored.getPid());
        }
        if(request.getPid()==null)request.setPid(0L);
        if(stored==null||!Objects.equals(request.getPid(),stored.getPid())||"copy".equals(request.getOpt()))
            rootFolderCreatePermissionManage.check(request.getPid(),destinationType(request.getType()));
        Long organizationId=stored==null||"copy".equals(request.getOpt())?actor.organizationId():stored.getOrgId();
        if(organizationId==null)throw DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");

        if (DataVisualizationConstants.RESOURCE_OPT_TYPE.MOVE.equals(request.getOpt()) || DataVisualizationConstants.RESOURCE_OPT_TYPE.RENAME.equals(request.getOpt()) || DataVisualizationConstants.RESOURCE_OPT_TYPE.EDIT.equals(request.getOpt()) || DataVisualizationConstants.RESOURCE_OPT_TYPE.COPY.equals(request.getOpt())) {
            if (request.getPid() == null) {
                if (request.getId() == null) {
                    DEException.throwException(ResultCode.PARAM_NOT_COMPLETE.code(), ResultCode.PARAM_NOT_COMPLETE.message());
                }
                DataVisualizationInfo result = dataVisualizationInfoRepository.findById(request.getId()).orElse(null);
                if (result == null) {
                    DEException.throwException(Translator.get("i18n_resource_not_exists"));
                }
                request.setPid(result.getPid());
            }
        }

        Specification<DataVisualizationInfo> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("deleteFlag"), DataVisualizationConstants.DELETE_FLAG.AVAILABLE));
            predicates.add(cb.equal(root.get("orgId"),organizationId));
            predicates.add(cb.equal(root.get("pid"), request.getPid()));
            predicates.add(cb.notEqual(root.get("pid"), -1L));
            if (DataVisualizationConstants.RESOURCE_OPT_TYPE.MOVE.equals(request.getOpt()) || DataVisualizationConstants.RESOURCE_OPT_TYPE.RENAME.equals(request.getOpt()) || DataVisualizationConstants.RESOURCE_OPT_TYPE.EDIT.equals(request.getOpt())) {
                predicates.add(cb.notEqual(root.get("id"), request.getId()));
            }
            predicates.add(cb.equal(root.get("name"), request.getName().trim()));
            predicates.add(cb.equal(root.get("nodeType"), request.getNodeType()));
            predicates.add(cb.equal(root.get("type"), request.getType()));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        List<DataVisualizationInfo> existList = dataVisualizationInfoRepository.findAll(spec);
        if (CollectionUtils.isNotEmpty(existList) && existList.stream().anyMatch(item -> item.getName().equals(request.getName().trim()))) {
            DEException.throwException("当前名称已经存在");
        }
    }

    public String getAbsPath(Long id) {
        ChartViewDTO viewDTO = chartViewManege.findChartViewAround(String.valueOf(id));
        if (viewDTO == null) {
            return null;
        }
        if (viewDTO.getPid() == null) {
            return viewDTO.getTitle();
        }
        List<DataVisualizationInfo> parents = getParents(viewDTO.getPid());
        StringBuilder stringBuilder = new StringBuilder();
        parents.forEach(ele -> {
            if (ObjectUtils.isNotEmpty(ele)) {
                stringBuilder.append(ele.getName()).append("/");
            }
        });
        stringBuilder.append(viewDTO.getTitle());
        return stringBuilder.toString();
    }

    public List<DataVisualizationInfo> getParents(Long id) {
        List<DataVisualizationInfo> list = new ArrayList<>();
        DataVisualizationInfo dataVisualizationInfo = dataVisualizationInfoRepository.findById(id).orElse(null);
        list.add(dataVisualizationInfo);
        if (dataVisualizationInfo.getPid().equals(dataVisualizationInfo.getId())) {
            return list;
        }
        getParent(list, dataVisualizationInfo);
        Collections.reverse(list);
        return list;
    }

    public void getParent(List<DataVisualizationInfo> list, DataVisualizationInfo dataVisualizationInfo) {
        if (ObjectUtils.isNotEmpty(dataVisualizationInfo) && dataVisualizationInfo.getPid() != null && !dataVisualizationInfo.getPid().equals(dataVisualizationInfo.getId())) {
            DataVisualizationInfo d = dataVisualizationInfoRepository.findById(dataVisualizationInfo.getPid()).orElse(null);
            list.add(d);
            getParent(list, d);
        }
    }

    public List<Long> getEnabledViewIds(Long dvId, String resourceTable) {
        List<Long> result = new ArrayList<>();
        DataVisualizationVO dvInfo = coreVisualizationManage.findDvInfo(dvId, null, resourceTable);
        // 画布过滤只使用图表 ID，正式表和快照表都无需加载完整实体。
        List<Long> viewIds;
        if (resourceTable.equalsIgnoreCase("core")) {
            QCoreChartView coreChartView = QCoreChartView.coreChartView;
            viewIds = queryFactory
                    .select(coreChartView.id)
                    .from(coreChartView)
                    .where(coreChartView.sceneId.eq(dvId))
                    .fetch();
        } else {
            QSnapshotCoreChartView snapshotCoreChartView = QSnapshotCoreChartView.snapshotCoreChartView;
            viewIds = queryFactory
                    .select(snapshotCoreChartView.id)
                    .from(snapshotCoreChartView)
                    .where(snapshotCoreChartView.sceneId.eq(dvId))
                    .fetch();
        }

        if (CollectionUtils.isNotEmpty(viewIds) && dvInfo != null) {
            Set<Long> activeChartIds = VisualizationUtils.activeChartIds(dvInfo.getComponentData());
            result = viewIds.stream().filter(activeChartIds::contains).toList();
        }
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void exportLogApp(DataVisualizationBaseRequest request) throws Exception {

    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void exportLogTemplate(DataVisualizationBaseRequest request) throws Exception {

    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void exportLogPDF(DataVisualizationBaseRequest request) throws Exception {

    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void exportLogImg(DataVisualizationBaseRequest request) throws Exception {

    }

    @Resource
    private ResourcePermissionManage resourcePermissionManage;

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<DatasetPermissionTemplate> queruDatasetPermissionTemplate(Long resourceId) {
        var snapshot = queryPolicy.capture();
        requireVisualizationPermission(resourceId, AuthEnum.MANAGE);
        var result = resourcePermissionManage.queruDatasetPermissionTemplate(resourceId);
        for (var template : result) {
            resourceAuthorization.require(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(
                    template.getDatasetId(), BusiResourceEnum.DATASET, AuthEnum.MANAGE));
        }
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<DatasetPermissionTemplate> queryDatasetPermissionTemplates(List<Long> datasetIds) {
        if (datasetIds == null || datasetIds.size() > 200 || datasetIds.stream().anyMatch(id -> id == null || id <= 0))
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var snapshot = queryPolicy.capture();
        for (Long id : new LinkedHashSet<>(datasetIds)) {
            resourceAuthorization.require(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(
                    id, BusiResourceEnum.DATASET, AuthEnum.MANAGE));
        }
        var result = resourcePermissionManage.queryDatasetPermissionTemplates(datasetIds);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }
}
