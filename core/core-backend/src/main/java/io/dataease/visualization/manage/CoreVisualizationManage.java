package io.dataease.visualization.manage;


import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.core.types.dsl.PathBuilder;
import io.dataease.enterprise.domain.ResourceEntity;
import com.querydsl.jpa.JPAExpressions;
import io.dataease.api.permissions.auth.vo.PermissionValVO;
import io.dataease.constant.AuthEnum;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.core.types.ExpressionUtils;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.api.visualization.dto.VisualizationViewTableDTO;
import io.dataease.api.visualization.request.DataVisualizationBaseRequest;
import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.visualization.vo.DataVisualizationVO;
import io.dataease.api.visualization.vo.VisualizationResourceVO;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.commons.constants.DataVisualizationConstants;
import io.dataease.commons.constants.OptConstants;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.constant.CommonConstants;
import io.dataease.dao.auto.entity.*;
import io.dataease.dao.auto.entity.QCoreDatasetGroup;
import io.dataease.dao.auto.entity.QCoreDatasource;
import io.dataease.dao.auto.entity.QDataVisualizationInfo;
import io.dataease.operation.dao.auto.entity.QCoreOptRecent;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.BusiNodeVO;
import io.dataease.operation.manage.CoreOptRecentManage;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.result.PageResult;
import io.dataease.utils.*;
import io.dataease.visualization.dao.auto.entity.*;
import io.dataease.visualization.dao.auto.entity.QCoreStore;
import io.dataease.visualization.dao.auto.mapper.*;
import io.dataease.visualization.dao.ext.po.VisualizationNodePO;
import io.dataease.visualization.dao.ext.po.VisualizationResourcePO;
import io.dataease.visualization.dto.VisualizationNodeBO;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.Query;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Component
@Transactional
public class CoreVisualizationManage {
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService communityCatalog;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.ResourceDeletionIsolation deletionIsolation;

    @Resource
    private JPAQueryFactory queryFactory;
    @Resource
    CoreChartViewRepository coreChartViewRepository;
    @Resource
    private DataVisualizationInfoRepository dataVisualizationInfoRepository;

    @Resource
    private SnapshotDataVisualizationInfoRepository snapshotDataVisualizationInfoRepository;

    @Resource
    private CoreOptRecentManage coreOptRecentManage;
    @Resource
    private VisualizationResourceStore visualizationResourceStore;
    @Resource
    private io.dataease.share.manage.XpackShareManage shares;
    @Resource
    private VisualizationStoreManage favorites;
    @Autowired
    private SnapshotCoreChartViewRepository snapshotCoreChartViewRepository;

    public List<BusiNodeVO> tree(BusiNodeRequest request) {
        List<VisualizationNodeBO> nodes = new ArrayList<>();
        if (ObjectUtils.isEmpty(request.getLeaf()) || !request.getLeaf()) {
            nodes.add(rootNode());
        }
        QDataVisualizationInfo dataVisualizationInfo = QDataVisualizationInfo.dataVisualizationInfo;
        JPAQuery<VisualizationNodePO> query = queryFactory.select(
                        Projections.fields(VisualizationNodePO.class,
                                dataVisualizationInfo.id.castToNum(Long.class).as("id"),
                                dataVisualizationInfo.name,
                                dataVisualizationInfo.pid.castToNum(Long.class).as("pid"),
                                dataVisualizationInfo.nodeType,
                                dataVisualizationInfo.mobileLayout.castToNum(Integer.class).as("extraFlag"),
                                dataVisualizationInfo.status.as("extraFlag1")))
                .from(dataVisualizationInfo)
                .where(dataVisualizationInfo.deleteFlag.eq(false).or(dataVisualizationInfo.deleteFlag.isNull()))
                .where(dataVisualizationInfo.pid.ne(-1L))
                .where(dataVisualizationInfo.type.eq(request.getBusiFlag()))
                .orderBy(dataVisualizationInfo.createTime.desc());
        if (CommonConstants.RESOURCE_TABLE.SNAPSHOT.equals(request.getResourceTable())) {
            query.where(dataVisualizationInfo.status.in(Arrays.asList(1, 2)));
        }
        if (ObjectUtils.isNotEmpty(request.getLeaf())) {
            query.where(dataVisualizationInfo.nodeType.eq(request.getLeaf() ? "leaf" : "folder"));
        }
        // The community catalog below is the authoritative visibility check.

        List<VisualizationNodePO> pos = query.fetch();
        if (CollectionUtils.isNotEmpty(pos)) {
            nodes.addAll(pos.stream().map(this::convert).toList());
        }
        return communityCatalog.filterBusinessTree(("dataV".equalsIgnoreCase(request.getBusiFlag()) || "screen".equalsIgnoreCase(request.getBusiFlag()) ? BusiResourceEnum.SCREEN : BusiResourceEnum.PANEL), TreeUtils.mergeTree(nodes, BusiNodeVO.class, false));
    }

