package io.dataease.enterprise.web;

import io.dataease.api.permissions.org.api.OrgApi;
import io.dataease.api.permissions.org.dto.*;
import io.dataease.api.permissions.org.vo.*;
import io.dataease.enterprise.domain.OrganizationEntity;
import io.dataease.enterprise.service.OrganizationService;
import io.dataease.model.KeywordRequest;
import org.springframework.web.bind.annotation.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.*;

import java.util.List;

@RestController("orgServer")
@RequestMapping("/org")
@EnterpriseEndpointAccess
public class EnterpriseOrgServer implements OrgApi {
    private final OrganizationService organizations;
    public EnterpriseOrgServer(OrganizationService organizations) { this.organizations = organizations; }

    @EnterpriseEndpointAccess(READ)
    @Override public List<OrgPageVO> pageTree() { return organizations.tree(); }

    @EnterpriseEndpointAccess(READ)
    @Override
    public LazyTreeVO lazyPageTree(OrgLazyRequest request) {
        Long pid = request == null ? null : request.getPid();
        List<LazyOrgTreeNode> nodes = organizations.children(pid).stream().map(this::lazy).toList();
        LazyTreeVO result = new LazyTreeVO();
        result.setNodes(nodes);
        result.setExpandKeyList(List.of());
        return result;
    }

    @EnterpriseEndpointAccess(MANAGE)
    @Override public Long create(OrgCreator creator) { return organizations.create(creator); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void edit(OrgEditor editor) { organizations.edit(editor); }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void delete(OrgDelRequest request) { organizations.delete(request == null ? null : request.getId()); }
    @EnterpriseEndpointAccess(SESSION)
    @Override public List<MountedVO> mounted(KeywordRequest request) { return organizations.mounted(request == null ? null : request.getKeyword()); }
    @EnterpriseEndpointAccess(READ)
    @Override public List<Long> logScope() { return organizations.logScope(); }
    @EnterpriseEndpointAccess(SESSION)
    @Override public OrgDetailVO detail(Long oid) { return organizations.detail(oid); }
    @EnterpriseEndpointAccess(SESSION)
    @Override public List<String> subOrgs() { return organizations.subOrganizations(); }

    private LazyOrgTreeNode lazy(OrganizationEntity org) {
        LazyOrgTreeNode node = new LazyOrgTreeNode();
        node.setId(org.getId());
        node.setPid(org.getParentId());
        node.setName(org.getName());
        node.setCreateTime(org.getCreatedAt());
        node.setReadOnly(false);
        node.setHasChildren(!organizations.children(org.getId()).isEmpty());
        return node;
    }
}
