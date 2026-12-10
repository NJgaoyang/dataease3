package io.dataease.share.manage;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.DataVisualizationInfo;
import io.dataease.exception.DEException;
import io.dataease.i18n.Translator;
import io.dataease.result.ResultCode;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.util.LinkTokenUtil;
import io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
public class ShareAuthorizationManage {
    @Resource
    private DataVisualizationInfoRepository visualizations;
    @Resource
    private io.dataease.enterprise.repository.ResourceRepository communityResources;
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService communityAuthorization;
    @Resource
    private io.dataease.enterprise.security.EnterpriseAccessService access;

    /** Anonymous links must use a restricted non-administrator account. */
    public void requirePublicCreator(Long uid){
        if(uid==null||access.isSystemAdmin(uid))deny();
    }

    /** Serialize sharing mutations with permission changes and recheck the live login. */
    public void lockMutation() {
        communityAuthorization.lockBusinessMutation();
    }

    /** Management operations require a login identity, never a public-link identity. */
    public Long requireManage(Long resourceId) {
        var actor=io.dataease.enterprise.security.EnterpriseIdentityContext.requireVerifiedActor();
        DataVisualizationInfo resource = resource(resourceId);
        Long oid = checkSubject(resource, actor.userId(),actor.organizationId());
        return oid;
    }

    /** Recheck the stored creator, without changing the caller's authentication context. */
    public Long requireValidShare(XpackShare share) {
        if (share == null || LinkTokenUtil.isExpired(share.getExp(), System.currentTimeMillis())) deny();
        return requireShareScope(share);
    }

    /** Scope-only check for redacted expired challenges and owner management views.
     * This method must not authorize token generation or any resource data. */
    Long requireShareScope(XpackShare share) {
        if (share == null || share.getCreator() == null) deny();
        requirePublicCreator(share.getCreator());
        DataVisualizationInfo resource = resource(share.getResourceId());
        int type = "dashboard".equals(resource.getType()) ? 1 : 2;
        if (!Objects.equals(share.getType(), type)) deny();
        if(resource.getStatus()==null||resource.getStatus()==0 || Objects.equals(resource.getPid(), -1L))deny();
        Long oid = checkSubject(resource, share.getCreator(),share.getOid());
        // Legacy links have no organization binding; they still require current owner authorization.
        if (share.getOid() != null && !Objects.equals(share.getOid(), oid)) deny();
        return oid;
    }

    private DataVisualizationInfo resource(Long id) {
        if (id == null || id <= 0) deny();
        DataVisualizationInfo resource = visualizations.findById(id).orElse(null);
        if (resource == null || Boolean.TRUE.equals(resource.getDeleteFlag())
                || !"leaf".equals(resource.getNodeType())
                || !("dashboard".equals(resource.getType()) || "dataV".equals(resource.getType()))) deny();
        return resource;
    }

    private Long checkSubject(DataVisualizationInfo resource,Long uid,Long organizationId) {
        BusiPerCheckDTO request=request(resource);
        var registration=communityResources.findByResourceTypeAndResourceId(
                request.getBusiEnum().name().toLowerCase(java.util.Locale.ROOT),resource.getId()).orElse(null);
        if(registration==null||!registration.isLeaf()||registration.getOrganizationId()==null)deny();
        Long ownerOrganization=registration.getOrganizationId();
        if(!Objects.equals(ownerOrganization,resource.getOrgId()))deny();
        // A missing organization on an old link may use the confirmed resource organization,
        // never the creator's unrelated default organization.
        if(organizationId!=null&&!Objects.equals(ownerOrganization,organizationId))deny();
        if(!communityAuthorization.checkFor(uid,ownerOrganization,request))deny();
        return ownerOrganization;
    }

    private BusiPerCheckDTO request(DataVisualizationInfo resource) {
        return new BusiPerCheckDTO(resource.getId(), "dashboard".equals(resource.getType())
                ? BusiResourceEnum.PANEL : BusiResourceEnum.SCREEN, AuthEnum.MANAGE);
    }

    private void deny() {
        DEException.throwException(ResultCode.PERMISSION_NO_ACCESS.code(), Translator.get("i18n_share_operation_denied"));
    }
}
