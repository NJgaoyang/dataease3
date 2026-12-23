package io.dataease.enterprise.security;

import io.dataease.api.chart.request.ChartExcelRequest;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.CoreExportTask;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.JsonUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Creates a stable user/organization security snapshot for asynchronous exports and
 * re-checks the resource permission when the worker actually starts.
 */
@Service
public class EnterpriseExportSecurityService {
    private final UserRepository users;
    private final EnterpriseAccessService access;
    private final ResourceAuthorizationService authorization;
    @jakarta.annotation.Resource
    private DataPolicyRevision dataPolicyRevision;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.repository.UserSessionRepository sessions;
    private final io.dataease.chart.dao.auto.mapper.CoreChartViewRepository charts;
    private final io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository canvases;

    public EnterpriseExportSecurityService(UserRepository users, EnterpriseAccessService access,
                                           ResourceAuthorizationService authorization,io.dataease.chart.dao.auto.mapper.CoreChartViewRepository charts,
                                           io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository canvases) {
        this.users=users;
        this.access=access;
        this.authorization=authorization;this.charts=charts;this.canvases=canvases;
    }

    public void captureAndRequire(CoreExportTask task) {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        Long uid = actor.userId();
        Long oid = actor.organizationId();
        if (uid == null || oid == null || V3UserUtil.getLink() != null
                || V3UserUtil.getProxy().isProxy() || !actor.mfaVerified()) throw access.forbidden();
        task.setUserId(uid);
        task.setOrganizationId(oid);
        captureRevision(task,uid,oid);
    }

    public void captureAndRequire(CoreExportTask task, Long userId, Long organizationId) {
        if(userId==null||organizationId==null) throw access.forbidden();
        task.setUserId(userId);
        task.setOrganizationId(organizationId);
        captureRevision(task,userId,organizationId);
    }

