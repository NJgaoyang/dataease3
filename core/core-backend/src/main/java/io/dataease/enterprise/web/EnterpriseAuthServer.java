package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.api.AuthApi;
import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("authServer")
@RequestMapping("/auth")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseAuthServer implements AuthApi {
    private final ResourceAuthorizationService authorization;
    public EnterpriseAuthServer(ResourceAuthorizationService authorization){this.authorization=authorization;}

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<ResourceVO> busiResource(BusiResourceRequest request){return authorization.resourceTree(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public PermissionVO subjectPermission(BasePermissionRequest request){return authorization.subjectPermission(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public PermissionVO resourcePermission(BasePermissionRequest request){return authorization.resourcePermission(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void saveSubjectPermission(SubjectPermissionEditor editor){authorization.saveSubjectPermission(editor);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void saveResourcePermission(ResourcePermissionEditor editor){authorization.saveResourcePermission(editor);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<ResourceItemVO> busiTargetPermissionAll(BasePermissionRequest request){return authorization.allResources(request);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<SubjectNode> subjectTree(SubjectRequest request){return authorization.subjects(request);}

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @PostMapping("/resource/create") public void create(@RequestBody BusiResourceCreator creator){authorization.registerExisting(creator);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @PostMapping("/resource/edit") public void edit(@RequestBody BusiResourceEditor editor){authorization.confirmExistingEdit(editor);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @GetMapping("/resource/del/{id}") public void delete(@PathVariable Long id){authorization.confirmExistingDelete(id);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @GetMapping("/resource/checkDel/{id}") public boolean checkDelete(@PathVariable Long id){return authorization.canDelete(id);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @PostMapping("/moveResource") public void move(@RequestBody BusiResourceMover mover){authorization.confirmExistingMove(mover);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @PostMapping("/checkAuth") public void check(@RequestBody BusiPerCheckDTO request){authorization.require(request);}
}