    public void dataVisualizationInit() {
        List<Long> resourceIds = dataVisualizationInfoRepository.findByPid(-1L)
                .stream().map(DataVisualizationInfo::getId).toList();
        if (CollectionUtils.isNotEmpty(resourceIds)) {
            resourceIds.forEach(this::delete);
        }
    }

    @Transactional
    public void delete(Long id) {
        delete(id, false);
    }

    @Transactional
    public void delete(Long id, boolean rootOrgNode) {
        if (!rootOrgNode) {
            DataVisualizationInfo info = dataVisualizationInfoRepository.findById(id).orElse(null);
            if (ObjectUtils.isEmpty(info)) {
                return;
            }
        }
        Set<Long> delIds = new LinkedHashSet<>();
        Stack<Long> stack = new Stack<>();
        if (rootOrgNode) {
            // 组织同名根目录为虚拟目录，业务表无自身记录，直接从其子节点开始收集
            List<Long> childrenIdList = dataVisualizationInfoRepository.queryChildrenId(id);
            if (CollectionUtils.isNotEmpty(childrenIdList)) {
                childrenIdList.forEach(stack::add);
            }
        } else {
            stack.add(id);
        }
        while (!stack.isEmpty()) {
            Long tempPid = stack.pop();
            if (isTopNode(tempPid)) continue;
            if (!delIds.add(tempPid)) continue;
            if (delIds.size() > 10000)
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");

            List<Long> childrenIdList = dataVisualizationInfoRepository.queryChildrenId(tempPid);
            if (CollectionUtils.isNotEmpty(childrenIdList)) {
                childrenIdList.forEach(kid -> {
                    if (!delIds.contains(kid)) {
                        stack.add(kid);
                    }
                });
            }
        }
        // Remove dependents before their parent rows, within the same transaction.
        if (delIds.isEmpty()) return;
        shares.deleteBatchByResourceIds(delIds);
        favorites.deleteByResourceIds(delIds);
        for (Long deletedId : delIds) {
            var stored = dataVisualizationInfoRepository.findById(deletedId).orElseThrow(CoreVisualizationManage::missingResource);
            var kind = "dashboard".equals(stored.getType()) ? BusiResourceEnum.PANEL
                    : "dataV".equals(stored.getType()) ? BusiResourceEnum.SCREEN : null;
            if (kind == null) throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            boolean isolated = !rootOrgNode && EnterpriseIdentityContext.verifiedActor()!=null
                    && deletionIsolation!=null && deletionIsolation.independentCanvas(deletedId);
            visualizationResourceStore.deleteRelations(deletedId);
            communityCatalog.forgetPersisted(kind,deletedId,isolated);
        }
        snapshotDataVisualizationInfoRepository.deleteAllByIdInBatch(delIds);
        dataVisualizationInfoRepository.deleteAllByIdInBatch(delIds);

        // 删除图表信息
        coreChartViewRepository.deleteBySceneIds(delIds);
        snapshotCoreChartViewRepository.deleteBySceneIds(delIds);

        if (!rootOrgNode && EnterpriseIdentityContext.verifiedActor() != null) {
            coreOptRecentManage.saveOpt(id, OptConstants.OPT_RESOURCE_TYPE.VISUALIZATION, OptConstants.OPT_TYPE.DELETE);
        }
    }

    public void move(DataVisualizationBaseRequest request) {
        if (request == null || request.getId() == null || request.getPid() == null || request.getPid() < 0
                || Objects.equals(request.getId(), request.getPid()))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        if (!Boolean.TRUE.equals(request.getMoveFromUpdate())) {
            var core = dataVisualizationInfoRepository.lockForSave(request.getId()).orElseThrow(CoreVisualizationManage::missingResource);
            var snapshot = snapshotDataVisualizationInfoRepository.findById(core.getId()).orElseThrow(CoreVisualizationManage::missingResource);
            if(request.getPid()==null)throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            core.setPid(request.getPid());
            snapshot.setPid(request.getPid());
            if(StringUtils.isNotBlank(request.getName())){
                core.setName(request.getName());
                snapshot.setName(request.getName());
            }
            long now=System.currentTimeMillis();
            String editor=String.valueOf(V3UserUtil.getUid());
            core.setUpdateTime(now);core.setUpdateBy(editor);
            snapshot.setUpdateTime(now);snapshot.setUpdateBy(editor);
            syncCatalog(core);
            dataVisualizationInfoRepository.saveAndFlush(core);
            snapshotDataVisualizationInfoRepository.saveAndFlush(snapshot);
            coreOptRecentManage.saveOpt(core.getId(), OptConstants.OPT_RESOURCE_TYPE.VISUALIZATION, OptConstants.OPT_TYPE.UPDATE);
        }
    }

    public Long innerSave(DataVisualizationInfo visualizationInfo) {
        visualizationInfo.setVersion(3);
        return preInnerSave(visualizationInfo);
    }

