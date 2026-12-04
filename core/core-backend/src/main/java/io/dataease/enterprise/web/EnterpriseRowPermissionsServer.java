package io.dataease.enterprise.web;

import io.dataease.api.permissions.auth.dto.*;
import io.dataease.api.permissions.auth.vo.SubjectNode;
import io.dataease.api.permissions.dataset.api.RowPermissionsApi;
import io.dataease.api.permissions.dataset.dto.*;
import io.dataease.api.permissions.user.vo.UserFormVO;
import io.dataease.constant.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.service.*;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj;
import io.dataease.result.PageResult;
import io.dataease.utils.*;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController("rowPermissionsServer")
@RequestMapping("/dataset/rowPermissions")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseRowPermissionsServer implements RowPermissionsApi {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    private final RowPolicyRepository policies;
    private final UserService users;
    private final RoleRepository roles;
    private final OrganizationRepository organizations;
    private final ResourceAuthorizationService authorization;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.EnterpriseAccessService access;
    @jakarta.annotation.Resource
    private io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository policyFields;
    @jakarta.annotation.Resource
    private SysVariableRepository variables;
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private io.dataease.dataset.manage.PermissionManage permissionManage;

    public EnterpriseRowPermissionsServer(RowPolicyRepository policies, UserService users, RoleRepository roles,
                                          OrganizationRepository organizations, ResourceAuthorizationService authorization) {
        this.policies=policies;this.users=users;this.roles=roles;this.organizations=organizations;this.authorization=authorization;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    @Override
    public PageResult<DataSetRowPermissionsTreeDTO> rowPermissions(Long datasetId,int page,int size){
        requireManage(datasetId);
        List<DataSetRowPermissionsTreeDTO> values=policies.findByDatasetIdOrderByUpdatedAtDesc(datasetId).stream().map(this::toDto).toList();
        int p=Math.max(1,page),s=Math.max(1,Math.min(size,500)),from=(int)Math.min((long)(p-1)*s,values.size()),to=(int)Math.min((long)from+s,values.size());
        return new PageResult<>(values.subList(from,to),(long)values.size(),PageRequest.of(p-1,s));
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    @Override @Transactional
    public void save(DataSetRowPermissionsTreeDTO dto){
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(dto==null||dto.getDatasetId()==null||StringUtils.isBlank(dto.getAuthTargetType()))throw new IllegalArgumentException("行权限参数不完整");
        requireManage(dto.getDatasetId());dataPolicyRevision.bumpDataset(dto.getDatasetId());validateSubject(dto.getAuthTargetType(),dto.getAuthTargetId());
        RowPolicyEntity entity=dto.getId()==null?new RowPolicyEntity():policies.findById(dto.getId()).orElseThrow();
        if(entity.getId()!=null && !Objects.equals(entity.getDatasetId(),dto.getDatasetId()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        if(entity.getId()==null)entity.setId(IDUtils.snowID());
        entity.setDatasetId(dto.getDatasetId());entity.setEnabled(!Boolean.FALSE.equals(dto.getEnable()));
        entity.setSubjectType(normalize(dto.getAuthTargetType()));entity.setSubjectId(dto.getAuthTargetId());
        String expression=StringUtils.isNotBlank(dto.getExpressionTree())?dto.getExpressionTree():String.valueOf(JsonUtil.toJSONString(dto.getTree()));
        if(StringUtils.isBlank(expression)||"null".equals(expression))throw new IllegalArgumentException("行权限表达式不能为空");
        if (expression.length() > 262144) throw new IllegalArgumentException("行权限表达式过大");
        DatasetRowPermissionsTreeObj parsed = JsonUtil.parseObject(expression, DatasetRowPermissionsTreeObj.class);
        validateTree(parsed, dto.getDatasetId(), "sysparams".equals(normalize(dto.getAuthTargetType())), 0, new int[]{0});
        permissionManage.validateRowFieldReferences(parsed, dto.getDatasetId());
        validateWhitelist("user", dto.getWhiteListUser());
        validateWhitelist("role", dto.getWhiteListRole());
        validateWhitelist("dept", dto.getWhiteListDept());
        entity.setExpressionTree(expression);entity.setWhitelistUser(dto.getWhiteListUser());entity.setWhitelistRole(dto.getWhiteListRole());
        entity.setWhitelistOrg(dto.getWhiteListDept());entity.setExportData(dto.isExportData());entity.setUpdatedAt(System.currentTimeMillis());
        policies.save(entity);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    @Override @Transactional
    public void delete(DataSetRowPermissionsTreeDTO dto){
        dataPolicyRevision.lockCurrent();
        access.requireFreshActor(io.dataease.enterprise.security.EnterpriseIdentityContext.require());
        if(dto==null||dto.getId()==null)return;RowPolicyEntity entity=policies.findById(dto.getId()).orElseThrow();requireManage(entity.getDatasetId());dataPolicyRevision.bumpDataset(entity.getDatasetId());policies.delete(entity);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    @Override
    public List<Item> authObjs(Long datasetId,String type){
        requireManage(datasetId);
        String subject=normalize(type);Set<Long> ids=new LinkedHashSet<>();
        policies.findByDatasetIdAndSubjectType(datasetId,subject).stream().map(RowPolicyEntity::getSubjectId).filter(Objects::nonNull).forEach(ids::add);
        return ids.stream().map(id->item(subject,id)).filter(Objects::nonNull).toList();
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    @Override public DataSetRowPermissionsTreeDTO dataSetRowPermissionInfo(DataSetRowPermissionsTreeDTO request){if(request==null||request.getId()==null)return null;RowPolicyEntity entity=policies.findById(request.getId()).orElse(null);if(entity==null)return null;requireManage(entity.getDatasetId());return toDto(entity);}
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    @Override public List<UserFormVO> whiteListUsers(WhiteListUsersRequest request){
        if(request==null||request.getDatasetId()==null)throw access.forbidden();
        requireManage(request.getDatasetId());
        return users.visibleUsers(null).stream().map(u->users.form(u.getId())).toList();
    }
    @Override public UserFormVO getUserById(Long id){return users.policyForm(id);}

    @Override
    public List<DataSetRowPermissionsTreeDTO> list(DatasetRowPermissionsTreeRequest request){
        if(request==null||request.getDatasetId()==null)return List.of();
        var candidates=StringUtils.isBlank(request.getAuthTargetType())
                ?policies.findByDatasetIdOrderByUpdatedAtDesc(request.getDatasetId())
                :policies.findByDatasetIdAndSubjectType(request.getDatasetId(),normalize(request.getAuthTargetType()));
        return candidates.stream().sorted(java.util.Comparator.comparingLong(RowPolicyEntity::getUpdatedAt).reversed())
                .filter(p->request.getEnable()==null||p.isEnabled()==request.getEnable())
                .filter(p->StringUtils.isBlank(request.getAuthTargetType())||p.getSubjectType().equals(normalize(request.getAuthTargetType())))
                .filter(p->request.getAuthTargetIds()==null||p.getSubjectId()!=null&&request.getAuthTargetIds().contains(p.getSubjectId()))
                .map(policy -> toDto(policy, false)).toList();
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    @Override
    public List<SubjectNode> subjectTree(PermissionSubjectRequest request){
        if(request==null||request.getDatasetId()==null)
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        requireManage(request.getDatasetId());
        String type=request.getType()==1?"role":request.getType()==2?"dept":"user";
        String keyword=request==null?null:request.getKeyword();
        Long org=EnterpriseIdentityContext.require().organizationId();
        if("role".equals(type))return roles.findByOrganizationIdOrderByBuiltInDescNameAsc(org).stream()
                .filter(r->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(r.getName(),keyword))
                .map(r->new SubjectNode(r.getId(),org,r.getName(),1)).toList();
        if("dept".equals(type)||"org".equals(type))return organizations.findAll().stream()
                .filter(o->io.dataease.enterprise.security.EnterpriseIdentityContext.require().systemAdmin()||access.isDescendantOrSelf(o.getId(),org))
                .filter(o->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(o.getName(),keyword))
                .map(o->new SubjectNode(o.getId(),org,o.getName(),2)).toList();
        return users.visibleUsers(null).stream().filter(u->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword))
                .map(u->new SubjectNode(u.getId(),org,u.getName(),0)).toList();
    }

    private DataSetRowPermissionsTreeDTO toDto(RowPolicyEntity entity){
        return toDto(entity, true);
    }

    private DataSetRowPermissionsTreeDTO toDto(RowPolicyEntity entity, boolean includeSubjectName){
        DataSetRowPermissionsTreeDTO dto=new DataSetRowPermissionsTreeDTO();dto.setId(entity.getId());dto.setDatasetId(entity.getDatasetId());dto.setEnable(entity.isEnabled());
        dto.setAuthTargetType(entity.getSubjectType());dto.setAuthTargetId(entity.getSubjectId());dto.setExpressionTree(entity.getExpressionTree());
        dto.setWhiteListUser(entity.getWhitelistUser());dto.setWhiteListRole(entity.getWhitelistRole());dto.setWhiteListDept(entity.getWhitelistOrg());
        dto.setExportData(entity.isExportData());dto.setUpdateTime(entity.getUpdatedAt());dto.setTree(JsonUtil.parseObject(entity.getExpressionTree(),DatasetRowPermissionsTreeObj.class));
        if(includeSubjectName)dto.setAuthTargetName(subjectName(entity.getSubjectType(),entity.getSubjectId()));return dto;
    }
    private void validateWhitelist(String type, String json) {
        if (StringUtils.isBlank(json)) return;
        if (json.length() > 65536) throw new IllegalArgumentException("白名单过大");
        List<Long> ids = JsonUtil.parseList(json, new com.fasterxml.jackson.core.type.TypeReference<List<Long>>() {});
        if (ids == null || ids.size() > 1000) throw new IllegalArgumentException("白名单无效");
        for (Long id : new LinkedHashSet<>(ids)) validateSubject(type, id);
    }

    private void validateTree(DatasetRowPermissionsTreeObj tree, Long datasetId, boolean systemVariable, int depth, int[] count) {
        if (tree == null || tree.getItems() == null || tree.getItems().isEmpty() || depth > 32)
            throw new IllegalArgumentException("行权限表达式无效");
        io.dataease.engine.utils.Utils.transLogic(tree.getLogic());
        for (var item : tree.getItems()) {
            if (item == null || ++count[0] > 1000) throw new IllegalArgumentException("行权限表达式过大");
            if ("tree".equalsIgnoreCase(item.getType())) {
                validateTree(item.getSubTree(), datasetId, systemVariable, depth + 1, count);
                continue;
            }
            if (!"item".equalsIgnoreCase(item.getType()) || item.getFieldId() == null)
                throw new IllegalArgumentException("行权限字段无效");
            var field = policyFields.findById(item.getFieldId()).orElseThrow(() -> new IllegalArgumentException("行权限字段不存在"));
            if (!Objects.equals(field.getDatasetGroupId(), datasetId) || field.getChartId() != null)
                throw new IllegalArgumentException("行权限字段不属于数据集");
            if ("enum".equalsIgnoreCase(item.getFilterType())) {
                if (item.getEnumValue() == null || item.getEnumValue().isEmpty() || item.getEnumValue().size() > 1000
                        || item.getEnumValue().stream().anyMatch(Objects::isNull))
                    throw new IllegalArgumentException("行权限枚举值无效");
                continue;
            }
            if (!"logic".equalsIgnoreCase(item.getFilterType()) || StringUtils.isBlank(item.getTerm())
                    || StringUtils.isBlank(io.dataease.engine.utils.Utils.transFilterTerm(item.getTerm())))
                throw new IllegalArgumentException("行权限操作符无效");
            String value = item.getValue();
            if (Set.of("null", "not_null", "empty", "not_empty").contains(item.getTerm())) continue;
            if (value == null || value.length() > 32768) throw new IllegalArgumentException("行权限值无效");
            if (value.startsWith("${") && value.endsWith("}")) {
                if (!systemVariable) throw new IllegalArgumentException("系统变量只能用于系统变量规则");
                String key = value.substring(2, value.length() - 1);
                if (Set.of("sysParams.userId","sysParams.userEmail","sysParams.userName","sysParams.userPhone","sysParams.orgName").contains(key)) continue;
                try {
                    if (variables.existsById(Long.valueOf(key))) continue;
                } catch (NumberFormatException ignored) { }
                throw new IllegalArgumentException("行权限系统变量不存在");
            }
        }
    }

    private void requireManage(Long datasetId){authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));authorization.requireReferenceOrganization(BusiResourceEnum.DATASET,datasetId,io.dataease.enterprise.security.EnterpriseIdentityContext.require().organizationId());}
    private void validateSubject(String type,Long id){String t=normalize(type);if("sysparams".equals(t))return;if(id==null)throw new IllegalArgumentException("授权对象不能为空");Long org=io.dataease.enterprise.security.EnterpriseIdentityContext.require().organizationId();if("user".equals(t)){access.requireUser(id);if(!access.hasOrganization(id,org))throw access.forbidden();}else if("role".equals(t)){var role=roles.findById(id).orElseThrow();if(role.getOrganizationId()!=null&&!Objects.equals(role.getOrganizationId(),org))throw access.forbidden();}else if("dept".equals(t)||"org".equals(t)){if(!access.isDescendantOrSelf(org,id))throw access.forbidden();}else throw new IllegalArgumentException("未知授权对象类型");}
    private Item item(String type,Long id){Item item=new Item();item.setId(id);if("role".equals(type))item.setName(roles.findById(id).map(RoleEntity::getName).orElse(null));else if("user".equals(type)){UserFormVO u=users.form(id);item.setName(u.getName());item.setAccount(u.getAccount());}else item.setName(organizations.findById(id).map(OrganizationEntity::getName).orElse(null));return item.getName()==null?null:item;}
    private String subjectName(String type,Long id){if(id==null)return "系统变量";if("role".equals(type))return roles.findById(id).map(RoleEntity::getName).orElse("");if("user".equals(type))return users.form(id).getName();return organizations.findById(id).map(OrganizationEntity::getName).orElse("");}
    private String normalize(String value){String v=StringUtils.defaultString(value).trim().toLowerCase(Locale.ROOT);return "organization".equals(v)||"org".equals(v)?"dept":v;}
}
