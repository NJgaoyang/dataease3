package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.api.ResourceAuthApi;
import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("resourceAuthServer")
@RequestMapping("/resourceAuth")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseResourceAuthServer implements ResourceAuthApi {
    private final ResourceAuthorizationService authorization;
    public EnterpriseResourceAuthServer(ResourceAuthorizationService authorization){this.authorization=authorization;}
    @Override public List<ResourcePermissionVO> queryResourcePermission(ResourcePermissionRequest request){return authorization.queryResourcePermission(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<Long> queryAuthorizedUserIds(SubjectByResourceRequest request){return authorization.authorizedUserIds(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<SubjectVO> queryAllSubjects(Integer type){return authorization.allSubjects(type);}
}