    public Long preInnerSave(DataVisualizationInfo visualizationInfo) {
        return persistInitialCanvas(visualizationInfo, false);
    }

    /** Finalize only a private copy already allocated and registered by copy(). */
    public Long finalizeCopy(DataVisualizationInfo visualizationInfo) {
        return persistInitialCanvas(visualizationInfo, true);
    }

    private Long persistInitialCanvas(DataVisualizationInfo visualizationInfo, boolean copy) {
        if (visualizationInfo == null || Boolean.TRUE.equals(visualizationInfo.getOrgRoot())
                || !("dashboard".equals(visualizationInfo.getType()) || "dataV".equals(visualizationInfo.getType()))
                || !("leaf".equals(visualizationInfo.getNodeType()) || "folder".equals(visualizationInfo.getNodeType())))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        if (visualizationInfo.getId() == null) {
            Long id = IDUtils.snowID();
            visualizationInfo.setId(id);
        }

        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        Long uid = actor.userId();
        Long oid = actor.organizationId();
        Long createdAt = System.currentTimeMillis();
        if (copy) {
            var stored = dataVisualizationInfoRepository.lockForSave(visualizationInfo.getId())
                    .orElseThrow(CoreVisualizationManage::missingResource);
            var draft = snapshotDataVisualizationInfoRepository.findById(visualizationInfo.getId())
                    .orElseThrow(CoreVisualizationManage::missingResource);
            if (!Objects.equals(stored.getPid(), -1L) || !Objects.equals(draft.getPid(), -1L)
                    || !Objects.equals(stored.getType(), visualizationInfo.getType())
                    || !Objects.equals(draft.getType(), stored.getType())
                    || !Objects.equals(stored.getOrgId(), oid) || !Objects.equals(draft.getOrgId(), oid)
                    || !Objects.equals(stored.getCreateBy(), uid.toString())
                    || !Objects.equals(draft.getCreateBy(), uid.toString())
                    || Boolean.TRUE.equals(stored.getDeleteFlag()) || Boolean.TRUE.equals(draft.getDeleteFlag())
                    || visualizationInfo.getPid() == null || visualizationInfo.getPid() < 0
                    || !"leaf".equals(visualizationInfo.getNodeType()))
                throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
            createdAt = stored.getCreateTime();
        } else if (dataVisualizationInfoRepository.existsById(visualizationInfo.getId())
                || snapshotDataVisualizationInfoRepository.existsById(visualizationInfo.getId())) {
            throw DEException.of(io.dataease.exception.ErrorCategory.CONFLICT, "i18n_error_version_conflict");
        }
        visualizationInfo.setVersion(3);
        visualizationInfo.setDeleteFlag(DataVisualizationConstants.DELETE_FLAG.AVAILABLE);
        visualizationInfo.setDeleteTime(null);
        visualizationInfo.setDeleteBy(null);
        visualizationInfo.setStatus(visualizationInfo.getStatus());
        visualizationInfo.setCreateBy(uid.toString());
        visualizationInfo.setUpdateBy(uid.toString());
        visualizationInfo.setCreateTime(createdAt);
        visualizationInfo.setUpdateTime(System.currentTimeMillis());
        visualizationInfo.setOrgId(oid);
        dataVisualizationInfoRepository.saveAndFlush(visualizationInfo);
        communityCatalog.recordPersisted("dataV".equals(visualizationInfo.getType()) ? BusiResourceEnum.SCREEN : BusiResourceEnum.PANEL,visualizationInfo.getId(),visualizationInfo.getPid(),visualizationInfo.getName(),"leaf".equals(visualizationInfo.getNodeType()),!copy);
        // 镜像文件插入
        SnapshotDataVisualizationInfo snapshotVisualizationInfo = new SnapshotDataVisualizationInfo();
        BeanUtils.copyBean(snapshotVisualizationInfo, visualizationInfo);
        snapshotDataVisualizationInfoRepository.saveAndFlush(snapshotVisualizationInfo);
        coreOptRecentManage.saveOpt(visualizationInfo.getId(), OptConstants.OPT_RESOURCE_TYPE.VISUALIZATION, OptConstants.OPT_TYPE.NEW);
        return Long.valueOf(visualizationInfo.getId());
    }

    public void innerEdit(DataVisualizationInfo visualizationInfo) {
        innerEdit(visualizationInfo,false);
    }

    public void innerEditDraft(DataVisualizationInfo visualizationInfo) {
        innerEdit(visualizationInfo,true);
    }

    public void innerEditLocalPublication(DataVisualizationInfo visualizationInfo) {
        innerEdit(visualizationInfo,true,true);
    }

    private void innerEdit(DataVisualizationInfo visualizationInfo, boolean draftOnly) {
        innerEdit(visualizationInfo,draftOnly,false);
    }

