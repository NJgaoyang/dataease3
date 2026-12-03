package io.dataease.enterprise.security;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.chart.dao.auto.mapper.CoreChartViewRepository;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository;
import io.dataease.visualization.utils.VisualizationUtils;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** Checks stored resource identities, never a client-supplied business flag. */
@Component
public class VisualizationResourceGuard {
    private final DataVisualizationInfoRepository canvases;
    private final CoreChartViewRepository charts;
    private final SnapshotCoreChartViewRepository drafts;
    private final ResourceAuthorizationService authorization;

    public VisualizationResourceGuard(DataVisualizationInfoRepository canvases, CoreChartViewRepository charts,
            SnapshotCoreChartViewRepository drafts, ResourceAuthorizationService authorization) {
        this.canvases = canvases; this.charts = charts; this.drafts = drafts; this.authorization = authorization;
    }

    public DataVisualizationInfo canvas(Long id, AuthEnum permission) {
        if (id == null || id <= 0) throw denied();
        DataVisualizationInfo resource = canvases.findById(id).filter(r -> !Boolean.TRUE.equals(r.getDeleteFlag())).orElseThrow(VisualizationResourceGuard::denied);
        BusiResourceEnum type = type(resource);
        var link = V3UserUtil.getLink();
        if (link != null) {
            if (permission != AuthEnum.READ || !Objects.equals(link.resourceId(), id)
                    || resource.getStatus() == null || resource.getStatus() == 0
                    || !authorization.checkFor(link.creator(), link.orgId(), new BusiPerCheckDTO(id, type, permission))) throw denied();
        } else {
            var actor = EnterpriseIdentityContext.require();
            if (Objects.equals(resource.getPid(), -1L)) {
                if (!Objects.equals(resource.getCreateBy(), String.valueOf(actor.userId()))
                        || !Objects.equals(resource.getOrgId(), actor.organizationId())) throw denied();
            } else {
                authorization.require(new BusiPerCheckDTO(id, type, permission));
            }
        }
        return resource;
    }

    public BusiResourceEnum type(DataVisualizationInfo resource) {
        if ("dashboard".equals(resource.getType())) return BusiResourceEnum.PANEL;
        if ("dataV".equals(resource.getType())) return BusiResourceEnum.SCREEN;
        throw denied();
    }

    public record ChartIdentity(Long sceneId, Long tableId) { }

    public ChartIdentity chart(Long id, String resourceTable, AuthEnum permission) {
        if (id == null || id <= 0) throw denied();
        if ("snapshot".equalsIgnoreCase(resourceTable)) {
            if (V3UserUtil.getLink() != null) throw denied();
            var chart = drafts.findById(id).orElseThrow(VisualizationResourceGuard::denied);
            canvas(chart.getSceneId(), AuthEnum.MANAGE);
            return new ChartIdentity(chart.getSceneId(), chart.getTableId());
        }
        if (!"core".equalsIgnoreCase(resourceTable)) throw denied();
        var chart = charts.findById(id).orElseThrow(VisualizationResourceGuard::denied);
        var resource = canvas(chart.getSceneId(), permission);
        if (V3UserUtil.getLink() != null && !VisualizationUtils.canvasViewIds(resource.getComponentData()).contains(id)) throw denied();
        return new ChartIdentity(chart.getSceneId(), chart.getTableId());
    }

    public ChartIdentity editableChart(Long id) {
        if (V3UserUtil.getLink() != null || id == null || id <= 0) throw denied();
        return drafts.existsById(id) ? chart(id, "snapshot", AuthEnum.MANAGE) : chart(id, "core", AuthEnum.MANAGE);
    }

    public void dataset(Long id, AuthEnum permission) {
        if (id == null || id <= 0) throw denied();
        var link = V3UserUtil.getLink();
        if (link == null) {
            authorization.require(new BusiPerCheckDTO(id, BusiResourceEnum.DATASET, permission));
            return;
        }
        if (permission != AuthEnum.READ) throw denied();
        var resource = canvas(link.resourceId(), AuthEnum.READ);
        var chartIds = VisualizationUtils.canvasViewIds(resource.getComponentData());
        if (charts.findBySceneId(link.resourceId()).stream().noneMatch(c -> chartIds.contains(c.getId()) && Objects.equals(c.getTableId(), id))
                || !authorization.checkFor(link.creator(), link.orgId(), new BusiPerCheckDTO(id, BusiResourceEnum.DATASET, permission))) throw denied();
    }

