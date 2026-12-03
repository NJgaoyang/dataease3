package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.domain.ResourceEntity;
import io.dataease.enterprise.repository.ResourceRepository;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class ResourceOwnershipService {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private static final Set<BusiResourceEnum> SUPPORTED=Set.of(BusiResourceEnum.PANEL,BusiResourceEnum.SCREEN,
            BusiResourceEnum.DATASET,BusiResourceEnum.DATASOURCE,BusiResourceEnum.SPREADSHEET);
    private final ResourceRepository resources;
    private final UserRepository users;
    private final ResourceAuthorizationService authorization;
    private final EnterpriseAccessService access;
    public ResourceOwnershipService(ResourceRepository resources,UserRepository users,
                                    ResourceAuthorizationService authorization,EnterpriseAccessService access){
        this.resources=resources;this.users=users;this.authorization=authorization;this.access=access;
    }

    public record Owner(String id,String name,String account){}
    public record Details(String resourceId,String resourceName,String organizationId,Owner owner){}
    public record Transfer(String type,Long resourceId,Long expectedOwnerId,Long newOwnerId){}
    private BusiResourceEnum kind(String value){
        try{
            var type=BusiResourceEnum.valueOf(value.toUpperCase(Locale.ROOT));
            if(SUPPORTED.contains(type))return type;
        }catch(RuntimeException ignored){}
        throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
    }
    private ResourceEntity require(String value,Long id,boolean lock){
        var type=kind(value);
        if(id==null||id<=0)throw access.forbidden();
        var actor=EnterpriseIdentityContext.require();
        authorization.require(new BusiPerCheckDTO(id,type,AuthEnum.AUTH));
        String key=type.name().toLowerCase(Locale.ROOT);
        var resource=(lock?resources.findForUpdate(key,id):resources.findByResourceTypeAndResourceId(key,id))
                .orElseThrow(access::forbidden);
        if(resource.getOrganizationId()==null||!Objects.equals(resource.getOrganizationId(),actor.organizationId()))
            throw access.forbidden();
        if(!actor.systemAdmin()&&!actor.organizationAdmin()&&!Objects.equals(resource.getOwnerId(),actor.userId()))
            throw access.forbidden();
        return resource;
    }

    @Transactional(readOnly=true)
    public Details details(String type,Long id){
        var resource=require(type,id,false);
        var owner=resource.getOwnerId()==null?null:users.findById(resource.getOwnerId())
                .map(u->new Owner(u.getId().toString(),u.getName(),u.getAccount())).orElse(null);
        return new Details(id.toString(),resource.getName(),resource.getOrganizationId().toString(),owner);
    }

    @Transactional(readOnly=true)
    public List<Owner> candidates(String type,Long id,String keyword){
        var resource=require(type,id,false);
        String term=keyword==null?"":keyword.trim();
        if(term.length()>128)throw new IllegalArgumentException("搜索关键词过长");
        return users.ownershipCandidates(resource.getOrganizationId(),term,PageRequest.of(0,100)).stream()
                .filter(u->!Objects.equals(u.getId(),resource.getOwnerId()))
                .map(u->new Owner(u.getId().toString(),u.getName(),u.getAccount())).toList();
    }

    @Transactional
    public void transfer(Transfer request){
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        if(request==null||request.newOwnerId()==null||request.newOwnerId()<=0)throw access.forbidden();
        // Serialize against user deletion before locking the resource.
        var target=users.findByIdForUpdate(request.newOwnerId()).orElseThrow(access::forbidden);
        var resource=require(request.type(),request.resourceId(),true);
        if(!Objects.equals(resource.getOwnerId(),request.expectedOwnerId()))
            throw DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        if(!target.isEnabled()||target.isLocked()||!access.hasOrganization(target.getId(),resource.getOrganizationId()))
            throw access.forbidden();
        resource.setOwnerId(target.getId());
        resource.setUpdatedAt(System.currentTimeMillis());
        resources.saveAndFlush(resource);
    }
}