    public void installAndRequire(CoreExportTask task) {
        if (task == null || task.getUserId() == null) throw access.forbidden();
        Long uid=task.getUserId();
        UserEntity user=users.findById(uid).orElseThrow(SecurityException::new);
        if(!user.isEnabled()||user.isLocked()) throw new SecurityException("导出用户不可用");
        Long oid=task.getOrganizationId();
        if(oid==null)throw access.forbidden();
        boolean systemAdmin=access.isSystemAdmin(uid);
        if(!systemAdmin&&!access.hasOrganization(uid,oid)) throw access.forbidden();

        V3UserUtil.setUid(uid);
        V3UserUtil.setUser(new V3BaseUser(uid,oid,user.getAccount(),user.getName(),user.isEnabled()));
        V3UserUtil.setSystemAdmin(systemAdmin);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(uid,oid,systemAdmin,access.isOrganizationAdmin(uid,oid),null,true));
        try{
            requireSnapshot(task,uid,oid);
        }catch(RuntimeException e){
            V3UserUtil.clear();
            EnterpriseIdentityContext.clear();
            throw e;
        }
    }

    public void captureRevision(CoreExportTask task,Long uid,Long oid){
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (V3UserUtil.getLink() != null || V3UserUtil.getProxy().isProxy() || !actor.mfaVerified()
                || !java.util.Objects.equals(actor.userId(), uid) || !java.util.Objects.equals(actor.organizationId(), oid)
                || !java.util.Objects.equals(task.getUserId(), uid) || !java.util.Objects.equals(task.getOrganizationId(), oid))
            throw access.forbidden();
        access.requireFreshActor(actor);
        var session = sessions.findById(actor.sessionId()).orElseThrow(access::forbidden);
        task.setSessionFamily(session.getSessionFamily() == null ? session.getId() : session.getSessionFamily());
        long before=dataPolicyRevision.current();
        require(task,uid,oid);
        if(before!=dataPolicyRevision.current())throw stale();
        task.setSecurityRevision(before);
    }

    // Never reuse the caller's repeatable-read snapshot after a long export or ticket lookup.
    @org.springframework.transaction.annotation.Transactional(readOnly=true,
            propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void requireSnapshot(CoreExportTask task,Long uid,Long oid){
        if(task==null||!DataPolicyRevision.matches(task.getSecurityRevision(),dataPolicyRevision.current()))throw stale();
        requireActiveSession(task, uid, oid);
        require(task,uid,oid);
        if(!DataPolicyRevision.matches(task.getSecurityRevision(),dataPolicyRevision.current()))throw stale();
    }

    private void requireActiveSession(CoreExportTask task, Long uid, Long oid) {
        if (!java.util.Objects.equals(task.getUserId(), uid) || !java.util.Objects.equals(task.getOrganizationId(), oid)
                || uid == null || oid == null || StringUtils.isBlank(task.getSessionFamily())
                || sessions.countActiveFamily(uid, oid, task.getSessionFamily(), System.currentTimeMillis()) == 0)
            throw access.forbidden();
    }

    private RuntimeException stale(){
        return io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,
                "i18n_error_version_conflict");
    }

    public void require(CoreExportTask task, Long userId, Long organizationId) {
        if(task==null||userId==null||organizationId==null
                || !java.util.Objects.equals(task.getUserId(),userId)
                || !java.util.Objects.equals(task.getOrganizationId(),organizationId))throw access.forbidden();
        UserEntity subject=users.findById(userId).orElseThrow(access::forbidden);
        if(!subject.isEnabled()||subject.isLocked())throw access.forbidden();
        access.requireOrganization(organizationId);
        boolean systemAdmin = access.isSystemAdmin(userId);
        if(!systemAdmin&&!access.hasOrganization(userId,organizationId))throw access.forbidden();
        String type=StringUtils.defaultString(task.getExportFromType()).toLowerCase(Locale.ROOT);
        boolean allowed;
        switch(type){
            case "dataset" -> {
                var request=JsonUtil.parseObject(task.getParams(),io.dataease.api.dataset.dto.DataSetExportRequest.class);
                if(request!=null&&java.util.Objects.equals(task.getExportFrom(),request.getId()))authorization.requireExportDatasetScope(request.getId(),userId,organizationId);
                allowed=request!=null&&java.util.Objects.equals(task.getExportFrom(),request.getId())
                    &&authorization.checkFor(userId,organizationId,new BusiPerCheckDTO(task.getExportFrom(), BusiResourceEnum.DATASET, AuthEnum.EXPORT));
            }
            case "chart" -> {
                ChartExcelRequest request=JsonUtil.parseObject(task.getParams(),ChartExcelRequest.class);
                allowed=false;
                Long chartId=task.getExportFrom();
                if(request==null||chartId==null||request.getViewInfo()==null
                        ||!java.util.Objects.equals(chartId,parseLong(request.getViewId()))
                        ||!java.util.Objects.equals(chartId,request.getViewInfo().getId()))break;
                var chart=charts.findById(chartId).orElse(null);
                if(chart==null||chart.getSceneId()==null||chart.getTableId()==null
                        ||!java.util.Objects.equals(chart.getSceneId(),parseLong(request.getDvId()))
                        ||!java.util.Objects.equals(chart.getTableId(),request.getViewInfo().getTableId()))break;
                var canvas=canvases.findById(chart.getSceneId()).orElse(null);
                if(canvas==null||Boolean.TRUE.equals(canvas.getDeleteFlag())||canvas.getStatus()==null||canvas.getStatus()==0
                        ||canvas.getOrgId()==null||(!systemAdmin&&!java.util.Objects.equals(canvas.getOrgId(),organizationId)))break;
                var datasets = VisualizationResourceGuard.exportDatasets(request, canvas, charts);
                BusiResourceEnum resourceType="dashboard".equals(canvas.getType())?BusiResourceEnum.PANEL:
                        "dataV".equals(canvas.getType())?BusiResourceEnum.SCREEN:null;
                if(resourceType==null)break;
                authorization.requireReferenceOrganization(resourceType,canvas.getId(),canvas.getOrgId());
                boolean detail="dataset".equalsIgnoreCase(request.getDownloadType());
                AuthEnum required=detail?AuthEnum.EXPORT_DETAIL:AuthEnum.EXPORT_VIEW;
                allowed=authorization.checkFor(userId,organizationId,new BusiPerCheckDTO(chart.getSceneId(),resourceType,required));
                for (Long dataset : datasets) {
                    authorization.requireReferenceOrganization(BusiResourceEnum.DATASET, dataset, canvas.getOrgId());
                    if (!authorization.checkFor(userId, organizationId, new BusiPerCheckDTO(dataset,
                            BusiResourceEnum.DATASET, detail ? AuthEnum.EXPORT : AuthEnum.READ))) {
                        allowed = false;
                        break;
                    }
                }
            }
            case "data_filling" -> allowed=false; // Retired feature, never authorize legacy artifacts.
            case "log" -> allowed=access.isSystemAdmin(userId)||access.isOrganizationAdmin(userId,organizationId);
            default -> allowed=false;
        }
        if(!allowed) throw access.forbidden();
    }

    private Long parseLong(String value){
        if(StringUtils.isBlank(value))return null;
        try{return Long.valueOf(value);}catch(NumberFormatException e){return null;}
    }
}