    private void innerEdit(DataVisualizationInfo visualizationInfo, boolean draftOnly, boolean localPublication) {
        if (visualizationInfo == null || Boolean.TRUE.equals(visualizationInfo.getOrgRoot())) {
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        }
        // 镜像和主表保持名称一致
        Long uid = V3UserUtil.getUid();
        visualizationInfo.setUpdateTime(System.currentTimeMillis());
        visualizationInfo.setUpdateBy(uid.toString());
        visualizationInfo.setVersion(3);
        // Patch the stored draft and published metadata. Never merge a sparse
        // client entity over the published canvas or overwrite its identity.
        DataVisualizationInfo coreVisualizationInfo = dataVisualizationInfoRepository.lockForSave(visualizationInfo.getId())
                .orElseThrow(CoreVisualizationManage::missingResource);
        SnapshotDataVisualizationInfo snapshotVisualizationInfo = snapshotDataVisualizationInfoRepository
                .findById(visualizationInfo.getId()).orElseThrow(CoreVisualizationManage::missingResource);
        // A draft save may move a placeholder or change publication visibility.
        // Such changes still require a full authorization invalidation.
        Integer previousStatus = coreVisualizationInfo.getStatus();
        Integer nextStatus = visualizationInfo.getStatus() == null ? previousStatus : visualizationInfo.getStatus();
        boolean sameVisibility = Objects.equals(previousStatus, nextStatus)
                || (previousStatus != null && nextStatus != null && previousStatus > 0 && nextStatus > 0);
        draftOnly = draftOnly && sameVisibility;
        patchDraft(snapshotVisualizationInfo, visualizationInfo);
        if(visualizationInfo.getStatus()!=null)coreVisualizationInfo.setStatus(visualizationInfo.getStatus());
        if(visualizationInfo.getPid()!=null)coreVisualizationInfo.setPid(visualizationInfo.getPid());
        if(visualizationInfo.getContentId()!=null)coreVisualizationInfo.setContentId(visualizationInfo.getContentId());
        if(visualizationInfo.getName()!=null)coreVisualizationInfo.setName(visualizationInfo.getName());
        coreVisualizationInfo.setUpdateTime(System.currentTimeMillis());
        coreVisualizationInfo.setUpdateBy(uid.toString());
        coreVisualizationInfo.setVersion(3);
        syncCatalog(coreVisualizationInfo,draftOnly,localPublication && draftOnly);
        snapshotDataVisualizationInfoRepository.saveAndFlush(snapshotVisualizationInfo);
        dataVisualizationInfoRepository.saveAndFlush(coreVisualizationInfo);
        coreOptRecentManage.saveOpt(visualizationInfo.getId(), OptConstants.OPT_RESOURCE_TYPE.VISUALIZATION, OptConstants.OPT_TYPE.UPDATE);
    }

    static void patchDraft(SnapshotDataVisualizationInfo target, DataVisualizationInfo patch) {
        if(patch.getName()!=null)target.setName(patch.getName());
        if(patch.getPid()!=null)target.setPid(patch.getPid());
        if(patch.getLevel()!=null)target.setLevel(patch.getLevel());
        if(patch.getCanvasStyleData()!=null)target.setCanvasStyleData(patch.getCanvasStyleData());
        if(patch.getComponentData()!=null)target.setComponentData(patch.getComponentData());
        if(patch.getMobileLayout()!=null)target.setMobileLayout(patch.getMobileLayout());
        if(patch.getStatus()!=null)target.setStatus(patch.getStatus());
        if(patch.getSelfWatermarkStatus()!=null)target.setSelfWatermarkStatus(patch.getSelfWatermarkStatus());
        if(patch.getSort()!=null)target.setSort(patch.getSort());
        if(patch.getRemark()!=null)target.setRemark(patch.getRemark());
        if(patch.getContentId()!=null)target.setContentId(patch.getContentId());
        target.setUpdateBy(patch.getUpdateBy());
        target.setUpdateTime(patch.getUpdateTime());
        target.setVersion(3);
    }

    private void syncCatalog(DataVisualizationInfo stored) {
        syncCatalog(stored,false);
    }

    private void syncCatalog(DataVisualizationInfo stored, boolean draftOnly) {
        syncCatalog(stored,draftOnly,false);
    }

    private void syncCatalog(DataVisualizationInfo stored, boolean draftOnly, boolean localPublication) {
        BusiResourceEnum type;
        if("dashboard".equals(stored.getType()))type=BusiResourceEnum.PANEL;
        else if("dataV".equals(stored.getType()))type=BusiResourceEnum.SCREEN;
        else throw missingResource();
        if (localPublication)
            communityCatalog.recordPersisted(type,stored.getId(),stored.getPid(),stored.getName(),"leaf".equals(stored.getNodeType()),false,draftOnly,true);
        else communityCatalog.recordPersisted(type,stored.getId(),stored.getPid(),stored.getName(),"leaf".equals(stored.getNodeType()),false,draftOnly);
    }