    /**
     * The original field-list API sends a chart ID and dataset ID, often without a scene ID.
     * Resolve an existing chart's scene from storage; never trust a mismatched supplied ID.
     * An unsaved chart may browse dataset fields, but must not read orphaned chart fields.
     */
    public Long authorizeFieldLookup(Long id, Long sceneId, Long tableId) {
        dataset(tableId, AuthEnum.READ);
        if (V3UserUtil.getLink() != null) {
            ChartIdentity stored = chart(id, "core", AuthEnum.READ);
            if ((sceneId != null && !Objects.equals(stored.sceneId(), sceneId))
                    || !Objects.equals(stored.tableId(), tableId)) throw denied();
            return id;
        }
        if (id == null || id <= 0) {
            if (sceneId != null && sceneId > 0) canvas(sceneId, AuthEnum.READ);
            return null;
        }
        var core = charts.findById(id);
        var draft = drafts.findById(id);
        if (core.isEmpty() && draft.isEmpty()) {
            if (sceneId != null && sceneId > 0) canvas(sceneId, AuthEnum.MANAGE);
            return null;
        }
        Long storedScene = core.isPresent() ? core.get().getSceneId() : draft.get().getSceneId();
        Long storedTable = core.isPresent() ? core.get().getTableId() : draft.get().getTableId();
        if ((sceneId != null && !Objects.equals(storedScene, sceneId))
                || (draft.isPresent() && !Objects.equals(draft.get().getSceneId(), storedScene))) throw denied();
        canvas(storedScene, core.isEmpty() || !Objects.equals(storedTable, tableId)
                ? AuthEnum.MANAGE : AuthEnum.READ);
        return id;
    }

    public void checkChartInput(Long id, Long sceneId, Long tableId, boolean write) {
        var link = V3UserUtil.getLink();
        if (link != null) {
            if (write) throw denied();
            ChartIdentity stored = chart(id, "core", AuthEnum.READ);
            if (!Objects.equals(stored.sceneId(), sceneId) || !Objects.equals(stored.tableId(), tableId)) throw denied();
        } else {
            if (sceneId != null && sceneId > 0) canvas(sceneId, write ? AuthEnum.MANAGE : AuthEnum.READ);
            if (id != null && id > 0) {
                var draft = drafts.findById(id);
                var core = charts.findById(id);
                if (draft.isPresent() || core.isPresent()) {
                    Long storedScene = core.isPresent() ? core.get().getSceneId() : draft.get().getSceneId();
                    Long storedTable = core.isPresent() ? core.get().getTableId() : draft.get().getTableId();
                    if (!Objects.equals(storedScene, sceneId)) throw denied();
                    canvas(storedScene, write || core.isEmpty() || !Objects.equals(storedTable, tableId) ? AuthEnum.MANAGE : AuthEnum.READ);
                    if (draft.isPresent() && !Objects.equals(draft.get().getSceneId(), sceneId)) throw denied();
                } else if (write) {
                    canvas(sceneId, AuthEnum.MANAGE);
                }
            }
            if (write && (sceneId == null || sceneId <= 0)) throw denied();
        }
        if (tableId != null && tableId > 0) dataset(tableId, AuthEnum.READ);
    }

    public void requireChartExport(io.dataease.api.chart.request.ChartExcelRequest request){
        if(request==null||request.getViewInfo()==null)throw denied();
        var view=request.getViewInfo();
        if(!matchesExportIdentity(request,view.getId(),view.getSceneId(),view.getTableId()))throw denied();
        var stored=charts.findById(view.getId()).orElseThrow(VisualizationResourceGuard::denied);
        if(!matchesExportIdentity(request,stored.getId(),stored.getSceneId(),stored.getTableId()))throw denied();
        var resource=canvas(stored.getSceneId(),AuthEnum.READ);
        if(!VisualizationUtils.canvasViewIds(resource.getComponentData()).contains(stored.getId()))throw denied();
        boolean detail="dataset".equalsIgnoreCase(request.getDownloadType());
        AuthEnum mode=detail?AuthEnum.EXPORT_DETAIL:AuthEnum.EXPORT_VIEW;
        var link=V3UserUtil.getLink();
        if(link!=null){
            if(!authorization.checkFor(link.creator(),link.orgId(),new BusiPerCheckDTO(stored.getSceneId(),type(resource),mode))
                    ||!authorization.checkFor(link.creator(),link.orgId(),new BusiPerCheckDTO(stored.getTableId(),BusiResourceEnum.DATASET,detail?AuthEnum.EXPORT:AuthEnum.READ)))throw denied();
        }else{
            authorization.require(new BusiPerCheckDTO(stored.getSceneId(),type(resource),mode));
            dataset(stored.getTableId(),detail?AuthEnum.EXPORT:AuthEnum.READ);
        }
        // A client cannot convert an existing stored dataset chart into a template-data chart.
        if(!Objects.equals(stored.getDataFrom(),view.getDataFrom()))throw denied();
        request.setBusiFlag(resource.getType());
        if(view.getChartExtRequest()==null)view.setChartExtRequest(new io.dataease.extensions.view.dto.ChartExtRequest());
        view.getChartExtRequest().setUser(V3UserUtil.getUid());
    }

    static boolean matchesExportIdentity(io.dataease.api.chart.request.ChartExcelRequest request,Long chart,Long scene,Long dataset){
        if(request==null||request.getViewInfo()==null||chart==null||scene==null||dataset==null)return false;
        var view=request.getViewInfo();
        return Objects.equals(chart,view.getId())&&Objects.equals(scene,view.getSceneId())&&Objects.equals(dataset,view.getTableId())
                &&Objects.equals(chart.toString(),request.getViewId())&&Objects.equals(scene.toString(),request.getDvId());
    }

    private static DEException denied() {
        return DEException.of(ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
