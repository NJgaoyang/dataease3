package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.api.ResourceAuthApi;
import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("resourceAuthServer")
@RequestMapping("/resourceAuth")
public class EnterpriseResourceAuthServer implements ResourceAuthApi {
    private final ResourceAuthorizationService authorization;
    public EnterpriseResourceAuthServer(ResourceAuthorizationService authorization){this.authorization=authorization;}
    @Override public List<ResourcePermissionVO> queryResourcePermission(ResourcePermissionRequest request){return authorization.queryResourcePermission(request);}
    @Override public List<Long> queryAuthorizedUserIds(SubjectByResourceRequest request){return authorization.authorizedUserIds(request);}
    @Override public List<SubjectVO> queryAllSubjects(Integer type){return authorization.allSubjects(type);}
}
