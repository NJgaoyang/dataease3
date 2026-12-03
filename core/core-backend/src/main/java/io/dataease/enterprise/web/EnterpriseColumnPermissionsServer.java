package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.api.permissions.dataset.api.ColumnPermissionsApi;
import io.dataease.api.permissions.dataset.dto.DataSetColumnPermissionsDTO;
import io.dataease.constant.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.service.*;
import io.dataease.result.PageResult;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController("columnPermissionsServer")
@RequestMapping("/dataset/columnPermissions")
public class EnterpriseColumnPermissionsServer implements ColumnPermissionsApi {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final ColumnPolicyRepository policies;
    private final UserService users;
    private final RoleRepository roles;
    private final OrganizationRepository organizations;
    private final ResourceAuthorizationService authorization;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.EnterpriseAccessService access;

    public EnterpriseColumnPermissionsServer(ColumnPolicyRepository policies,UserService users,RoleRepository roles,
                                             OrganizationRepository organizations,ResourceAuthorizationService authorization){
        this.policies=policies;this.users=users;this.roles=roles;this.organizations=organizations;this.authorization=authorization;
    }

    @Override
    public PageResult<DataSetColumnPermissionsDTO> columnPermissions(Long datasetId,int page,int size){
        requireManage(datasetId);List<DataSetColumnPermissionsDTO> values=policies.findByDatasetIdOrderByUpdatedAtDesc(datasetId).stream().map(this::toDto).toList();
        int p=Math.max(1,page),s=Math.max(1,Math.min(size,500)),from=(int)Math.min((long)(p-1)*s,values.size()),to=(int)Math.min((long)from+s,values.size());
        return new PageResult<>(values.subList(from,to),(long)values.size(),PageRequest.of(p-1,s));
    }

    @Override @Transactional
    public void save(DataSetColumnPermissionsDTO dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(dto==null||dto.getDatasetId()==null||StringUtils.isBlank(dto.getAuthTargetType())||StringUtils.isBlank(dto.getPermissions()))throw new IllegalArgumentException("列权限参数不完整");
        requireManage(dto.getDatasetId());validateSubject(dto.getAuthTargetType(),dto.getAuthTargetId());
        ColumnPolicyEntity entity=dto.getId()==null?new ColumnPolicyEntity():policies.findById(dto.getId()).orElseThrow();
        if(entity.getId()!=null && !Objects.equals(entity.getDatasetId(),dto.getDatasetId()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        if(entity.getId()==null)entity.setId(IDUtils.snowID());entity.setDatasetId(dto.getDatasetId());entity.setEnabled(!Boolean.FALSE.equals(dto.getEnable()));
        entity.setSubjectType(normalize(dto.getAuthTargetType()));entity.setSubjectId(dto.getAuthTargetId());entity.setPermissions(dto.getPermissions());
        entity.setWhitelistUser(dto.getWhiteListUser());entity.setUpdatedAt(System.currentTimeMillis());policies.save(entity);
    }

    @Override @Transactional
    public void delete(DataSetColumnPermissionsDTO dto){
        dataPolicyRevision.bump();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());if(dto==null||dto.getId()==null)return;ColumnPolicyEntity entity=policies.findById(dto.getId()).orElseThrow();requireManage(entity.getDatasetId());policies.delete(entity);}
    @Override public DataSetColumnPermissionsDTO DataSetColumnPermissionInfo(DataSetColumnPermissionsDTO request){if(request==null||request.getId()==null)return null;ColumnPolicyEntity entity=policies.findById(request.getId()).orElse(null);if(entity==null)return null;requireManage(entity.getDatasetId());return toDto(entity);}

    @Override
    public List<DataSetColumnPermissionsDTO> list(DataSetColumnPermissionsDTO request){
        if(request==null||request.getDatasetId()==null)return List.of();
        return policies.findByDatasetIdOrderByUpdatedAtDesc(request.getDatasetId()).stream()
                .filter(p->request.getEnable()==null||p.isEnabled()==request.getEnable())
                .filter(p->StringUtils.isBlank(request.getAuthTargetType())||p.getSubjectType().equals(normalize(request.getAuthTargetType())))
                .filter(p->request.getAuthTargetIds()==null||request.getAuthTargetIds().isEmpty()||p.getSubjectId()!=null&&request.getAuthTargetIds().contains(p.getSubjectId()))
                .map(this::toDto).toList();
    }

    private DataSetColumnPermissionsDTO toDto(ColumnPolicyEntity entity){
        DataSetColumnPermissionsDTO dto=new DataSetColumnPermissionsDTO();dto.setId(entity.getId());dto.setDatasetId(entity.getDatasetId());dto.setEnable(entity.isEnabled());
        dto.setAuthTargetType(entity.getSubjectType());dto.setAuthTargetId(entity.getSubjectId());dto.setPermissions(entity.getPermissions());dto.setWhiteListUser(entity.getWhitelistUser());
        dto.setUpdateTime(entity.getUpdatedAt());dto.setAuthTargetName(subjectName(entity.getSubjectType(),entity.getSubjectId()));return dto;
    }
    private void requireManage(Long datasetId){authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));}
    private void validateSubject(String type,Long id){String t=normalize(type);if(id==null)throw new IllegalArgumentException("授权对象不能为空");if("user".equals(t))users.form(id);else if("role".equals(t)){var role=roles.findById(id).orElseThrow();if(role.getOrganizationId()!=null)access.requireOrganizationAccess(role.getOrganizationId(),false);}else if("dept".equals(t))access.requireOrganizationAccess(id,false);else throw new IllegalArgumentException("未知授权对象类型");}
    private String subjectName(String type,Long id){if(id==null)return "";if("role".equals(type))return roles.findById(id).map(RoleEntity::getName).orElse("");if("user".equals(type))return users.form(id).getName();return organizations.findById(id).map(OrganizationEntity::getName).orElse("");}
    private String normalize(String value){String v=StringUtils.defaultString(value).trim().toLowerCase(Locale.ROOT);return "organization".equals(v)||"org".equals(v)?"dept":v;}
}
