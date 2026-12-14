package io.dataease.visualization.manage;

import com.querydsl.core.types.EntityPath;
import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.SimpleExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.constant.CommonConstants;
import io.dataease.dao.auto.entity.CoreChartView;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.dao.auto.entity.QCoreChartView;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.utils.BeanUtils;
import io.dataease.visualization.dao.auto.entity.*;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.visualization.dao.auto.mapper.SnapshotDataVisualizationInfoRepository;
import io.dataease.visualization.utils.VisualizationUtils;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.HashMap;
import java.util.Map;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.function.Supplier;

@Component
class VisualizationResourceStore {

    private static final QCoreChartView CHART = QCoreChartView.coreChartView;
    private static final QSnapshotCoreChartView DRAFT_CHART = QSnapshotCoreChartView.snapshotCoreChartView;
    private static final Relation<CoreChartView, SnapshotCoreChartView> CHARTS = new Relation<>(
            new ResourceTable<>(CHART, CHART.sceneId::eq, CoreChartView::new),
            new ResourceTable<>(DRAFT_CHART, DRAFT_CHART.sceneId::eq, SnapshotCoreChartView::new));

    // 关联表清单按父表到子表排列。按同一份归属规则装载与清理，清理顺序与写入相反。
    private static final List<Relation<?, ?>> RELATIONS = relatedTables();

    @Resource
    private JPAQueryFactory queryFactory;

    @Resource
    private ChartViewManege chartViewManege;

    @Resource
    private DataVisualizationInfoRepository dataVisualizationInfoRepository;

    @Resource
    private SnapshotDataVisualizationInfoRepository snapshotDataVisualizationInfoRepository;

    @PersistenceContext
    private EntityManager entityManager;

    private static final ObjectMapper PUBLICATION_COMPARE = new ObjectMapper();

    // A repeat publication is not a permission change only when the entire
    // data-bearing snapshot (including chart and association rows) is unchanged.
    // Never infer equivalence merely from chart IDs or dataset IDs.
    boolean publicationContentUnchanged(Long resourceId, Boolean mobileLayout) {
        DataVisualizationInfo published = requireResource(resourceId);
        SnapshotDataVisualizationInfo draft = entityManager.find(SnapshotDataVisualizationInfo.class, resourceId);
        if (!samePublishedCanvas(published, draft, mobileLayout)) return false;
        return samePublicationRows(resourceId, draft);
    }

    // A published private native chart can change its data query without
    // changing the canvas ACL or another report. Keep structural/material/share
    // dependencies exact; unknown chart fields still fall back to broad invalidation.
    boolean publicationScopeLocal(Long resourceId, Boolean mobileLayout) {
        DataVisualizationInfo published = requireResource(resourceId);
        SnapshotDataVisualizationInfo draft = entityManager.find(SnapshotDataVisualizationInfo.class, resourceId);
        if (draft == null || !samePublicationIdentity(published, draft)
                || !sameSafeComponents(published.getComponentData(), draft.getComponentData())
                || !sameSafeCanvasStyle(published.getCanvasStyleData(), draft.getCanvasStyleData())) return false;
        Set<Long> canvasViewIds = VisualizationUtils.canvasViewIds(draft.getComponentData());
        var charts = loadTransfer(resourceId, CHARTS.draft(), CHARTS.published(), DRAFT_CHART.id.in(canvasViewIds));
        if (!sameScopedChartRows(readRows(resourceId, charts.target()), charts.rows())) return false;
        return samePublicationAssociations(resourceId);
    }

    private boolean samePublicationRows(Long resourceId, SnapshotDataVisualizationInfo draft) {
        Set<Long> canvasViewIds = VisualizationUtils.canvasViewIds(draft.getComponentData());
        var charts = loadTransfer(resourceId, CHARTS.draft(), CHARTS.published(), DRAFT_CHART.id.in(canvasViewIds));
        if (!sameRows(readRows(resourceId, charts.target()), charts.rows(), true)) return false;
        return samePublicationAssociations(resourceId);
    }

