package io.dataease.share.manage;

import io.dataease.constant.AuthConstant;
import io.dataease.exception.DEException;
import io.dataease.i18n.Translator;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.dao.auto.mapper.XpackShareRepository;
import io.dataease.utils.ServletUtils;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
public class ShareVisitorPermissionManage {
    public static final int DETAILS = 1;
    public static final int EXPORT_DATA = 2;
    public static final int EXPORT_IMAGE = 4;

    @Resource
    private XpackShareRepository repository;
    @Resource
    private io.dataease.visualization.dao.auto.mapper.DataVisualizationInfoRepository visualizations;
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService authorization;
    @Resource
    private ShareAuthorizationManage shareAuthorization;

    public static int permissions(XpackShare share) {
        Integer value = share.getVisitorPermissions();
        return value == null || value < 0 || value > 7 ? 0 : value;
    }

    public int creatorPermissions(Long resourceId) {
        var link = io.dataease.permission.util.V3UserUtil.getLink();
        var actor = io.dataease.enterprise.security.EnterpriseIdentityContext.verifiedActor();
        if (resourceId == null || io.dataease.permission.util.V3UserUtil.getProxy().isProxy()
                || (link != null && (!java.util.Objects.equals(link.resourceId(), resourceId)
                    || io.dataease.enterprise.security.EnterpriseIdentityContext.get() != null))
                || (link == null && actor == null)) return 0;
        var resource = visualizations.findById(resourceId).orElse(null);
        if (resource == null || Boolean.TRUE.equals(resource.getDeleteFlag())) return 0;
        var type = "dashboard".equals(resource.getType()) ? io.dataease.constant.BusiResourceEnum.PANEL
                : "dataV".equals(resource.getType()) ? io.dataease.constant.BusiResourceEnum.SCREEN : null;
        if (type == null) return 0;
        var permission = authorization.permissionFor(link == null ? actor.userId() : link.creator(),
                link == null ? actor.organizationId() : link.orgId(), resourceId, type);
        if (permission == null || permission.getWeight() <= 1) return 0;
        if (permission.getWeight() == 9) return 7;
        int ext = permission.getExt();
        return DETAILS | (ext % 10 > 0 ? EXPORT_IMAGE : 0)
                | (ext / 10 % 10 > 0 || ext / 100 % 10 > 0 ? EXPORT_DATA : 0);
    }

    public int currentPermissions() {
        var identity = io.dataease.permission.util.V3UserUtil.getLink();
        if (identity == null) {
            if (StringUtils.isNotBlank(ServletUtils.getHead(AuthConstant.LINK_TOKEN_KEY))) {
                throw new IllegalArgumentException("Unverified link token");
            }
            return io.dataease.enterprise.security.EnterpriseIdentityContext.verifiedActor() == null ? 0 : 7;
        }
        Long resourceId = identity.resourceId();
        var share = repository.findById(identity.shareId())
                .orElseThrow(() -> new IllegalArgumentException("Share unavailable"));
        if (!java.util.Objects.equals(share.getResourceId(), resourceId)
                || !java.util.Objects.equals(share.getCreator(), identity.creator())
                || !java.util.Objects.equals(shareAuthorization.requireValidShare(share), identity.orgId())) return 0;
        // Independently implemented community enterprise permissions use the same resource ACL
        // rather than falling back to unrestricted visitor capabilities when no commercial license exists.
        return permissions(share)
                & creatorPermissions(resourceId);
    }

    public void require(int permission) {
        if ((currentPermissions() & permission) != permission) {
            DEException.throwException(Translator.get("i18n_share_operation_denied"));
        }
    }
}