    private static DEException missingResource(){
        return DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
    }

    private boolean isTopNode(Long pid) {
        return ObjectUtils.isEmpty(pid) || pid.equals(0L);
    }

    private VisualizationNodeBO rootNode() {
        return new VisualizationNodeBO(0L, "root", false, 7, -1L, 0, 1);
    }

    private VisualizationNodeBO convert(VisualizationNodePO po) {
        return new VisualizationNodeBO(po.getId(), po.getName(), StringUtils.equals(po.getNodeType(), "leaf"), 9, po.getPid(), po.getExtraFlag(), po.getExtraFlag1());
    }

    public CoreVisualizationManage proxy() {
        return CommonBeanFactory.getBean(this.getClass());
    }

    public PageResult<VisualizationResourceVO> query(int pageNum, int pageSize, VisualizationWorkbranchQueryRequest request) {
        Page<VisualizationResourcePO> poPage = proxy().queryVisualizationPage(pageNum, pageSize, request);
        if (poPage == null) {
            return new PageResult<>();
        }
        Page<VisualizationResourceVO> visualizationResourcePOPageIPage = poPage.map(po -> {
            return new VisualizationResourceVO(
                    po.getId(), po.getResourceId(), po.getName(),
                    po.getType(), String.valueOf(po.getCreator()), String.valueOf(po.getLastEditor()), po.getLastEditTime(),
                    po.getFavorite(), po.getWeight(), po.getExtFlag(), po.getExtFlag1());
        });
        return new PageResult<>(visualizationResourcePOPageIPage);
    }


    public Page<VisualizationResourcePO> queryVisualizationPage(int goPage, int pageSize, VisualizationWorkbranchQueryRequest request) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (request == null || goPage < 1 || pageSize < 1 || pageSize > 100)
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        Long uid = actor.userId();
        String type = null;
        if (StringUtils.isNotBlank(request.getType())) {
            type = request.getType().toLowerCase(Locale.ROOT);
            if (!Set.of("dataset", "datasource", "panel", "screen").contains(type))
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }
        boolean allResources = "all".equals(request.getQueryFrom());
        boolean isAsc = request.isAsc();
        String keyword = request.getKeyword();

        // Use QueryDSL for database-agnostic queries
        QCoreDatasetGroup dataset = QCoreDatasetGroup.coreDatasetGroup;
        QCoreDatasource datasource = QCoreDatasource.coreDatasource;
        QDataVisualizationInfo visualization = QDataVisualizationInfo.dataVisualizationInfo;
        QCoreOptRecent optRecent = QCoreOptRecent.coreOptRecent;
        QCoreStore store = QCoreStore.coreStore;

        // For administrators, the registered-leaf predicate is the RBAC scope.
        // Organization admins must still match their active organization; avoid
        // loading its entire catalog and constructing redundant IN lists.
        boolean explicitGrants = requiresExplicitWorkspaceGrants(actor);
        Map<BusiResourceEnum, Map<Long, PermissionValVO>> permissions = new EnumMap<>(BusiResourceEnum.class);
        if (explicitGrants) {
            for (var kind : List.of(BusiResourceEnum.DATASET, BusiResourceEnum.DATASOURCE, BusiResourceEnum.PANEL, BusiResourceEnum.SCREEN)) {
                if (type == null || kind.name().equalsIgnoreCase(type))
                    permissions.put(kind, communityCatalog.currentCatalogPermissions(kind));
            }
        }
        // Each branch is authorized and sorted in the database before loading page windows.
        // 1. Dataset query
        JPAQuery<VisualizationResourcePO> datasetQuery = queryFactory
                .select(Projections.bean(VisualizationResourcePO.class,
                        dataset.id.as("id"),
                        dataset.id.as("resourceId"),
                        dataset.name.as("name"),
                        ExpressionUtils.as(Expressions.constant(0), "extFlag"),
                        ExpressionUtils.as(Expressions.constant(1), "extFlag1"),
                        ExpressionUtils.as(Expressions.constant("dataset"), "type"),
                        dataset.createBy.castToNum(Long.class).as("creator"),
                        dataset.updateBy.castToNum(Long.class).as("lastEditor"),
                        dataset.lastUpdateTime.coalesce(0L).as("lastEditTime"),
                        ExpressionUtils.as(store.resourceId.isNotNull(), "favorite")
                ))
                .from(dataset)
                .leftJoin(store).on(dataset.id.eq(store.resourceId).and(store.uid.eq(uid)).and(store.resourceType.eq(BusiResourceEnum.DATASET.getFlag())))
                .where(dataset.nodeType.eq("dataset"));