    private boolean samePublicationAssociations(Long resourceId) {
        for (Relation<?, ?> relation : RELATIONS) {
            var transfer = loadTransfer(resourceId, relation, false);
            if (!sameRows(readRows(resourceId, transfer.target()), transfer.rows(), false)) return false;
        }
        return true;
    }

    private List<?> readRows(long resourceId, ResourceTable<?> table) {
        return queryFactory.selectFrom(table.entity()).where(table.scope().apply(resourceId)).fetch();
    }

    static boolean samePublishedCanvas(DataVisualizationInfo published, SnapshotDataVisualizationInfo draft, Boolean mobileLayout) {
        return samePublicationBoundary(published, draft)
                && Objects.equals(published.getCanvasStyleData(), draft.getCanvasStyleData())
                && Objects.equals(published.getMobileLayout(), mobileLayout != null ? mobileLayout : draft.getMobileLayout());
    }

    private static boolean samePublicationBoundary(DataVisualizationInfo published, SnapshotDataVisualizationInfo draft) {
        return samePublicationIdentity(published, draft)
                && Objects.equals(published.getComponentData(), draft.getComponentData());
    }

    private static boolean samePublicationIdentity(DataVisualizationInfo published, SnapshotDataVisualizationInfo draft) {
        if (published == null || draft == null || Boolean.TRUE.equals(published.getDeleteFlag())
                || Boolean.TRUE.equals(draft.getDeleteFlag()) || !Objects.equals(published.getId(), draft.getId())
                || !Objects.equals(published.getOrgId(), draft.getOrgId())
                || !Objects.equals(published.getPid(), draft.getPid())
                || !Objects.equals(published.getType(), draft.getType())
                || !Objects.equals(published.getNodeType(), draft.getNodeType())
                || !Objects.equals(published.getCreateBy(), draft.getCreateBy())
                || !Objects.equals(published.getName(), draft.getName())
                || !(Objects.equals(published.getStatus(), CommonConstants.DV_STATUS.PUBLISHED)
                    || Objects.equals(published.getStatus(), CommonConstants.DV_STATUS.SAVED_UNPUBLISHED))) return false;
        return StringUtils.isNotBlank(draft.getComponentData())
                && Objects.equals(published.getSelfWatermarkStatus(), draft.getSelfWatermarkStatus())
                && Objects.equals(published.getCheckVersion(), draft.getCheckVersion());
    }

