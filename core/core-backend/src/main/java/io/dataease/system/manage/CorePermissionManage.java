package io.dataease.system.manage;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.license.config.XpackInteract;
import org.springframework.stereotype.Component;

@Component
public class CorePermissionManage {
    private final ResourceAuthorizationService authorization;
    private final io.dataease.enterprise.security.VisualizationResourceGuard guard;
    public CorePermissionManage(ResourceAuthorizationService authorization, io.dataease.enterprise.security.VisualizationResourceGuard guard) { this.authorization = authorization; this.guard = guard; }

    @XpackInteract(value = "corePermissionManage", replace = true)
    public boolean checkAuth(BusiPerCheckDTO dto) {
        if (io.dataease.permission.util.V3UserUtil.getLink() != null) {
            if (dto == null || dto.getBusiEnum() != io.dataease.constant.BusiResourceEnum.DATASET
                    || dto.getAuthEnum() != io.dataease.constant.AuthEnum.READ) return false;
            try { guard.dataset(dto.getId(), dto.getAuthEnum()); return true; }
            catch (io.dataease.exception.DEException denied) { return false; }
        }
        return authorization.check(dto);
    }
}
