package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.api.AuthApi;
import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("authServer")
@RequestMapping("/auth")
public class EnterpriseAuthServer implements AuthApi {
    private final ResourceAuthorizationService authorization;
    public EnterpriseAuthServer(ResourceAuthorizationService authorization){this.authorization=authorization;}

    @Override public List<ResourceVO> busiResource(BusiResourceRequest request){return authorization.resourceTree(request);}
    @Override public PermissionVO subjectPermission(BasePermissionRequest request){return authorization.subjectPermission(request);}
    @Override public PermissionVO resourcePermission(BasePermissionRequest request){return authorization.resourcePermission(request);}
    @Override public void saveSubjectPermission(SubjectPermissionEditor editor){authorization.saveSubjectPermission(editor);}
    @Override public void saveResourcePermission(ResourcePermissionEditor editor){authorization.saveResourcePermission(editor);}
    @Override public List<ResourceItemVO> busiTargetPermissionAll(BasePermissionRequest request){return authorization.allResources(request);}
    @Override public List<SubjectNode> subjectTree(SubjectRequest request){return authorization.subjects(request);}

    @PostMapping("/resource/create") public void create(@RequestBody BusiResourceCreator creator){authorization.registerExisting(creator);}
    @PostMapping("/resource/edit") public void edit(@RequestBody BusiResourceEditor editor){authorization.edit(editor);}
    @GetMapping("/resource/del/{id}") public void delete(@PathVariable Long id){authorization.delete(id);}
    @GetMapping("/resource/checkDel/{id}") public boolean checkDelete(@PathVariable Long id){return authorization.canDelete(id);}
    @PostMapping("/moveResource") public void move(@RequestBody BusiResourceMover mover){authorization.move(mover);}
    @PostMapping("/checkAuth") public void check(@RequestBody BusiPerCheckDTO request){authorization.require(request);}
}