    // Permit only existing numeric geometry on top-level components; never
    // strip IDs, visibility, filters, data sources, material refs or nested groups.
    static boolean sameSafeComponents(String before, String after) {
        if (Objects.equals(before, after)) return true;
        try {
            JsonNode a = PUBLICATION_COMPARE.readTree(before), b = PUBLICATION_COMPARE.readTree(after);
            if (!a.isArray() || !b.isArray() || a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!(a.get(i) instanceof ObjectNode left) || !(b.get(i) instanceof ObjectNode right)) return false;
                if (left.get("style") instanceof ObjectNode ls && right.get("style") instanceof ObjectNode rs) {
                    if (!stripNumericGeometry(ls, rs, List.of("top", "left", "width", "height"))) return false;
                }
            }
            return a.equals(b);
        } catch (Exception invalid) {
            return false;
        }
    }

    private static boolean stripNumericGeometry(ObjectNode left, ObjectNode right, List<String> keys) {
        for (String key : keys) {
            JsonNode x = left.get(key), y = right.get(key);
            if (!Objects.equals(x, y) && (x == null || y == null || !x.isNumber() || !y.isNumber())) return false;
            left.remove(key);
            right.remove(key);
        }
        return true;
    }

    static boolean sameSafeCanvasStyle(String before, String after) {
        if (Objects.equals(before, after)) return true;
        try {
            JsonNode a = PUBLICATION_COMPARE.readTree(before);
            JsonNode b = PUBLICATION_COMPARE.readTree(after);
            if (!(a instanceof ObjectNode left) || !(b instanceof ObjectNode right)) return false;
            // Opening a legacy report fills missing rendering defaults. The
            // first save must not be confused with a change of data access.
            // Preserve unknown keys and explicit non-default values.
            PublicationStyleCompatibility.normalize(left);
            PublicationStyleCompatibility.normalize(right);
            return stripNumericGeometry(left, right, List.of("width", "height", "scale", "scaleWidth", "scaleHeight",
                    "tScale", "tScaleWidth", "tScaleHeight")) && left.equals(right);
        } catch (Exception invalid) {
            return false;
        }
    }

    static boolean sameScopedChartRows(List<?> published, List<?> next) {
        if (sameRows(published, next, true)) return true;
        if (published.size() != next.size()) return false;
        Map<Long, CoreChartView> originals = new HashMap<>();
        for (Object row : published) {
            if (!(row instanceof CoreChartView chart) || chart.getId() == null
                    || originals.put(chart.getId(), chart) != null) return false;
        }
        for (Object row : next) {
            if (!(row instanceof CoreChartView chart) || chart.getId() == null) return false;
            CoreChartView previous = originals.remove(chart.getId());
            if (previous == null) return false;
            if (sameRows(List.of(previous), List.of(chart), true)) continue;
            // Existing private dataset charts only. Do not broaden sharing of
            // template data, plugin content, map resources or copied chart IDs.
            if (!nativePrivateDataset(previous) || !nativePrivateDataset(chart)) return false;
            ObjectNode a = PUBLICATION_COMPARE.valueToTree(previous);
            ObjectNode b = PUBLICATION_COMPARE.valueToTree(chart);
            List<String> local = List.of("updateTime", "title", "tableId", "resultCount", "resultMode",
                    "xAxis", "xAxisExt", "yAxis", "yAxisExt", "extStack", "extBubble",
                    "extLabel", "extTooltip", "customFilter", "drillFields", "viewFields",
                    "sortPriority", "extColor", "aggregate", "refreshViewEnable", "refreshUnit", "refreshTime");
            a.remove(local);
            b.remove(local);
            if (!a.equals(b)) return false;
        }
        return originals.isEmpty();
    }

    private static boolean nativePrivateDataset(CoreChartView chart) {
        return chart.getSceneId() != null && chart.getSceneId() > 0
                && chart.getTableId() != null && chart.getTableId() > 0
                && "private".equalsIgnoreCase(chart.getChartType())
                && "dataset".equalsIgnoreCase(chart.getDataFrom())
                && !Boolean.TRUE.equals(chart.getIsPlugin())
                && chart.getCopyFrom() == null && chart.getCopyId() == null;
    }

    static boolean sameRows(List<?> published, List<?> next, boolean chartRows) {
        if (published.size() != next.size()) return false;
        return rowCounts(published, chartRows).equals(rowCounts(next, chartRows));
    }

    private static Map<JsonNode, Integer> rowCounts(List<?> rows, boolean chartRows) {
        Map<JsonNode, Integer> counts = new HashMap<>();
        for (Object row : rows) {
            JsonNode node = PUBLICATION_COMPARE.valueToTree(row);
            if (chartRows && node instanceof ObjectNode object) object.remove("updateTime");
            counts.merge(node, 1, Integer::sum);
        }
        return counts;
    }

    Set<Long> publishDraft(Long resourceId) {
        requireResource(resourceId);
        SnapshotDataVisualizationInfo draft = entityManager.find(SnapshotDataVisualizationInfo.class, resourceId);
        if (draft == null || Boolean.TRUE.equals(draft.getDeleteFlag())) {
            throw DEException.of(ErrorCategory.NOT_FOUND, "i18n_resource_not_exists");
        }
        if (StringUtils.isBlank(draft.getComponentData())) {
            throw DEException.of(ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        }

        Set<Long> activeChartIds = VisualizationUtils.activeChartIds(draft.getComponentData());
        // Filter presentation records belong to the canvas snapshot too, but
        // must not be treated as data-bearing charts by callers.
        replaceRelations(resourceId, false, VisualizationUtils.canvasViewIds(draft.getComponentData()));

        // 保留主表行及资源身份，原地替换版本化字段，显式同步可空值。
        DataVisualizationInfo published = requireResource(resourceId);
        published.setCanvasStyleData(draft.getCanvasStyleData());
        published.setComponentData(draft.getComponentData());
        published.setMobileLayout(draft.getMobileLayout());
        published.setSelfWatermarkStatus(draft.getSelfWatermarkStatus());
        published.setCheckVersion(draft.getCheckVersion());
        dataVisualizationInfoRepository.saveAndFlush(published);
        chartViewManege.restoreThreshold(resourceId, CommonConstants.RESOURCE_TABLE.CORE);
        return activeChartIds;
    }

    void restoreDraft(Long resourceId) {
        DataVisualizationInfo published = requireResource(resourceId);
        replaceRelations(resourceId, true, VisualizationUtils.canvasViewIds(published.getComponentData()));

        SnapshotDataVisualizationInfo draft = entityManager.find(SnapshotDataVisualizationInfo.class, resourceId);
        if (draft == null) {
            draft = new SnapshotDataVisualizationInfo();
        }
        BeanUtils.copyBean(draft, published);
        snapshotDataVisualizationInfoRepository.saveAndFlush(draft);
        chartViewManege.restoreThreshold(resourceId, CommonConstants.RESOURCE_TABLE.SNAPSHOT);
    }

    private DataVisualizationInfo requireResource(Long resourceId) {
        DataVisualizationInfo resource = entityManager.find(DataVisualizationInfo.class, resourceId);
        if (resource == null || Boolean.TRUE.equals(resource.getDeleteFlag())) {
            throw DEException.of(ErrorCategory.NOT_FOUND, "i18n_resource_not_exists");
        }
        return resource;
    }

    void deleteRelations(long resourceId) {
        entityManager.flush();
        for (Relation<?, ?> relation : RELATIONS.reversed()) {
            for (ResourceTable<?> table : List.of(relation.published(), relation.draft())) {
                queryFactory.delete(table.entity()).where(table.scope().apply(resourceId)).execute();
            }
        }
        var incoming = QVisualizationLinkJumpInfo.visualizationLinkJumpInfo;
        var incomingDraft = QSnapshotVisualizationLinkJumpInfo.snapshotVisualizationLinkJumpInfo;
        var target = QVisualizationLinkJumpTargetViewInfo.visualizationLinkJumpTargetViewInfo;
        var targetDraft = QSnapshotVisualizationLinkJumpTargetViewInfo.snapshotVisualizationLinkJumpTargetViewInfo;
        queryFactory.delete(target).where(target.linkJumpInfoId.in(JPAExpressions.select(incoming.id)
                .from(incoming).where(incoming.targetDvId.eq(resourceId), incoming.linkType.eq("inner")))).execute();
        queryFactory.delete(targetDraft).where(targetDraft.linkJumpInfoId.in(JPAExpressions.select(incomingDraft.id)
                .from(incomingDraft).where(incomingDraft.targetDvId.eq(resourceId), incomingDraft.linkType.eq("inner")))).execute();
        queryFactory.delete(incoming).where(incoming.targetDvId.eq(resourceId), incoming.linkType.eq("inner")).execute();
        queryFactory.delete(incomingDraft).where(incomingDraft.targetDvId.eq(resourceId), incomingDraft.linkType.eq("inner")).execute();
        chartViewManege.removeThreshold(resourceId, CommonConstants.RESOURCE_TABLE.CORE);
        chartViewManege.removeThreshold(resourceId, CommonConstants.RESOURCE_TABLE.SNAPSHOT);
    }

    private void replaceRelations(long resourceId, boolean toDraft, Set<Long> chartIds) {
        List<Transfer> transfers = new ArrayList<>();
        transfers.add(toDraft
                ? loadTransfer(resourceId, CHARTS.published(), CHARTS.draft(), CHART.id.in(chartIds))
                : loadTransfer(resourceId, CHARTS.draft(), CHARTS.published(), DRAFT_CHART.id.in(chartIds)));
        for (Relation<?, ?> relation : RELATIONS) {
            transfers.add(loadTransfer(resourceId, relation, toDraft));
        }

        entityManager.flush();
        for (Transfer transfer : transfers.reversed()) {
            ResourceTable<?> target = transfer.target();
            queryFactory.delete(target.entity()).where(target.scope().apply(resourceId)).execute();
        }
        String targetTable = toDraft ? CommonConstants.RESOURCE_TABLE.SNAPSHOT : CommonConstants.RESOURCE_TABLE.CORE;
        chartViewManege.removeThreshold(resourceId, targetTable);

        // 批量删除后清理持久化上下文，允许同一事务按原 ID 重建。
        entityManager.flush();
        entityManager.clear();
        for (Transfer transfer : transfers) {
            transfer.rows().forEach(entityManager::persist);
        }
    }

    private Transfer loadTransfer(long resourceId, Relation<?, ?> relation, boolean toDraft) {
        return toDraft
                ? loadTransfer(resourceId, relation.published(), relation.draft(), null)
                : loadTransfer(resourceId, relation.draft(), relation.published(), null);
    }

    private <S, T> Transfer loadTransfer(long resourceId, ResourceTable<S> source, ResourceTable<T> target,
                                         Predicate filter) {
        List<T> rows = queryFactory.selectFrom(source.entity()).where(source.scope().apply(resourceId), filter)
                .fetch().stream()
                .map(row -> BeanUtils.copyBean(target.newRow().get(), row))
                .toList();
        return new Transfer(target, rows);
    }

    private static List<Relation<?, ?>> relatedTables() {
        QVisualizationLinkage linkage = QVisualizationLinkage.visualizationLinkage;
        QSnapshotVisualizationLinkage draftLinkage = QSnapshotVisualizationLinkage.snapshotVisualizationLinkage;
        Relation<VisualizationLinkage, SnapshotVisualizationLinkage> linkages = new Relation<>(
                new ResourceTable<>(linkage, linkage.dvId::eq, VisualizationLinkage::new),
                new ResourceTable<>(draftLinkage, draftLinkage.dvId::eq, SnapshotVisualizationLinkage::new));

        QVisualizationLinkageField linkageField = QVisualizationLinkageField.visualizationLinkageField;
        QSnapshotVisualizationLinkageField draftLinkageField = QSnapshotVisualizationLinkageField.snapshotVisualizationLinkageField;
        Relation<VisualizationLinkageField, SnapshotVisualizationLinkageField> linkageFields = new Relation<>(
                new ResourceTable<>(linkageField, childScope(linkageField.linkageId, linkage.id, linkages.published()),
                        VisualizationLinkageField::new),
                new ResourceTable<>(draftLinkageField, childScope(draftLinkageField.linkageId, draftLinkage.id, linkages.draft()),
                        SnapshotVisualizationLinkageField::new));

        QVisualizationLinkJump jump = QVisualizationLinkJump.visualizationLinkJump;
        QSnapshotVisualizationLinkJump draftJump = QSnapshotVisualizationLinkJump.snapshotVisualizationLinkJump;
        Relation<VisualizationLinkJump, SnapshotVisualizationLinkJump> jumps = new Relation<>(
                new ResourceTable<>(jump, jump.sourceDvId::eq, VisualizationLinkJump::new),
                new ResourceTable<>(draftJump, draftJump.sourceDvId::eq, SnapshotVisualizationLinkJump::new));

        QVisualizationLinkJumpInfo jumpInfo = QVisualizationLinkJumpInfo.visualizationLinkJumpInfo;
        QSnapshotVisualizationLinkJumpInfo draftJumpInfo = QSnapshotVisualizationLinkJumpInfo.snapshotVisualizationLinkJumpInfo;
        Relation<VisualizationLinkJumpInfo, SnapshotVisualizationLinkJumpInfo> jumpInfos = new Relation<>(
                new ResourceTable<>(jumpInfo, childScope(jumpInfo.linkJumpId, jump.id, jumps.published()), VisualizationLinkJumpInfo::new),
                new ResourceTable<>(draftJumpInfo, childScope(draftJumpInfo.linkJumpId, draftJump.id, jumps.draft()),
                        SnapshotVisualizationLinkJumpInfo::new));

        QVisualizationLinkJumpTargetViewInfo jumpTarget = QVisualizationLinkJumpTargetViewInfo.visualizationLinkJumpTargetViewInfo;
        QSnapshotVisualizationLinkJumpTargetViewInfo draftJumpTarget = QSnapshotVisualizationLinkJumpTargetViewInfo.snapshotVisualizationLinkJumpTargetViewInfo;
        Relation<VisualizationLinkJumpTargetViewInfo, SnapshotVisualizationLinkJumpTargetViewInfo> jumpTargets = new Relation<>(
                new ResourceTable<>(jumpTarget, childScope(jumpTarget.linkJumpInfoId, jumpInfo.id, jumpInfos.published()),
                        VisualizationLinkJumpTargetViewInfo::new),
                new ResourceTable<>(draftJumpTarget, childScope(draftJumpTarget.linkJumpInfoId, draftJumpInfo.id, jumpInfos.draft()),
                        SnapshotVisualizationLinkJumpTargetViewInfo::new));

        QVisualizationOuterParams param = QVisualizationOuterParams.visualizationOuterParams;
        QSnapshotVisualizationOuterParams draftParam = QSnapshotVisualizationOuterParams.snapshotVisualizationOuterParams;
        Relation<VisualizationOuterParams, SnapshotVisualizationOuterParams> outerParams = new Relation<>(
                new ResourceTable<>(param, id -> param.visualizationId.eq(Long.toString(id)), VisualizationOuterParams::new),
                new ResourceTable<>(draftParam, id -> draftParam.visualizationId.eq(Long.toString(id)), SnapshotVisualizationOuterParams::new));

        QVisualizationOuterParamsInfo paramInfo = QVisualizationOuterParamsInfo.visualizationOuterParamsInfo;
        QSnapshotVisualizationOuterParamsInfo draftParamInfo = QSnapshotVisualizationOuterParamsInfo.snapshotVisualizationOuterParamsInfo;
        Relation<VisualizationOuterParamsInfo, SnapshotVisualizationOuterParamsInfo> outerParamInfos = new Relation<>(
                new ResourceTable<>(paramInfo, childScope(paramInfo.paramsId, param.paramsId, outerParams.published()),
                        VisualizationOuterParamsInfo::new),
                new ResourceTable<>(draftParamInfo, childScope(draftParamInfo.paramsId, draftParam.paramsId, outerParams.draft()),
                        SnapshotVisualizationOuterParamsInfo::new));

        QVisualizationOuterParamsTargetViewInfo paramTarget = QVisualizationOuterParamsTargetViewInfo.visualizationOuterParamsTargetViewInfo;
        QSnapshotVisualizationOuterParamsTargetViewInfo draftParamTarget = QSnapshotVisualizationOuterParamsTargetViewInfo.snapshotVisualizationOuterParamsTargetViewInfo;
        Relation<VisualizationOuterParamsTargetViewInfo, SnapshotVisualizationOuterParamsTargetViewInfo> outerParamTargets = new Relation<>(
                new ResourceTable<>(paramTarget, childScope(paramTarget.paramsInfoId, paramInfo.paramsInfoId, outerParamInfos.published()),
                        VisualizationOuterParamsTargetViewInfo::new),
                new ResourceTable<>(draftParamTarget, childScope(draftParamTarget.paramsInfoId, draftParamInfo.paramsInfoId, outerParamInfos.draft()),
                        SnapshotVisualizationOuterParamsTargetViewInfo::new));

        return List.of(linkages, linkageFields, jumps, jumpInfos, jumpTargets, outerParams, outerParamInfos, outerParamTargets);
    }

    private static <K> LongFunction<Predicate> childScope(SimpleExpression<K> foreignKey, SimpleExpression<K> parentId,
                                                         ResourceTable<?> parent) {
        return resourceId -> foreignKey.in(JPAExpressions.select(parentId).from(parent.entity()).where(parent.scope().apply(resourceId)));
    }

    private record ResourceTable<T>(EntityPath<T> entity, LongFunction<Predicate> scope, Supplier<T> newRow) {
    }

    private record Relation<P, D>(ResourceTable<P> published, ResourceTable<D> draft) {
    }

    private record Transfer(ResourceTable<?> target, List<?> rows) {
    }
}
