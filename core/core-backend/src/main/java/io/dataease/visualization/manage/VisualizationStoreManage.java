package io.dataease.visualization.manage;

import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.api.visualization.request.VisualizationStoreRequest;
import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.visualization.vo.VisualizationStoreVO;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.QDataVisualizationInfo;
import io.dataease.exception.DEException;
import io.dataease.result.PageResult;
import io.dataease.utils.CommonBeanFactory;
import io.dataease.utils.IDUtils;
import io.dataease.visualization.dao.auto.entity.CoreStore;
import io.dataease.visualization.dao.auto.entity.QCoreStore;
import io.dataease.visualization.dao.auto.mapper.CoreStoreRepository;
import io.dataease.visualization.dao.ext.po.StorePO;
import jakarta.annotation.Resource;
import jakarta.persistence.criteria.Predicate;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Component
public class VisualizationStoreManage {
    @Resource
    private JPAQueryFactory queryFactory;
    @Resource
    private CoreStoreRepository coreStoreRepository;
    @Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard guard;
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService authorization;


    @Resource
    private io.dataease.enterprise.security.DataPolicyRevision policyRevision;
    @Resource
    private io.dataease.enterprise.security.EnterpriseAccessService access;

    @Transactional
    public void execute(VisualizationStoreRequest request) {
        if (request == null || request.getId() == null)
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor();
        policyRevision.lockCurrent();
        access.requireFreshActor(actor);
        Long resourceId = request.getId();
        var resource = guard.canvas(resourceId, io.dataease.constant.AuthEnum.READ);
        if (!guard.type(resource).name().equalsIgnoreCase(request.getType()))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        Long uid = actor.userId();
        if (favorited(resourceId)) {
            Specification<CoreStore> spec = (root, query, cb) -> {
                List<Predicate> predicates = new ArrayList<>();
                predicates.add(cb.equal(root.get("uid"), uid));
                predicates.add(cb.equal(root.get("resourceId"), resourceId));
                return cb.and(predicates.toArray(new Predicate[0]));
            };
            coreStoreRepository.delete(spec);
            return;
        }
        String type = request.getType();
        BusiResourceEnum busiResourceEnum = BusiResourceEnum.valueOf(type.toUpperCase());
        if (ObjectUtils.isEmpty(busiResourceEnum)) {
            DEException.throwException("type is invalid");
        }
        CoreStore coreStore = new CoreStore();
        coreStore.setId(IDUtils.snowID());
        coreStore.setTime(System.currentTimeMillis());
        coreStore.setUid(uid);
        coreStore.setResourceId(resourceId);
        coreStore.setResourceType(busiResourceEnum.getFlag());
        coreStoreRepository.saveAndFlush(coreStore);
    }

