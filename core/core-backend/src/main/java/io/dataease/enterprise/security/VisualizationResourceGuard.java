package io.dataease.enterprise.security;

import io.dataease.api.chart.request.ChartExcelRequest;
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
import java.util.Set;
import io.dataease.constant.CommonConstants;

/** Checks stored resource identities, never a client-supplied business flag. */
@Component
public class VisualizationResourceGuard {
    private final DataVisualizationInfoRepository canvases;
    private final CoreChartViewRepository charts;
    private final SnapshotCoreChartViewRepository drafts;
    private final ResourceAuthorizationService authorization;
    @jakarta.annotation.Resource
    private TemplatePreviewRegistry templatePreviews;

    public VisualizationResourceGuard(DataVisualizationInfoRepository canvases, CoreChartViewRepository charts,
            SnapshotCoreChartViewRepository drafts, ResourceAuthorizationService authorization) {
        this.canvases = canvases; this.charts = charts; this.drafts = drafts; this.authorization = authorization;
    }

    public void registerTemplatePreview(Long sceneId, Set<Long> chartIds) {
        if (sceneId == null || sceneId <= 0 || canvases.existsById(sceneId)) throw denied();
        templatePreviews.register(sceneId, chartIds);
    }

    public void checkTemplatePreviewSave(Long sceneId) {
        if (sceneId != null) templatePreviews.checkSave(sceneId);
    }

    public void finishTemplatePreview(Long sceneId) {
        templatePreviews.finish(sceneId);
    }

    private void requireTemplatePreview(Long sceneId, Long chartId) {
        if (chartId == null || charts.existsById(chartId) || drafts.existsById(chartId)) throw denied();
        templatePreviews.requireChart(sceneId, chartId);
    }

    /**
     * The create editor has no persisted canvas ID yet. Reuse its registered
     * preview ID rather than allocating a second scene and orphaning sample data.
     * Every active template chart must belong to this login's same preview.
     */
    public Long initialTemplateCanvasId(Long requestedId, Set<Long> activeIds,
            java.util.Map<Long, io.dataease.extensions.view.dto.ChartViewDTO> views) {
        if (views == null || views.isEmpty()) return requestedId;
        Long sceneId = requestedId;
        for (var view : views.values()) {
            if (view == null || !activeIds.contains(view.getId())
                    || !CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(view.getDataFrom())) continue;
            Long previewId = view.getSceneId();
            if (previewId == null || previewId <= 0
                    || (sceneId != null && !Objects.equals(sceneId, previewId))) throw denied();
            requireTemplatePreview(previewId, view.getId());
            sceneId = previewId;
        }
        return sceneId;
    }

    /** Static template data must match a server-issued preview or a stored template chart. */
    public void checkTemplateChartInput(Long id, Long sceneId, Long tableId) {
        if (id == null || id <= 0 || sceneId == null || sceneId <= 0) throw denied();
        var resource = canvases.findById(sceneId);
        if (resource.isEmpty()) {
            requireTemplatePreview(sceneId, id);
            // The template cache contains imported sample data, not a live dataset query.
            return;
        }
        if (Boolean.TRUE.equals(resource.get().getDeleteFlag())) throw denied();
        var core = charts.findById(id);
        var draft = drafts.findById(id);
        if (core.isPresent() && Objects.equals(core.get().getSceneId(), sceneId)
                && Objects.equals(core.get().getTableId(), tableId)
                && CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(core.get().getDataFrom())) {
            canvas(sceneId, AuthEnum.READ);
            if (V3UserUtil.getLink() != null
                    && !VisualizationUtils.canvasViewIds(resource.get().getComponentData()).contains(id)) throw denied();
        } else if (V3UserUtil.getLink() == null && draft.isPresent()
                && Objects.equals(draft.get().getSceneId(), sceneId)
                && Objects.equals(draft.get().getTableId(), tableId)
                && CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(draft.get().getDataFrom())
                && (core.isEmpty() || Objects.equals(core.get().getSceneId(), sceneId))) {
            canvas(sceneId, AuthEnum.MANAGE);
        } else {
            throw denied();
        }
        if (tableId != null && tableId > 0) {
            dataset(tableId, AuthEnum.READ);
            requireCanvasDatasetReference(resource.get(), tableId);
        }
    }

    /** Initial creation must never overwrite a normal resource. A copy is finalized
     * only from its server-created, private pid=-1 placeholder. */
    public void checkInitialCanvas(Long id, String type, boolean copy, boolean snapshotExists) {
        if (V3UserUtil.getLink() != null) throw denied();
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (id == null) {
            if (copy || snapshotExists) throw denied();
            return;
        }
        if (id <= 0) throw denied();
        var stored = canvases.findById(id);
        if (!copy) {
            if (stored.isPresent() || snapshotExists) throw denied();
            checkTemplatePreviewSave(id);
            return;
        }
        var resource = stored.orElseThrow(VisualizationResourceGuard::denied);
        if (!snapshotExists || !Objects.equals(resource.getPid(), -1L)
                || !Objects.equals(resource.getType(), type)
                || !Objects.equals(resource.getCreateBy(), String.valueOf(actor.userId()))
                || !Objects.equals(resource.getOrgId(), actor.organizationId())
                || Boolean.TRUE.equals(resource.getDeleteFlag())) throw denied();
        canvas(id, AuthEnum.MANAGE);
    }