        // Apply filters to dataset query
        if (StringUtils.isNotBlank(keyword)) {
            datasetQuery.where(dataset.name.lower().like("%" + keyword.toLowerCase() + "%"));
        }
        if (StringUtils.isNotBlank(type) && !"dataset".equals(type)) {
            // If type filter doesn't match, return empty for this query
            datasetQuery.where(Expressions.FALSE);
        }
        if (!allResources) {
            datasetQuery.where(JPAExpressions.selectOne().from(optRecent).where(
                    dataset.id.eq(optRecent.resourceId), optRecent.uid.eq(uid),
                    optRecent.resourceType.eq(OptConstants.OPT_RESOURCE_TYPE.DATASET),
                    optRecent.optType.ne(OptConstants.OPT_TYPE.DELETE)).exists());
        }

        // 2. Datasource query
        JPAQuery<VisualizationResourcePO> datasourceQuery = queryFactory
                .select(Projections.bean(VisualizationResourcePO.class,
                        datasource.id.as("id"),
                        datasource.id.as("resourceId"),
                        datasource.name.as("name"),
                        ExpressionUtils.as(Expressions.constant(0), "extFlag"),
                        ExpressionUtils.as(Expressions.constant(1), "extFlag1"),
                        ExpressionUtils.as(Expressions.constant("datasource"), "type"),
                        datasource.createBy.castToNum(Long.class).as("creator"),
                        datasource.updateBy.as("lastEditor"),
                        datasource.updateTime.coalesce(0L).as("lastEditTime"),
                        ExpressionUtils.as(store.resourceId.isNotNull(), "favorite")
                ))
                .from(datasource)
                .leftJoin(store).on(datasource.id.eq(store.resourceId).and(store.uid.eq(uid)).and(store.resourceType.eq(BusiResourceEnum.DATASOURCE.getFlag())))
                .where(datasource.type.ne("folder"));

        if (StringUtils.isNotBlank(keyword)) {
            datasourceQuery.where(datasource.name.lower().like("%" + keyword.toLowerCase() + "%"));
        }
        if (StringUtils.isNotBlank(type) && !"datasource".equals(type)) {
            datasourceQuery.where(Expressions.FALSE);
        }
        if (!allResources) {
            datasourceQuery.where(JPAExpressions.selectOne().from(optRecent).where(
                    datasource.id.eq(optRecent.resourceId), optRecent.uid.eq(uid),
                    optRecent.resourceType.eq(OptConstants.OPT_RESOURCE_TYPE.DATASOURCE),
                    optRecent.optType.ne(OptConstants.OPT_TYPE.DELETE)).exists());
        }

        // 3. Visualization query (screen/panel)
        JPAQuery<VisualizationResourcePO> visualizationQuery = queryFactory
                .select(Projections.bean(VisualizationResourcePO.class,
                        visualization.id.as("id"),
                        visualization.id.as("resourceId"),
                        visualization.name.as("name"),
                        ExpressionUtils.as(
                                Expressions.cases()
                                        .when(visualization.mobileLayout.isTrue()).then(1)
                                        .otherwise(0),
                                "extFlag"),
                        visualization.status.as("extFlag1"),
                        ExpressionUtils.as(
                                Expressions.cases()
                                        .when(visualization.type.eq("dataV")).then("screen")
                                        .otherwise("panel"),
                                "type"),
                        visualization.createBy.castToNum(Long.class).as("creator"),
                        visualization.updateBy.castToNum(Long.class).as("lastEditor"),
                        visualization.updateTime.coalesce(0L).as("lastEditTime"),
                        ExpressionUtils.as(store.resourceId.isNotNull(), "favorite")
                ))
                .from(visualization)
                .leftJoin(store).on(visualization.id.eq(store.resourceId).and(store.uid.eq(uid)).and(visualization.type.eq("dashboard").and(store.resourceType.eq(BusiResourceEnum.PANEL.getFlag()))
                        .or(visualization.type.eq("dataV").and(store.resourceType.eq(BusiResourceEnum.SCREEN.getFlag())))))
                .where(visualization.deleteFlag.eq(false).or(visualization.deleteFlag.isNull()))
                .where(visualization.nodeType.eq("leaf"), visualization.pid.ne(-1L),
                        visualization.type.in("dashboard", "dataV"));

        if (StringUtils.isNotBlank(keyword)) {
            visualizationQuery.where(visualization.name.lower().like("%" + keyword.toLowerCase() + "%"));
        }
        if (StringUtils.isNotBlank(type) && !"screen".equals(type) && !"panel".equals(type)) {
            visualizationQuery.where(Expressions.FALSE);
        } else if ("screen".equals(type)) {
            visualizationQuery.where(visualization.type.eq("dataV"));
        } else if ("panel".equals(type)) {
            visualizationQuery.where(visualization.type.ne("dataV"));
        }
        if (!allResources) {
            visualizationQuery.where(JPAExpressions.selectOne().from(optRecent).where(
                    visualization.id.eq(optRecent.resourceId), optRecent.uid.eq(uid),
                    optRecent.resourceType.eq(OptConstants.OPT_RESOURCE_TYPE.VISUALIZATION),
                    optRecent.optType.ne(OptConstants.OPT_TYPE.DELETE)).exists());
        }