    public Boolean favorited(Long resourceId) {
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor();
        guard.canvas(resourceId, io.dataease.constant.AuthEnum.READ);
        Specification<CoreStore> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("uid"), actor.userId()));
            predicates.add(cb.equal(root.get("resourceId"), resourceId));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return coreStoreRepository.exists(spec);
    }

    /**
     * 按资源 ID 集合删除收藏记录（用于组织删除级联清理）
     */
    @Transactional
    public void deleteByResourceIds(Collection<Long> resourceIds) {
        if (CollectionUtils.isEmpty(resourceIds)) return;
        Specification<CoreStore> spec = (root, query, cb) -> root.get("resourceId").in(resourceIds);
        coreStoreRepository.delete(spec);
    }

    public PageResult<VisualizationStoreVO> query(int pageNum, int pageSize, VisualizationWorkbranchQueryRequest request) {
        Page<StorePO> storePOIPage = proxy().queryStorePage(pageNum, pageSize, request);
        if (ObjectUtils.isEmpty(storePOIPage)) return new PageResult<>();
        List<VisualizationStoreVO> vos = proxy().formatResult(storePOIPage.getContent());

        Pageable pageable = PageRequest.of(pageNum - 1, pageSize);
        return new PageResult<>(vos, storePOIPage.getTotalElements(), pageable);
    }

    public VisualizationStoreManage proxy() {
        return CommonBeanFactory.getBean(this.getClass());
    }

    public List<VisualizationStoreVO> formatResult(List<StorePO> pos) {
        if (CollectionUtils.isEmpty(pos)) return new ArrayList<>();
        return pos.stream().map(po ->
                new VisualizationStoreVO(
                        po.getStoreId(), po.getResourceId(), po.getName(),
                        po.getType(), po.getCreator(), ObjectUtils.isEmpty(po.getEditor()) ? null : po.getEditor(),
                        po.getEditTime(), 9, po.getExtFlag(), po.getExtFlag1())).toList();
    }

    public Page<StorePO> queryStorePage(int goPage, int pageSize, VisualizationWorkbranchQueryRequest request) {
        Long uid = io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor().userId();

        QCoreStore coreStore = QCoreStore.coreStore;
        QDataVisualizationInfo dataVisualizationInfo = QDataVisualizationInfo.dataVisualizationInfo;
        JPAQuery<StorePO> query = queryFactory.select(Projections.fields(StorePO.class,
                        coreStore.id.as("storeId"),
                        dataVisualizationInfo.id.as("resourceId"),
                        dataVisualizationInfo.type,
                        dataVisualizationInfo.createBy.as("creator"),
                        dataVisualizationInfo.updateBy.as("editor"),
                        dataVisualizationInfo.updateTime.as("editTime"),
                        dataVisualizationInfo.name,
                        dataVisualizationInfo.status.as("extFlag1"),
                        new CaseBuilder().when(dataVisualizationInfo.mobileLayout.isTrue()).then(1).otherwise(0).as("extFlag")))
                .from(coreStore)
                .innerJoin(dataVisualizationInfo).on(coreStore.resourceId.eq(dataVisualizationInfo.id))
                .where(coreStore.uid.eq(uid))
                .where(coreStore.resourceId.isNotNull())
                .orderBy(request.isAsc() ? dataVisualizationInfo.updateTime.asc() : dataVisualizationInfo.updateTime.desc());


        if (StringUtils.isNotBlank(request.getType())) {
            BusiResourceEnum busiResourceEnum = BusiResourceEnum.valueOf(request.getType().toUpperCase());
            if (ObjectUtils.isEmpty(busiResourceEnum)) {
                DEException.throwException("type is invalid");
            }
            query.where(coreStore.resourceType.eq(busiResourceEnum.getFlag()));
        }
        if (StringUtils.isNotBlank(request.getKeyword())) {
            query.where(dataVisualizationInfo.name.lower().likeIgnoreCase("%" + request.getKeyword().toUpperCase() + "%"));
        }

        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor();
        query.where(dataVisualizationInfo.deleteFlag.isFalse().or(dataVisualizationInfo.deleteFlag.isNull()))
                .where(dataVisualizationInfo.pid.ne(-1L));
        if (!actor.systemAdmin()) {
            var panels = authorization.currentCatalogPermissions(BusiResourceEnum.PANEL).entrySet().stream()
                    .filter(e -> e.getValue().getWeight() >= io.dataease.constant.AuthEnum.READ.getWeight())
                    .map(java.util.Map.Entry::getKey).toList();
            var screens = authorization.currentCatalogPermissions(BusiResourceEnum.SCREEN).entrySet().stream()
                    .filter(e -> e.getValue().getWeight() >= io.dataease.constant.AuthEnum.READ.getWeight())
                    .map(java.util.Map.Entry::getKey).toList();
            var allowed = dataVisualizationInfo.type.eq("dashboard").and(dataVisualizationInfo.id.in(panels))
                    .or(dataVisualizationInfo.type.eq("dataV").and(dataVisualizationInfo.id.in(screens)));
            query.where(allowed);
        }

        Pageable pageable = PageRequest.of(goPage - 1, pageSize);
        long total = query.fetchCount();
        return new PageImpl<>(query.offset(pageable.getOffset()).limit(pageable.getPageSize()).fetch(), pageable, total);

    }
}