    public DataVisualizationInfo canvas(Long id, AuthEnum permission) {
        if (id == null || id <= 0) throw denied();
        var resource = permission == AuthEnum.READ
                ? ChartBatchContext.canvasMetadata(id, () -> canvases.findById(id).orElse(null))
                : canvases.findById(id).orElse(null);
        return authorizeCanvas(resource,id,permission);
    }

    private DataVisualizationInfo authorizeCanvas(DataVisualizationInfo resource,Long id,AuthEnum permission) {
        if(resource==null || Boolean.TRUE.equals(resource.getDeleteFlag()))throw denied();
        BusiResourceEnum type = type(resource);
        var link = V3UserUtil.getLink();
        if (link != null) {
            if (permission != AuthEnum.READ || !Objects.equals(link.resourceId(), id)
                    || resource.getStatus() == null || resource.getStatus() == 0
                    || !authorization.checkFor(link.creator(), link.orgId(), new BusiPerCheckDTO(id, type, permission))) throw denied();
        } else {
            var actor = EnterpriseIdentityContext.requireVerifiedActor();
            if (Objects.equals(resource.getPid(), -1L)) {
                if (!Objects.equals(resource.getCreateBy(), String.valueOf(actor.userId()))
                        || !Objects.equals(resource.getOrgId(), actor.organizationId())) throw denied();
            } else {
                if((permission==AuthEnum.MANAGE||permission==AuthEnum.AUTH)&&!Objects.equals(resource.getOrgId(),actor.organizationId()))throw denied();
                if ("leaf".equals(resource.getNodeType())) authorization.requireReferenceOrganization(type,id,resource.getOrgId());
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
        requireCanvasDatasetReference(resource, id);
    }

    private void requireCanvasDatasetReference(DataVisualizationInfo canvas, Long datasetId) {
        if (canvas == null) throw denied();
        authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, datasetId, canvas.getOrgId());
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
            if (sceneId != null && sceneId > 0) {
                requireCanvasDatasetReference(canvas(sceneId, AuthEnum.READ), tableId);
            }
            return null;
        }
        var core = charts.findById(id);
        var draft = drafts.findById(id);
        if (core.isEmpty() && draft.isEmpty()) {
            if (sceneId != null && sceneId > 0) {
                if (canvases.findById(sceneId).isEmpty()) {
                    requireTemplatePreview(sceneId, id);
                    authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, tableId,
                            EnterpriseIdentityContext.requireVerifiedActor().organizationId());
                } else requireCanvasDatasetReference(canvas(sceneId, AuthEnum.MANAGE), tableId);
            }
            return null;
        }
        Long storedScene = core.isPresent() ? core.get().getSceneId() : draft.get().getSceneId();
        Long storedTable = core.isPresent() ? core.get().getTableId() : draft.get().getTableId();
        if ((sceneId != null && !Objects.equals(storedScene, sceneId))
                || (draft.isPresent() && !Objects.equals(draft.get().getSceneId(), storedScene))) throw denied();
        var resource = canvas(storedScene, core.isEmpty() || !Objects.equals(storedTable, tableId)
                ? AuthEnum.MANAGE : AuthEnum.READ);
        requireCanvasDatasetReference(resource, tableId);
        return id;
    }

    public void checkChartInput(Long id, Long sceneId, Long tableId, boolean write) {
        var link = V3UserUtil.getLink();
        DataVisualizationInfo canvas = null;
        if (link != null) {
            if (write) throw denied();
            ChartIdentity stored = chart(id, "core", AuthEnum.READ);
            if (!Objects.equals(stored.sceneId(), sceneId) || !Objects.equals(stored.tableId(), tableId)) throw denied();
            canvas = canvas(sceneId, AuthEnum.READ);
        } else {
            // Switching an unsaved template chart to a real dataset still requires
            // authenticated preview ownership AND normal dataset/row/column authorization.
            DataVisualizationInfo storedCanvas = !write && sceneId != null && sceneId > 0
                    ? ChartBatchContext.canvasMetadata(sceneId, () -> canvases.findById(sceneId).orElse(null)) : null;
            if (!write && sceneId != null && sceneId > 0 && storedCanvas == null) {
                requireTemplatePreview(sceneId, id);
                dataset(tableId, AuthEnum.READ);
                authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, tableId,
                        EnterpriseIdentityContext.requireVerifiedActor().organizationId());
                return;
            }
            if (sceneId != null && sceneId > 0)
                canvas = write ? canvas(sceneId,AuthEnum.MANAGE) : authorizeCanvas(storedCanvas,sceneId,AuthEnum.READ);
            if (id != null && id > 0) {
                var draft = drafts.findById(id);
                var core = charts.findById(id);
                if (draft.isPresent() || core.isPresent()) {
                    Long storedScene = core.isPresent() ? core.get().getSceneId() : draft.get().getSceneId();
                    Long storedTable = core.isPresent() ? core.get().getTableId() : draft.get().getTableId();
                    if (!Objects.equals(storedScene, sceneId)) throw denied();
                    boolean manage = write || core.isEmpty() || !Objects.equals(storedTable, tableId);
                    if (canvas == null || (manage && !write))
                        canvas = canvas(storedScene, manage ? AuthEnum.MANAGE : AuthEnum.READ);
                    if (draft.isPresent() && !Objects.equals(draft.get().getSceneId(), sceneId)) throw denied();
                } else if (sceneId != null && sceneId > 0) {
                    canvas(sceneId, AuthEnum.MANAGE);
                }
            }
            if (write && (id == null || id <= 0 || sceneId == null || sceneId <= 0)) throw denied();
        }
        if (tableId != null && tableId > 0) {
            dataset(tableId, AuthEnum.READ);
            if (canvas != null) authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, tableId, canvas.getOrgId());
        }
    }

    public void requireChartExport(io.dataease.api.chart.request.ChartExcelRequest request){
        if(request==null||request.getViewInfo()==null)throw denied();
        var view=request.getViewInfo();
        if(!matchesExportIdentity(request,view.getId(),view.getSceneId(),view.getTableId()))throw denied();
        var stored=charts.findById(view.getId()).orElseThrow(VisualizationResourceGuard::denied);
        if(!matchesExportIdentity(request,stored.getId(),stored.getSceneId(),stored.getTableId()))throw denied();
        var resource=canvas(stored.getSceneId(),AuthEnum.READ);
        if (resource.getStatus() == null || resource.getStatus() == 0) throw denied();
        var datasets = exportDatasets(request, resource, charts);
        boolean detail = "dataset".equalsIgnoreCase(request.getDownloadType());
        AuthEnum mode = detail ? AuthEnum.EXPORT_DETAIL : AuthEnum.EXPORT_VIEW;
        AuthEnum dataMode = detail ? AuthEnum.EXPORT : AuthEnum.READ;
        var link = V3UserUtil.getLink();
        var permission = new BusiPerCheckDTO(stored.getSceneId(), type(resource), mode);
        if (link == null) authorization.require(permission);
        else if (!authorization.checkFor(link.creator(), link.orgId(), permission)) throw denied();
        for (Long id : datasets) {
            authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, id, resource.getOrgId());
            if (link == null) dataset(id, dataMode);
            else if (!authorization.checkFor(link.creator(), link.orgId(),
                    new BusiPerCheckDTO(id, BusiResourceEnum.DATASET, dataMode))) throw denied();
        }
        // A client cannot convert an existing stored dataset chart into a template-data chart.
        if(!Objects.equals(stored.getDataFrom(),view.getDataFrom()))throw denied();
        request.setBusiFlag(resource.getType());
        if(view.getChartExtRequest()==null)view.setChartExtRequest(new io.dataease.extensions.view.dto.ChartExtRequest());
        view.getChartExtRequest().setUser(V3UserUtil.getUid());
    }

    // Reused by the worker and download checks. Never infer permission for other sheets from the first chart.
    static Set<Long> exportDatasets(ChartExcelRequest request, DataVisualizationInfo canvas,
                                    CoreChartViewRepository charts) {
        var anchor = request.getViewInfo();
        var sheets = request.getSheets();
        if (sheets == null) {
            if (!VisualizationUtils.canvasViewIds(canvas.getComponentData()).contains(anchor.getId())) throw denied();
            return Set.of(anchor.getTableId());
        }
        if (!"dashboard".equals(canvas.getType()) || sheets.isEmpty() || request.getDownloadType() != null
                || request.getMultiInfo() != null || !Objects.equals(anchor.getSceneId(), canvas.getId())) throw denied();
        var visible = VisualizationUtils.visibleExportChartIds(canvas.getComponentData());
        if (sheets.size() > visible.size()) throw denied();
        var bindings = new java.util.LinkedHashMap<Long, Long>();
        for (var sheet : sheets) {
            if (sheet == null || !visible.contains(sheet.getViewId()) || sheet.getTableId() == null
                    || sheet.getChartExtRequest() == null
                    || bindings.put(sheet.getViewId(), sheet.getTableId()) != null) throw denied();
        }
        if (!Objects.equals(sheets.getFirst().getViewId(), anchor.getId())
                || !Objects.equals(bindings.get(anchor.getId()), anchor.getTableId())) throw denied();
        var stored = charts.findBySceneIdAndIdIn(canvas.getId(), bindings.keySet());
        if (stored.size() != sheets.size()) throw denied();
        for (var view : stored) {
            if (!Objects.equals(canvas.getId(), view.getSceneId()) || view.getTableId() == null
                    || CommonConstants.VIEW_DATA_FROM.TEMPLATE.equalsIgnoreCase(view.getDataFrom())
                    || !Objects.equals(bindings.get(view.getId()), view.getTableId())) throw denied();
        }
        return new java.util.LinkedHashSet<>(bindings.values());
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