        // Catalog registration is required for all identities, including global administrators.
        // The business canvas and its registration must agree on ownership. System administrators
        // still read all registered organizations without explicit grants.
        Long organization = actor.systemAdmin() ? null : actor.organizationId();
        datasetQuery.where(registeredLeaf(dataset.id, BusiResourceEnum.DATASET, null, organization));
        datasourceQuery.where(registeredLeaf(datasource.id, BusiResourceEnum.DATASOURCE, null, organization));
        visualizationQuery.where(visualization.type.eq("dashboard")
                .and(registeredLeaf(visualization.id, BusiResourceEnum.PANEL, visualization.orgId, organization))
                .or(visualization.type.eq("dataV")
                        .and(registeredLeaf(visualization.id, BusiResourceEnum.SCREEN, visualization.orgId, organization))));

        if (explicitGrants) {
            datasetQuery.where(readableIds(dataset.id, permissions.get(BusiResourceEnum.DATASET)));
            datasourceQuery.where(readableIds(datasource.id, permissions.get(BusiResourceEnum.DATASOURCE)));
            visualizationQuery.where(visualization.type.eq("dashboard")
                    .and(readableIds(visualization.id, permissions.get(BusiResourceEnum.PANEL)))
                    .or(visualization.type.eq("dataV")
                            .and(readableIds(visualization.id, permissions.get(BusiResourceEnum.SCREEN)))));
        }

