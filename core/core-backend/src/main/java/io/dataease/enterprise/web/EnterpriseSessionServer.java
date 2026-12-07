package io.dataease.enterprise.web;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.result.PageResult;
import io.dataease.auth.vo.TokenVO;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/enterprise/session")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseSessionServer {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.service.AuthenticationService authentication;
    @jakarta.annotation.Resource
    private DataPolicyRevision dataPolicyRevision;
    private final UserSessionRepository sessions;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final OrgMemberRepository orgMembers;
    private final EnterpriseJwtService jwt;
    private final EnterpriseAccessService access;

    public EnterpriseSessionServer(UserSessionRepository sessions,UserRepository users,
                                   OrganizationRepository organizations,OrgMemberRepository orgMembers,
                                   EnterpriseJwtService jwt,EnterpriseAccessService access){
        this.sessions=sessions;this.users=users;this.organizations=organizations;this.orgMembers=orgMembers;this.jwt=jwt;this.access=access;
    }

    @GetMapping("/page/{page}/{size}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public PageResult<SessionView> page(@PathVariable int page,@PathVariable int size){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        int p=Math.max(1,page),z=Math.max(1,Math.min(size,500));
        var paging=PageRequest.of(p-1,z,org.springframework.data.domain.Sort.by(
                org.springframework.data.domain.Sort.Order.desc("createdAt"),
                org.springframework.data.domain.Sort.Order.desc("id")));
        Set<Long> orgIds=new HashSet<>();
        if(!actor.systemAdmin()&&actor.organizationAdmin()){
            for(var member:orgMembers.findByUserId(actor.userId()))
                if(access.isDescendantOrSelf(member.getOrganizationId(),actor.organizationId()))
                    orgIds.add(member.getOrganizationId());
        }
        if(paging.getOffset()>Integer.MAX_VALUE){
            long total=actor.systemAdmin()?sessions.count():orgIds.isEmpty()?sessions.countByUserId(actor.userId())
                    :sessions.countVisible(actor.userId(),orgIds);
            return new PageResult<>(List.of(),total,paging);
        }
        var result=actor.systemAdmin()?sessions.findAll(paging):orgIds.isEmpty()?sessions.findByUserId(actor.userId(),paging)
                :sessions.visible(actor.userId(),orgIds,paging);
        var ids=result.getContent().stream().map(UserSessionEntity::getUserId).collect(java.util.stream.Collectors.toSet());
        Map<Long,String> names=new HashMap<>();
        users.findAllById(ids).forEach(user->names.put(user.getId(),user.getName()));
        return new PageResult<>(result.getContent().stream().map(session->view(session,names)).toList(),result.getTotalElements(),paging);
    }

    @DeleteMapping("/{sessionId}")
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void revoke(@PathVariable String sessionId){
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        UserSessionEntity session=sessions.findById(sessionId).orElseThrow();
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(!actor.systemAdmin()&&!Objects.equals(actor.userId(),session.getUserId()))
            access.requireOrganizationAccess(session.getOrganizationId(),true);
        jwt.revoke(sessionId);
    }

    @GetMapping("/organizations")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<OrganizationView> organizations(){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        java.util.stream.Stream<OrganizationEntity> stream;
        if(actor.systemAdmin()){
            stream=organizations.findAll().stream();
        }else{
            Set<Long> ids=new LinkedHashSet<>();
            orgMembers.findByUserId(actor.userId()).forEach(m->ids.add(m.getOrganizationId()));
            stream=ids.stream().map(organizations::findById).flatMap(Optional::stream);
        }
        return stream.sorted(Comparator.comparingInt(OrganizationEntity::getSortOrder).thenComparing(OrganizationEntity::getName))
                .map(o->new OrganizationView(o.getId(),o.getName(),Objects.equals(o.getId(),actor.organizationId()))).toList();
    }

    @PostMapping("/switch-org/{orgId}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public TokenVO switchOrganization(@PathVariable Long orgId){
        EnterpriseJwtService.IssuedToken issued=authentication.switchOrganization(orgId);
        return new TokenVO(issued.token(),issued.expiresAt());
    }

    @PostMapping("/user/{userId}/revoke-all")
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void revokeUser(@PathVariable Long userId){
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        UserEntity user=users.findById(userId).orElseThrow();
        if(actor.systemAdmin()||Objects.equals(actor.userId(),userId)){
            jwt.revokeUser(userId);
        }else{
            // Organization admins can revoke sessions only within their active
            // organization, not every session of a shared account.
            access.requireOrganizationAccess(actor.organizationId(),true);
            if(!access.hasOrganization(user.getId(),actor.organizationId()))throw access.forbidden();
            jwt.revokeOrganization(userId,actor.organizationId());
        }
    }

    private SessionView view(UserSessionEntity s,Map<Long,String> names){return new SessionView(s.getId(),s.getUserId(),names.getOrDefault(s.getUserId(),""),s.getOrganizationId(),s.getCreatedAt(),s.getExpiresAt(),s.getRevokedAt(),s.getRemoteIp(),s.getUserAgent());}
    public record SessionView(String id,Long userId,String userName,Long organizationId,long createdAt,long expiresAt,Long revokedAt,String remoteIp,String userAgent){}
    public record OrganizationView(Long id,String name,boolean current){}
}

