package io.dataease.dataset.manage;


import com.fasterxml.jackson.core.type.TypeReference;
import io.dataease.api.permissions.dataset.api.ColumnPermissionsApi;
import io.dataease.api.permissions.dataset.api.RowPermissionsApi;
import io.dataease.api.permissions.dataset.dto.DataSetColumnPermissionsDTO;
import io.dataease.api.permissions.dataset.dto.DataSetRowPermissionsTreeDTO;
import io.dataease.api.permissions.dataset.dto.DatasetRowPermissionsTreeRequest;
import io.dataease.api.permissions.dataset.dto.Item;
import io.dataease.api.permissions.user.vo.UserFormVO;
import io.dataease.api.permissions.variable.dto.SysVariableValueDto;
import io.dataease.api.permissions.variable.dto.SysVariableValueItem;
import io.dataease.constant.ColumnPermissionConstants;
import io.dataease.dao.auto.entity.CoreDatasetTableField;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.enterprise.security.DataPolicySubject;
import io.dataease.engine.trans.WhereTree2Str;
import io.dataease.engine.utils.Utils;
import io.dataease.exception.DEException;
import io.dataease.result.ResultCode;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.CalParam;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.dto.FieldGroupDTO;
import io.dataease.extensions.datasource.model.SQLMeta;
import io.dataease.extensions.view.dto.ColumnPermissionItem;
import io.dataease.extensions.view.dto.ColumnPermissions;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeItem;
import io.dataease.extensions.view.dto.DatasetRowPermissionsTreeObj;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.BeanUtils;
import io.dataease.utils.JsonUtil;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class PermissionManage {

    private static final Pattern COPIED_FIELD_REFERENCE = Pattern.compile("^\\[(-?\\d+)]$");

    @Autowired(required = false)
    private RowPermissionsApi rowPermissionsApi;

    @Autowired(required = false)
    private ColumnPermissionsApi columnPermissionsApi = null;
    @Resource
    private CoreDatasetTableFieldRepository coreDatasetTableFieldRepository;
    @Resource
    private io.dataease.enterprise.repository.OrganizationRepository organizations;
    @Resource
    private io.dataease.enterprise.service.MembershipService membershipService;
    @Resource
    private io.dataease.enterprise.repository.ResourceRepository resourceCatalog;

    /**
     * Only used inside a guarded chart query. The outer QueryPolicyGuard
     * validates the committed revision and session again before publishing.
     * Never reuse a permission snapshot across requests or background tasks.
     */
    private final ThreadLocal<QueryReadState> queryReads = new ThreadLocal<>();
    private final ThreadLocal<BatchReadState> batchReads = new ThreadLocal<>();

    private record SubjectKey(DataPolicySubject subject,
                              io.dataease.enterprise.security.EnterpriseIdentityContext.Identity actor,
                              io.dataease.permission.model.LinkIdentity link) {}
    private record DatasetKey(SubjectKey subject, Long dataset) {}
    /** Batch lifetime only. Share immutable membership and exemption decisions, never
     * mutable row/column rules, DTOs, or persistence entities between workers. */
    public static final class BatchReadState {
        private final Map<DatasetKey,Boolean> exemptions = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<SubjectKey,List<Long>> roles = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<SubjectKey,List<Long>> organizations = new java.util.concurrent.ConcurrentHashMap<>();
    }
    private static final class QueryReadState {
        final Map<DatasetKey,Boolean> exemptions;
        final Map<Long,CoreDatasetTableField> policyFields = new HashMap<>();
        final Map<DatasetKey,List<DataSetColumnPermissionsDTO>> columns = new HashMap<>();
        final Map<SubjectKey,List<Long>> roles;
        final Map<SubjectKey,List<Long>> organizations;

        QueryReadState(BatchReadState batch) {
            exemptions = batch == null ? new HashMap<>() : batch.exemptions;
            roles = batch == null ? new HashMap<>() : batch.roles;
            organizations = batch == null ? new HashMap<>() : batch.organizations;
        }
    }

    @FunctionalInterface
    public interface QueryReadScope extends AutoCloseable {
        @Override void close();
    }

    public QueryReadScope openBatchReadScope(BatchReadState state) {
        if (state == null || batchReads.get() != null || queryReads.get() != null)
            throw new IllegalStateException("Invalid batch permission scope");
        batchReads.set(state);
        return batchReads::remove;
    }

    public QueryReadScope openQueryReadScope() {
        QueryReadState previous = queryReads.get();
        queryReads.set(new QueryReadState(batchReads.get()));
        return () -> {
            if (previous == null) queryReads.remove();
            else queryReads.set(previous);
        };
    }

    private SubjectKey subjectKey(DataPolicySubject subject) {
        return new SubjectKey(subject,
                io.dataease.enterprise.security.EnterpriseIdentityContext.verifiedActor(),V3UserUtil.getLink());
    }

    private boolean exempt(DataPolicySubject subject, Long dataset) {
        var scope = queryReads.get();
        if (scope == null) return subject.bypassesDataRestrictions(dataset, resourceCatalog);
        return scope.exemptions.computeIfAbsent(new DatasetKey(subjectKey(subject),dataset),
                key -> subject.bypassesDataRestrictions(dataset,resourceCatalog));
    }

    private List<Long> policyRoles(DataPolicySubject subject) {
        var scope = queryReads.get();
        if (scope == null) return membershipService.roleIds(subject.userId(),subject.organizationId());
        return scope.roles.computeIfAbsent(subjectKey(subject),
                key -> List.copyOf(membershipService.roleIds(subject.userId(),subject.organizationId())));
    }

    private List<Long> policyOrganizations(DataPolicySubject subject) {
        var scope = queryReads.get();
        if (scope == null) return organizationAncestors(subject.organizationId());
        return scope.organizations.computeIfAbsent(subjectKey(subject),
                key -> List.copyOf(organizationAncestors(subject.organizationId())));
    }

    private RowPermissionsApi getRowPermissionsApi() {

        return rowPermissionsApi;
    }

    private ColumnPermissionsApi getColumnPermissionsApi() {

        return columnPermissionsApi;
    }

    public List<DatasetTableFieldDTO> filterColumnPermissions(List<DatasetTableFieldDTO> fields, Map<String, ColumnPermissionItem> desensitizationList, Long datasetTableId, Long user) {
        List<DatasetTableFieldDTO> result = new ArrayList<>();

        Map<Long,List<ColumnPermissionItem>> restrictions = new HashMap<>();

        for (DataSetColumnPermissionsDTO dataSetColumnPermissionsDTO : columnPermissions(datasetTableId, user)) {
            ColumnPermissions columnPermissions = JsonUtil.parseObject(dataSetColumnPermissionsDTO.getPermissions(), ColumnPermissions.class);
            if (columnPermissions == null || columnPermissions.getEnable() == null) throw invalidPolicy();
            if (!columnPermissions.getEnable()) continue;
            if (columnPermissions.getColumns() == null) throw invalidPolicy();
            for (ColumnPermissionItem item : columnPermissions.getColumns()) {
                if (item == null || item.getId() == null || item.getSelected() == null) throw invalidPolicy();
                if (!item.getSelected()) continue;
                validateColumnRestriction(item);
                restrictions.computeIfAbsent(item.getId(), ignored -> new ArrayList<>()).add(item);
            }
        }

        fields.forEach(field -> {
            // User rules must not weaken organization or role restrictions.
            List<ColumnPermissionItem> effective = restrictions.getOrDefault(field.getId(),List.of());
            if (CollectionUtils.isEmpty(effective)) {
                result.add(field);
                return;
            }

            // For inherited rules use least privilege: any explicit Prohibit wins.
            if (effective.stream().anyMatch(item -> ColumnPermissionConstants.Prohibit.equals(item.getOpt()))) {
                return;
            }

            ColumnPermissionItem mask = effective.stream()
                    .filter(item -> ColumnPermissionConstants.Desensitization.equals(item.getOpt()))
                    .filter(item -> item.getDesensitizationRule().getBuiltInRule() == ColumnPermissionItem.BuiltInRule.CompleteDesensitization)
                    .findFirst().orElse(null);
            if (mask == null) {
                mask = effective.getFirst();
                var rule = mask.getDesensitizationRule();
                // Incomparable masks must not reveal more than either policy permits.
                if (effective.stream().anyMatch(item -> !Objects.equals(rule, item.getDesensitizationRule()))) return;
            }
            if (mask != null) {
                desensitizationList.put(field.getDataeaseName(), mask);
                result.add(field);
            }
        });
        Map<String, DatasetTableFieldDTO> readableFields = new HashMap<>();
        result.forEach(field -> readableFields.put(String.valueOf(field.getId()), field));
        // 单字段引用副本沿来源继承权限，防止新字段 ID 绕过禁用或脱敏。
        boolean restricted = !restrictions.isEmpty() || result.size()!=fields.size() || !desensitizationList.isEmpty();
        result.removeIf(field -> !inheritCopiedFieldPermissions(field, readableFields,
                desensitizationList, new HashSet<>()));
        if(restricted) {
            // Only the verified grammar is accepted under column restrictions.
            // Every recursive dependency must remain readable and unmasked (except direct copies).
            result.removeIf(field -> !safeDerivedField(field,readableFields,desensitizationList,new HashSet<>(),datasetTableId));
        }
        return result;
    }

    public static void validateColumnRestriction(ColumnPermissionItem item) {
        if (item == null || item.getId() == null || item.getId() <= 0
                || (!ColumnPermissionConstants.Prohibit.equals(item.getOpt())
                    && !ColumnPermissionConstants.Desensitization.equals(item.getOpt()))) {
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), "列权限规则无效");
        }
        if (ColumnPermissionConstants.Prohibit.equals(item.getOpt())) return;
        var rule = item.getDesensitizationRule();
        if (rule == null || rule.getBuiltInRule() == null)
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), "列脱敏规则无效");
        if (rule.getBuiltInRule() == ColumnPermissionItem.BuiltInRule.custom
                && (rule.getCustomBuiltInRule() == null || rule.getM() == null || rule.getN() == null
                    || rule.getM() < 1 || rule.getN() < 1 || rule.getM() > 10000 || rule.getN() > 10000
                    || (rule.getCustomBuiltInRule() == ColumnPermissionItem.CustomBuiltInRule.RetainMToN
                        && rule.getM() > rule.getN()))) {
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), "列脱敏范围无效");
        }
    }

    static boolean safeDerivedField(DatasetTableFieldDTO field,
                                    Map<String,DatasetTableFieldDTO> readable,
                                    Map<String,ColumnPermissionItem> masks,Set<Long> visiting) {
        return safeDerivedField(field,readable,masks,visiting,null);
    }

    // Chart-local calculated fields intentionally have no persisted datasetGroupId.
    // Resolve that absence only against the already authorized dataset scope; do
    // not treat arbitrary null groups as interchangeable with a real dataset.
    static boolean safeDerivedField(DatasetTableFieldDTO field,
                                    Map<String,DatasetTableFieldDTO> readable,
                                    Map<String,ColumnPermissionItem> masks,Set<Long> visiting,Long datasetId) {
        return safeDerivedField(field,readable,masks,visiting,datasetId,new int[]{0});
    }

    private static Long effectiveDataset(DatasetTableFieldDTO field,Long datasetId) {
        return field.getDatasetGroupId()==null && field.getChartId()!=null
                ? datasetId : field.getDatasetGroupId();
    }

    private static boolean safeDerivedField(DatasetTableFieldDTO field,
                                            Map<String,DatasetTableFieldDTO> readable,
                                            Map<String,ColumnPermissionItem> masks,Set<Long> visiting,Long datasetId,int[] budget) {
        // Bound the entire traversal, not just depth: a DAG can repeat the same
        // dependencies exponentially even when there is no cycle.
        if(field==null||++budget[0]>4096)return false;
        if(datasetId!=null&&!Objects.equals(datasetId,effectiveDataset(field,datasetId)))return false;
        Integer kind=field.getExtField();
        if(kind==null||Objects.equals(kind,ExtFieldConstant.EXT_NORMAL))return true;
        if(field.getId()==null||visiting.size()>=100||!visiting.add(field.getId()))return false;
        try {
            String origin=StringUtils.defaultString(field.getOriginName());
            Set<Long> references;
            boolean direct=false;
            if(Objects.equals(kind,ExtFieldConstant.EXT_CALC)){
                var verified=io.dataease.engine.utils.VerifiedFieldExpression.parse(origin);
                if(verified.isEmpty())return false;
                references=verified.get().fieldIds();direct=verified.get().directReference();
            }else if(Objects.equals(kind,ExtFieldConstant.EXT_GROUP)&&origin.matches("-?[0-9]+")){
                try{references=Set.of(Long.parseLong(origin));}catch(NumberFormatException ex){return false;}
            }else return false;
            for(Long reference:references){
                DatasetTableFieldDTO source=readable.get(reference.toString());
                if(source==null||!Objects.equals(effectiveDataset(source,datasetId),effectiveDataset(field,datasetId))
                        ||(source.getChartId()!=null&&!Objects.equals(source.getChartId(),field.getChartId()))
                        ||!safeDerivedField(source,readable,masks,visiting,datasetId,budget))return false;
                ColumnPermissionItem mask=masks.get(source.getDataeaseName());
                if(mask!=null){
                    if(!direct)return false; // transformations of masked values may reveal the original
                    if(!inheritMask(field,mask,masks))return false;
                }
            }
            return true;
        } finally {visiting.remove(field.getId());}
    }

    private static boolean inheritMask(DatasetTableFieldDTO field,ColumnPermissionItem source,
                                       Map<String,ColumnPermissionItem> masks) {
        var existing=masks.get(field.getDataeaseName());
        // Do not overwrite an explicit target mask with another mask of unknown
        // relative strength. Deny the copy when the policies conflict.
        if(existing!=null&&existing!=source&&!existing.equals(source))return false;
        masks.put(field.getDataeaseName(),source);
        return true;
    }

    private boolean inheritCopiedFieldPermissions(DatasetTableFieldDTO field,
                                                  Map<String, DatasetTableFieldDTO> readableFields,
                                                  Map<String, ColumnPermissionItem> desensitizationList,
                                                  Set<Long> visiting) {
        // 普通计算字段保持既有语义；复制接口创建的字段保留数据集归属。
        if (field.getChartId() == null || field.getDatasetGroupId() == null
                || !Objects.equals(field.getExtField(), ExtFieldConstant.EXT_CALC)) {
            return true;
        }
        Matcher matcher = COPIED_FIELD_REFERENCE.matcher(StringUtils.defaultString(field.getOriginName()));
        if (!matcher.matches()) {
            return true;
        }
        if (visiting.size() >= 100 || !visiting.add(field.getId())) {
            return false;
        }
        DatasetTableFieldDTO source = readableFields.get(matcher.group(1));
        boolean readable = source != null
                && Objects.equals(source.getDatasetGroupId(), field.getDatasetGroupId())
                && (source.getChartId() == null || Objects.equals(source.getChartId(), field.getChartId()))
                && inheritCopiedFieldPermissions(source, readableFields, desensitizationList, visiting);
        visiting.remove(field.getId());
        if (!readable) {
            return false;
        }
        ColumnPermissionItem permission = desensitizationList.get(source.getDataeaseName());
        if (permission != null) {
            return inheritMask(field,permission,desensitizationList);
        }
        return true;
    }

    private List<DataSetColumnPermissionsDTO> columnPermissions(Long datasetId, Long userId) {
        if (datasetId == null || datasetId <= 0) throw invalidPolicy();
        var subject = DataPolicySubject.resolve(userId);
        if (exempt(subject,datasetId)) return List.of();
        var scope = queryReads.get();
        if (scope == null) return loadColumnPermissions(datasetId,subject);
        return scope.columns.computeIfAbsent(new DatasetKey(subjectKey(subject),datasetId),
                key -> loadColumnPermissions(datasetId,subject));
    }

    private List<DataSetColumnPermissionsDTO> loadColumnPermissions(Long datasetId, DataPolicySubject subject) {
        if (getColumnPermissionsApi() == null) throw invalidPolicy();
        var roles=policyRoles(subject);
        var orgs=policyOrganizations(subject);
        var request = new DataSetColumnPermissionsDTO();
        request.setDatasetId(datasetId);
        request.setEnable(true);
        var rules=Objects.requireNonNull(getColumnPermissionsApi().list(request)).stream()
                .filter(rule->matchesSubject(rule.getAuthTargetType(),rule.getAuthTargetId(),subject.userId(),roles,orgs,false))
                .toList();
        TypeReference<List<Long>> type = new TypeReference<>() {};
        return rules.stream().filter(rule -> {
            // User-specific policies are not exempted by an inherited-rule whitelist.
            if ("user".equalsIgnoreCase(rule.getAuthTargetType())) return true;
            List<Long> whiteUsers = JsonUtil.parseList(rule.getWhiteListUser(), type);
            return whiteUsers == null || !whiteUsers.contains(subject.userId());
        }).toList();
    }

    public List<DataSetRowPermissionsTreeDTO> getRowPermissionsTree(Long datasetId, Long user) {
        // 获取当前数据集下，当前用户、角色、组织所有的行权限（非白名单，非禁用）
        List<DataSetRowPermissionsTreeDTO> records = rowPermissionsTree(datasetId, user);
        // 构建权限tree中的field，如果field不存在，置为null
        for (DataSetRowPermissionsTreeDTO record : records) {
            getField(record.getTree(),datasetId,0,new int[]{0});
        }
        return records;
    }

    public void applyRowPermissions(SQLMeta sqlMeta, Long datasetId, List<DatasetTableFieldDTO> fields, boolean crossDs, Map<Long, DatasourceSchemaDTO> dsMap, PluginManageApi pluginManage) {
        // 扩展查询复用当前用户的行权限，全量字段用于解析权限中的计算字段。
        List<DataSetRowPermissionsTreeDTO> rowPermissionsTree = getRowPermissionsTree(datasetId, null);
        WhereTree2Str.transFilterTrees(sqlMeta, rowPermissionsTree, fields, crossDs, dsMap, Utils.getParams(fields), null, pluginManage);
    }

    /** Compatibility entry point: caller-provided roles are never an authorization subject. */
    @Deprecated
    public List<DataSetRowPermissionsTreeDTO> getRowPermissionsTreeByRoles(Long datasetId, List<Long> roleIds) {
        return getRowPermissionsTree(datasetId, null);
    }

    public boolean bypassesDataRestrictions(Long datasetId, Long userId) {
        return exempt(DataPolicySubject.resolve(userId),datasetId);
    }

    private List<DataSetRowPermissionsTreeDTO> rowPermissionsTree(Long datasetId, Long userId) {
        List<DataSetRowPermissionsTreeDTO> datasetRowPermissions = new ArrayList<>();
        if (datasetId == null || datasetId <= 0) throw invalidPolicy();
        var subject = DataPolicySubject.resolve(userId);
        userId = subject.userId();
        if (exempt(subject,datasetId)) return datasetRowPermissions;
        Long trustedOrg = subject.organizationId();
        if (getRowPermissionsApi() == null) throw invalidPolicy();
        List<Long> roleIds=policyRoles(subject);
        Long activeRowOid=trustedOrg;
        List<Long> organizationIds=policyOrganizations(subject);
        var request=new DatasetRowPermissionsTreeRequest();
        request.setDatasetId(datasetId);
        request.setEnable(true);
        for(var rule:Objects.requireNonNull(getRowPermissionsApi().list(request))){
            if(matchesSubject(rule.getAuthTargetType(),rule.getAuthTargetId(),userId,roleIds,organizationIds,true))
                datasetRowPermissions.add(rule);
        }
        // Directory details and system variable bindings are needed only for an
        // actual system-variable policy, not every chart query.
        UserFormVO userEntity=null;
        // 若当前用户是白名单中的，则忽略permission tree
        // 若当前规则是系统变量，则替换变量
        List<DataSetRowPermissionsTreeDTO> result = new ArrayList<>();
        TypeReference<List<Long>> listTypeReference = new TypeReference<List<Long>>() {
        };
        for (DataSetRowPermissionsTreeDTO record : datasetRowPermissions) {
            List<Long> userIdList = JsonUtil.parseList(record.getWhiteListUser(), listTypeReference);
            List<Long> roleIdList = JsonUtil.parseList(record.getWhiteListRole(), listTypeReference);
            List<Long> deptIdList = JsonUtil.parseList(record.getWhiteListDept(), listTypeReference);
            boolean personal="user".equalsIgnoreCase(record.getAuthTargetType());
            if (!personal && ObjectUtils.isNotEmpty(userId) && ObjectUtils.isNotEmpty(userIdList) && userIdList.contains(userId)) {
                continue;
            }
            if (!personal && ObjectUtils.isNotEmpty(roleIds) && ObjectUtils.isNotEmpty(roleIdList) && ObjectUtils.isNotEmpty(intersectionForList(roleIds, roleIdList))) {
                continue;
            }
            if (!personal && activeRowOid != null && ObjectUtils.isNotEmpty(deptIdList)
                    && deptIdList.contains(activeRowOid)) {
                continue;
            }
            // 替换系统变量
            if (StringUtils.equalsIgnoreCase(record.getAuthTargetType(), "sysParams")) {
                DatasetRowPermissionsTreeObj tree = JsonUtil.parseObject(record.getExpressionTree(), DatasetRowPermissionsTreeObj.class);
                // Bound recursion and validate field ownership before resolving variables.
                getField(tree, datasetId, 0, new int[]{0});
                if(userEntity==null)userEntity=getRowPermissionsApi().getUserById(userId);
                if(userEntity==null)throw invalidPolicy();
                replaceSysVariables(tree, userEntity);
                record.setTree(tree);
            }
            result.add(record);
        }
        return result;
    }

    static boolean matchesSubject(String type,Long target,Long user,List<Long> roles,List<Long> orgs,boolean sysparams){
        return switch(StringUtils.defaultString(type).toLowerCase(Locale.ROOT)){
            case "user" -> Objects.equals(user,target);
            case "role" -> target!=null&&roles.contains(target);
            case "dept","org","organization" -> target!=null&&orgs.contains(target);
            case "sysparams" -> sysparams;
            default -> false;
        };
    }

    private List<Long> organizationAncestors(Long orgId) {
        Set<Long> seen = new LinkedHashSet<>();
        Long current = orgId;
        while (current != null && current != 0L) {
            if (!seen.add(current) || seen.size() > 128) throw invalidPolicy();
            current = organizations.findById(current).orElseThrow(this::invalidPolicy).getParentId();
        }
        return List.copyOf(seen);
    }

    private void replaceSysVariables(DatasetRowPermissionsTreeObj tree, UserFormVO userEntity) {
        if (ObjectUtils.isEmpty(tree) || CollectionUtils.isEmpty(tree.getItems())) {
            throw invalidPolicy();
        }
        List<DatasetRowPermissionsTreeItem> items = new ArrayList<>();
        for (DatasetRowPermissionsTreeItem item : tree.getItems()) {
            if (ObjectUtils.isEmpty(item)) {
                throw invalidPolicy();
            }
            if (StringUtils.equalsIgnoreCase(item.getType(), "tree") && ObjectUtils.isNotEmpty(item.getSubTree())) {
                replaceSysVariables(item.getSubTree(), userEntity);
                if (CollectionUtils.isNotEmpty(item.getSubTree().getItems())) {
                    items.add(item);
                }
                continue;
            }
            if (replaceSysVariableValue(userEntity, item)) {
                items.add(item);
            }
        }
        tree.setItems(items);
    }

    private boolean replaceSysVariableValue(UserFormVO userEntity, DatasetRowPermissionsTreeItem item) {
        String itemValue = item.getValue();
        if (StringUtils.isBlank(itemValue) || !(itemValue.startsWith("${") && itemValue.endsWith("}"))) {
            // Literal permission predicates are valid inside a system-parameter rule and must not
            // disappear merely because they are not variables.
            return true;
        }
        if (StringUtils.equalsIgnoreCase(itemValue, "${sysParams.userId}")) {
            assignPermissionVariable(item, itemValue, userEntity.getAccount());
            return true;
        }
        if (StringUtils.equalsIgnoreCase(itemValue, "${sysParams.userEmail}")) {
            assignPermissionVariable(item, itemValue, userEntity.getEmail());
            return true;
        }
        if (StringUtils.equalsIgnoreCase(itemValue, "${sysParams.userName}")) {
            assignPermissionVariable(item, itemValue, userEntity.getName());
            return true;
        }
        if (StringUtils.equalsIgnoreCase(itemValue, "${sysParams.userPhone}")) {
            assignPermissionVariable(item, itemValue, userEntity.getPhone());
            return true;
        }
        if (StringUtils.equalsIgnoreCase(itemValue, "${sysParams.orgName}")) {
            assignPermissionVariable(item, itemValue, userEntity.getOrgName());
            return true;
        }
        if ("in".equalsIgnoreCase(item.getTerm()) || "not in".equalsIgnoreCase(item.getTerm())) {
            for (SysVariableValueItem variable : Optional.ofNullable(userEntity.resolvedVariables()).orElse(List.of())) {
                if (variable.isValid() && Objects.equals(itemValue, "${" + variable.getVariableId() + "}")
                        && variable.getSysVariableDto() != null
                        && "text".equalsIgnoreCase(variable.getSysVariableDto().getType())) {
                    List<String> values = variable.getValueList().stream()
                            .filter(v -> variable.getVariableValueIds().contains(v.getId().toString()))
                            .map(SysVariableValueDto::getValue).toList();
                    if (values.isEmpty() || values.stream().anyMatch(StringUtils::isBlank)) throw invalidPolicy();
                    item.setResolvedPermissionValues(values);
                    return true;
                }
            }
        }
        String value = handleSysVariable(userEntity, item);
        assignPermissionVariable(item, itemValue, value);
        return true;
    }

    private void assignPermissionVariable(DatasetRowPermissionsTreeItem item, String expression, String value) {
        String resolved = requirePermissionVariable(expression, value);
        item.setTimeValue(null);
        item.setValue(resolved);
        if ("in".equalsIgnoreCase(item.getTerm()) || "not in".equalsIgnoreCase(item.getTerm()))
            item.setResolvedPermissionValues(List.of(resolved));
    }

    private String requirePermissionVariable(String expression, String value) {
        if (StringUtils.isBlank(value)) {
            // Permission evaluation is fail-closed: a missing variable must never turn into a
            // broader query by dropping the predicate.
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(),
                    "数据权限变量未配置或无有效值: " + expression);
        }
        return value;
    }

    private String handleSysVariable(UserFormVO userEntity, DatasetRowPermissionsTreeItem datasetRowPermissionsTreeItem) {
        String value = null;
        String sysVariable = datasetRowPermissionsTreeItem.getValue();
        if (StringUtils.isEmpty(sysVariable) || !(sysVariable.startsWith("${") && sysVariable.endsWith("}"))) {
            return value;
        }
        if (CollectionUtils.isEmpty(userEntity.resolvedVariables())) {
            return value;
        }
        String variableId = sysVariable.substring(2, sysVariable.length() - 1);
        for (SysVariableValueItem variable : userEntity.resolvedVariables()) {
            if (!variable.isValid()) {
                continue;
            }
            if (!variableId.equalsIgnoreCase(variable.getVariableId().toString())) {
                continue;
            }
            if (variable.getSysVariableDto().getType().equalsIgnoreCase("text")) {
                if (Arrays.asList("in", "not in").contains(datasetRowPermissionsTreeItem.getTerm())) {
                    value = String.join(",", variable.getValueList().stream().filter(sysVariableValueDto -> variable.getVariableValueIds().contains(sysVariableValueDto.getId().toString())).map(SysVariableValueDto::getValue).collect(Collectors.toList()));
                } else {
                    for (SysVariableValueDto sysVariableValueDto : variable.getValueList()) {
                        if (sysVariableValueDto.getId().equals(variable.getVariableValueId())) {
                            value = sysVariableValueDto.getValue();
                            break;
                        }
                    }
                }
            } else {
                value = variable.getVariableValue();
            }
        }

        return value;
    }

    private List<Long> intersectionForList(List<Long> list1, List<Long> list2) {
        List<Long> result = new ArrayList<>();
        for (Long id : list1) {
            if (list2.contains(id)) {
                result.add(id);
            }
        }
        return result;
    }

    public void getField(DatasetRowPermissionsTreeObj tree) {
        getField(tree,null,0,new int[]{0});
    }

    private void getField(DatasetRowPermissionsTreeObj tree,Long datasetId,int depth,int[] count) {
        if(tree==null||CollectionUtils.isEmpty(tree.getItems())||depth>32)
            throw invalidPolicy();
        for(var item:tree.getItems()){
            if(item==null||++count[0]>1000)throw invalidPolicy();
            if("tree".equalsIgnoreCase(item.getType())){
                getField(item.getSubTree(),datasetId,depth+1,count);
            }else if("item".equalsIgnoreCase(item.getType())){
                var field=selectFieldById(item.getFieldId());
                if(datasetId!=null&&(!Objects.equals(field.getDatasetGroupId(),datasetId)||field.getChartId()!=null))
                    throw invalidPolicy();
                item.setField(field);
                if (datasetId != null && (Objects.equals(field.getExtField(), ExtFieldConstant.EXT_CALC)
                        || Objects.equals(field.getExtField(), ExtFieldConstant.EXT_GROUP))) {
                    Map<Long, DatasetTableFieldDTO> trusted = new LinkedHashMap<>();
                    collectPolicyDependencies(field, datasetId, trusted, new HashSet<>(), new int[]{0});
                    item.setTrustedPolicyFields(List.copyOf(trusted.values()));
                }
            }else throw invalidPolicy();
        }
    }

    /** Validate user-supplied export predicates against readable, unmasked stored fields. */
    public void validateExportFilter(DatasetRowPermissionsTreeObj tree, Long datasetId,
                                     List<DatasetTableFieldDTO> readableFields,
                                     Map<String, ColumnPermissionItem> masks) {
        validateRowFieldReferences(tree, datasetId);
        Set<Long> filterable = readableFields.stream()
                .filter(field -> !masks.containsKey(field.getDataeaseName()))
                .map(DatasetTableFieldDTO::getId).collect(Collectors.toSet());
        requireExportFilterFields(tree, filterable);
    }

    static void requireExportFilterFields(DatasetRowPermissionsTreeObj tree, Set<Long> filterable) {
        for (var item : tree.getItems()) {
            if ("tree".equalsIgnoreCase(item.getType())) {
                requireExportFilterFields(item.getSubTree(), filterable);
            } else if (!filterable.contains(item.getFieldId())) {
                throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_no_column_permission");
            }
        }
    }

    /** Validate persisted field references without client parameters. */
    public void validateRowFieldReferences(DatasetRowPermissionsTreeObj tree, Long datasetId) {
        if (datasetId == null) throw invalidPolicy();
        getField(tree, datasetId, 0, new int[]{0});
    }

    private void collectPolicyDependencies(DatasetTableFieldDTO field, Long datasetId,
            Map<Long, DatasetTableFieldDTO> trusted, Set<Long> visiting, int[] budget) {
        if (field == null || field.getId() == null || ++budget[0] > 4096
                || !Objects.equals(field.getDatasetGroupId(), datasetId) || field.getChartId() != null
                || visiting.size() >= 100 || !visiting.add(field.getId())) throw invalidPolicy();
        try {
            if (trusted.containsKey(field.getId())) return;
            Integer kind = field.getExtField();
            if (Objects.equals(kind, ExtFieldConstant.EXT_CALC)) {
                String formula = field.getOriginName();
                var verified = io.dataease.engine.utils.VerifiedFieldExpression.parse(formula).orElseThrow(this::invalidPolicy);
                if (verified.fieldIds().isEmpty() || CollectionUtils.isNotEmpty(field.getParams()))
                    throw invalidPolicy();
                if (Pattern.compile("(?i)\\b(?:SUM|AVG|MIN|MAX|COUNT|STDDEV|VARIANCE|OVER|ROW_NUMBER|RANK|DENSE_RANK|LAG|LEAD|FIRST_VALUE|LAST_VALUE)\\s*\\(")
                        .matcher(formula).find()) throw invalidPolicy();
                for (Long id : verified.fieldIds()) {
                    var dependency = selectFieldById(id);
                    if (Objects.equals(dependency.getExtField(), ExtFieldConstant.EXT_GROUP)) throw invalidPolicy();
                    collectPolicyDependencies(dependency, datasetId, trusted, visiting, budget);
                }
            } else if (Objects.equals(kind, ExtFieldConstant.EXT_GROUP)) {
                Long id;
                try { id = Long.valueOf(field.getOriginName()); } catch (RuntimeException e) { throw invalidPolicy(); }
                var dependency = selectFieldById(id);
                if (!Objects.equals(dependency.getExtField(), ExtFieldConstant.EXT_NORMAL)) throw invalidPolicy();
                collectPolicyDependencies(dependency, datasetId, trusted, visiting, budget);
            } else if (kind != null && !Objects.equals(kind, ExtFieldConstant.EXT_NORMAL)) {
                throw invalidPolicy();
            }
            trusted.put(field.getId(), field);
        } finally {
            visiting.remove(field.getId());
        }
    }

    private DEException invalidPolicy(){
        return new DEException(ResultCode.PERMISSION_NO_ACCESS.code(),"数据权限规则无效");
    }

    private DatasetTableFieldDTO selectFieldById(Long id) {
        if (id == null) {
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), "数据权限规则缺少字段");
        }
        // Reuse only the stored metadata during this guarded request. Every caller
        // still gets a new DTO and validates dataset ownership and dependencies.
        var scope = queryReads.get();
        CoreDatasetTableField ele = scope != null
                ? scope.policyFields.get(id) : null;
        if (ele == null) {
            ele = coreDatasetTableFieldRepository.findById(id).orElse(null);
            if (scope != null && ele != null && scope.policyFields.size() < 4096) {
                scope.policyFields.put(id, ele);
            }
        }
        if (ele == null) {
            // A stale row-permission rule must fail closed. Returning null here causes
            // WhereTree2Str to silently omit the predicate and may broaden data access.
            throw new DEException(ResultCode.PERMISSION_NO_ACCESS.code(),
                    "数据权限规则引用的字段已不存在: " + id);
        }
        DatasetTableFieldDTO dto = new DatasetTableFieldDTO();
        BeanUtils.copyBean(dto, ele);
        if (StringUtils.isNotEmpty(ele.getParams())) {
            TypeReference<List<CalParam>> tokenType = new TypeReference<>() {
            };
            dto.setParams(JsonUtil.parseList(ele.getParams(), tokenType));
        }
        if (StringUtils.isNotEmpty(ele.getGroupList())) {
            TypeReference<List<FieldGroupDTO>> groupTokenType = new TypeReference<>() {
            };
            dto.setGroupList(JsonUtil.parseList(ele.getGroupList(), groupTokenType));
        }
        return dto;
    }
}