        List<WorkspacePageMerge.Source> sources = new ArrayList<>();
        addWorkspaceSource(sources, datasetQuery, dataset.id, dataset.lastUpdateTime.coalesce(0L), isAsc);
        addWorkspaceSource(sources, datasourceQuery, datasource.id, datasource.updateTime.coalesce(0L), isAsc);
        // The projected type is sorted as panel then screen, so separate the two
        // branches rather than relying on database-specific string collation.
        addWorkspaceSource(sources, visualizationQuery.clone().where(visualization.type.eq("dashboard")),
                visualization.id, visualization.updateTime.coalesce(0L), isAsc);
        addWorkspaceSource(sources, visualizationQuery.clone().where(visualization.type.eq("dataV")),
                visualization.id, visualization.updateTime.coalesce(0L), isAsc);
        var pageable = PageRequest.of(goPage - 1, pageSize);
        var page = WorkspacePageMerge.page(sources, pageable.getOffset(), pageSize, isAsc);
        for (var row : page.rows()) {
            var kind = BusiResourceEnum.valueOf(row.getType().toUpperCase(Locale.ROOT));
            row.setWeight(!explicitGrants ? AuthEnum.AUTH.getWeight()
                    : permissions.get(kind).get(row.getResourceId()).getWeight());
        }
        return new PageImpl<>(page.rows(), pageable, page.total());
    }

    static boolean requiresExplicitWorkspaceGrants(EnterpriseIdentityContext.Identity actor) {
        return !actor.systemAdmin() && !actor.organizationAdmin();
    }

    static BooleanExpression registeredLeaf(NumberExpression<Long> id, BusiResourceEnum kind,
                                            NumberExpression<Long> businessOrganization, Long organization) {
        var registration = new PathBuilder<>(ResourceEntity.class, "workspaceRegistration");
        var owner = registration.getNumber("organizationId", Long.class);
        var predicate = registration.getString("resourceType").eq(kind.name().toLowerCase(Locale.ROOT))
                .and(registration.getNumber("resourceId", Long.class).eq(id))
                .and(registration.getBoolean("leaf").isTrue())
                .and(owner.isNotNull());
        if (businessOrganization != null) predicate = predicate.and(owner.eq(businessOrganization));
        if (organization != null) predicate = predicate.and(owner.eq(organization));
        return JPAExpressions.selectOne().from(registration).where(predicate).exists();
    }

    private static BooleanExpression readableIds(NumberExpression<Long> id, Map<Long, PermissionValVO> permissions) {
        if (permissions == null || permissions.isEmpty()) return Expressions.FALSE;
        var ids = permissions.entrySet().stream()
                .filter(entry -> entry.getValue().getWeight() >= AuthEnum.READ.getWeight())
                .map(Map.Entry::getKey).toList();
        BooleanExpression result = Expressions.FALSE;
        // Bound each IN list for metadata databases with per-list parameter limits.
        for (int offset = 0; offset < ids.size(); offset += 500)
            result = result.or(id.in(ids.subList(offset, Math.min(offset + 500, ids.size()))));
        return result;
    }

    private void addWorkspaceSource(List<WorkspacePageMerge.Source> sources, JPAQuery<VisualizationResourcePO> query,
            NumberExpression<Long> id, NumberExpression<Long> time, boolean asc) {
        Long count = query.clone().select(id.countDistinct()).fetchOne();
        if (count == null || count == 0) return;
        query.distinct().orderBy(asc ? time.asc() : time.desc(), id.asc());
        sources.add(new WorkspacePageMerge.Source(count,
                (offset, size) -> query.clone().offset(offset).limit(size).fetch()));
    }

    public void deleteViewLinkageFieldSnapshot(Long dvId, Long sourceViewId) {
        QSnapshotVisualizationLinkage snapshotVisualizationLinkage = QSnapshotVisualizationLinkage.snapshotVisualizationLinkage;
        QSnapshotVisualizationLinkageField snapshotVisualizationLinkageField = QSnapshotVisualizationLinkageField.snapshotVisualizationLinkageField;

        List<Long> linkageIds = queryFactory.select(snapshotVisualizationLinkage.id)
                .from(snapshotVisualizationLinkage)
                .where(
                        sourceViewId == null
                                ? snapshotVisualizationLinkage.dvId.eq(dvId)
                                : snapshotVisualizationLinkage.dvId.eq(dvId).and(snapshotVisualizationLinkage.sourceViewId.eq(sourceViewId))
                )
                .fetch();
        if (CollectionUtils.isEmpty(linkageIds)) {
            return;
        }
        queryFactory.delete(snapshotVisualizationLinkageField)
                .where(snapshotVisualizationLinkageField.linkageId.in(linkageIds))
                .execute();
    }

    public void deleteViewLinkageSnapshot(Long dvId, Long sourceViewId) {
        QSnapshotVisualizationLinkage snapshotVisualizationLinkage = QSnapshotVisualizationLinkage.snapshotVisualizationLinkage;
        queryFactory.delete(snapshotVisualizationLinkage)
                .where(
                        sourceViewId == null
                                ? snapshotVisualizationLinkage.dvId.eq(dvId)
                                : snapshotVisualizationLinkage.dvId.eq(dvId).and(snapshotVisualizationLinkage.sourceViewId.eq(sourceViewId))
                )
                .execute();
    }

    public void dvSnapshotRecover(Long dvId) {
        visualizationResourceStore.restoreDraft(dvId);
    }

    public boolean publicationContentUnchanged(Long dvId, Boolean mobileLayout) {
        return visualizationResourceStore.publicationContentUnchanged(dvId, mobileLayout);
    }

    public boolean publicationScopeLocal(Long dvId, Boolean mobileLayout) {
        return visualizationResourceStore.publicationScopeLocal(dvId, mobileLayout);
    }

    public Set<Long> dvRestore(Long dvId) {
        return visualizationResourceStore.publishDraft(dvId);
    }

    public List<VisualizationViewTableDTO> getVisualizationViewDetails(Long dvId) {
        QCoreChartView ccv = QCoreChartView.coreChartView;
        QCoreDatasetTableField field = QCoreDatasetTableField.coreDatasetTableField;

        return queryFactory
                .select(Projections.fields(
                        VisualizationViewTableDTO.class,
                        ccv.id,
                        ccv.title,
                        ccv.sceneId,
                        ccv.tableId,
                        ccv.type,
                        ccv.render,
                        Projections.fields(
                                DatasetTableFieldDTO.class,
                                field.id.as("id"),
                                field.originName.as("originName"),
                                field.name.as("name"),
                                field.type.as("type"),
                                field.deType.as("deType")
                        )
                ))
                .from(ccv)
                .leftJoin(field).on(ccv.tableId.eq(field.datasetGroupId))
                .where(ccv.sceneId.eq(dvId)
                        .and(ccv.id.isNotNull())
                        .and(ccv.type.ne("VQuery")))
                .fetch();
    }

    public DataVisualizationVO findDvInfo(Long dvId, String dvType, String resourceTable) {
        if ("snapshot".equals(resourceTable)) {
            return findSnapshotDvInfo(dvId, dvType);
        } else {
            return findNormalDvInfo(dvId, dvType);
        }
    }

    public DataVisualizationVO findNormalDvInfo(Long dvId, String dvType) {
        DataVisualizationInfo entity = dataVisualizationInfoRepository.findDvInfoEntity(dvId, dvType)
                .orElseThrow(() -> new EntityNotFoundException("Data Visualization not found with id: " + dvId));
        DataVisualizationVO vo = new DataVisualizationVO();
        BeanUtils.copyBean(vo, entity);
        return vo;
    }

    public DataVisualizationVO findSnapshotDvInfo(Long dvId, String dvType) {
        SnapshotDataVisualizationInfo entity = snapshotDataVisualizationInfoRepository.findSnapshotDvInfoEntity(dvId, dvType)
                .orElseThrow(() -> new EntityNotFoundException("Snapshot Data Visualization not found with id: " + dvId));
        DataVisualizationVO vo = new DataVisualizationVO();
        BeanUtils.copyBean(vo, entity);
        return vo;
    }
}
