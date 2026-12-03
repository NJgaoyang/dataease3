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

    private RowPermissionsApi getRowPermissionsApi() {

        return rowPermissionsApi;
    }

    private ColumnPermissionsApi getColumnPermissionsApi() {

        return columnPermissionsApi;
    }

    public List<DatasetTableFieldDTO> filterColumnPermissions(List<DatasetTableFieldDTO> fields, Map<String, ColumnPermissionItem> desensitizationList, Long datasetTableId, Long user) {
        List<DatasetTableFieldDTO> result = new ArrayList<>();

        List<ColumnPermissionItem> userColumnPermissionItems = new ArrayList<>();
        List<ColumnPermissionItem> inheritedColumnPermissionItems = new ArrayList<>();

        for (DataSetColumnPermissionsDTO dataSetColumnPermissionsDTO : columnPermissions(datasetTableId, user)) {
            ColumnPermissions columnPermissions = JsonUtil.parseObject(dataSetColumnPermissionsDTO.getPermissions(), ColumnPermissions.class);
            if (columnPermissions == null || !Boolean.TRUE.equals(columnPermissions.getEnable())
                    || CollectionUtils.isEmpty(columnPermissions.getColumns())) {
                continue;
            }
            List<ColumnPermissionItem> selected = columnPermissions.getColumns().stream()
                    .filter(item -> Boolean.TRUE.equals(item.getSelected()))
                    .collect(Collectors.toList());
            if (dataSetColumnPermissionsDTO.getAuthTargetType().equalsIgnoreCase("user")) {
                userColumnPermissionItems.addAll(selected);
            } else if (dataSetColumnPermissionsDTO.getAuthTargetType().equalsIgnoreCase("role")
                    || dataSetColumnPermissionsDTO.getAuthTargetType().equalsIgnoreCase("dept")) {
                inheritedColumnPermissionItems.addAll(selected);
            }
        }

        fields.forEach(field -> {
            List<ColumnPermissionItem> userItems = userColumnPermissionItems.stream()
                    .filter(item -> Objects.equals(item.getId(), field.getId())).collect(Collectors.toList());
            List<ColumnPermissionItem> inheritedItems = inheritedColumnPermissionItems.stream()
                    .filter(item -> Objects.equals(item.getId(), field.getId())).collect(Collectors.toList());

            // A user-specific rule overrides role/organization rules for the same field.
            List<ColumnPermissionItem> effective = CollectionUtils.isNotEmpty(userItems) ? userItems : inheritedItems;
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
                    .findFirst().orElse(null);
            if (mask != null) {
                desensitizationList.put(field.getDataeaseName(), mask);
                result.add(field);
            }
        });
        Map<String, DatasetTableFieldDTO> readableFields = new HashMap<>();
        result.forEach(field -> readableFields.put(String.valueOf(field.getId()), field));
        // 单字段引用副本沿来源继承权限，防止新字段 ID 绕过禁用或脱敏。
        boolean restricted = result.size()!=fields.size() || !desensitizationList.isEmpty();
        result.removeIf(field -> !inheritCopiedFieldPermissions(field, readableFields,
                desensitizationList, new HashSet<>()));
        if(restricted) {
            // Only the verified grammar is accepted under column restrictions.
            // Every recursive dependency must remain readable and unmasked (except direct copies).
            result.removeIf(field -> !safeDerivedField(field,readableFields,desensitizationList,new HashSet<>()));
        }
        return result;
    }

    static boolean safeDerivedField(DatasetTableFieldDTO field,
                                    Map<String,DatasetTableFieldDTO> readable,
                                    Map<String,ColumnPermissionItem> masks,Set<Long> visiting) {
        return safeDerivedField(field,readable,masks,visiting,new int[]{0});
    }

    private static boolean safeDerivedField(DatasetTableFieldDTO field,
                                            Map<String,DatasetTableFieldDTO> readable,
                                            Map<String,ColumnPermissionItem> masks,Set<Long> visiting,int[] budget) {
        // Bound the entire traversal, not just depth: a DAG can repeat the same
        // dependencies exponentially even when there is no cycle.
        if(field==null||++budget[0]>4096)return false;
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
                if(source==null||!Objects.equals(source.getDatasetGroupId(),field.getDatasetGroupId())
                        ||(source.getChartId()!=null&&!Objects.equals(source.getChartId(),field.getChartId()))
                        ||!safeDerivedField(source,readable,masks,visiting,budget))return false;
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
        List<DataSetColumnPermissionsDTO> datasetColumnPermissions = new ArrayList<>();
        userId = userId != null ? userId : V3UserUtil.getUid();

        if (getRowPermissionsApi() == null || getColumnPermissionsApi() == null) {
            return new ArrayList<>();
        }
        if (V3UserUtil.isSysAdmin(userId)) {
            return new ArrayList<>();
        }

        DataSetColumnPermissionsDTO dataSetColumnPermissionsDTO = new DataSetColumnPermissionsDTO();
        dataSetColumnPermissionsDTO.setDatasetId(datasetId);
        dataSetColumnPermissionsDTO.setEnable(true);
        dataSetColumnPermissionsDTO.setAuthTargetIds(Collections.singletonList(userId));
        dataSetColumnPermissionsDTO.setAuthTargetType("user");
        List<DataSetColumnPermissionsDTO> dataSetColumnPermissionsDTOS = getColumnPermissionsApi().list(dataSetColumnPermissionsDTO);
        if (dataSetColumnPermissionsDTOS != null && CollectionUtils.isNotEmpty(dataSetColumnPermissionsDTOS)) {
            datasetColumnPermissions.addAll(dataSetColumnPermissionsDTOS);
        }

        List<Long> roleIds = getRowPermissionsApi().getUserById(userId).getRoleIds().stream().map(x -> Long.valueOf(x)).collect(Collectors.toList());
        if (CollectionUtils.isNotEmpty(roleIds)) {
            // Role column policies are independent of row policies.
            // Only the user's actual role IDs determine the query scope.
            if (CollectionUtils.isNotEmpty(roleIds)) {
                dataSetColumnPermissionsDTO.setAuthTargetIds(roleIds);
                dataSetColumnPermissionsDTO.setAuthTargetType("role");
                List<DataSetColumnPermissionsDTO> roleColumnPermissionsDTOS = new ArrayList<>();
                for (DataSetColumnPermissionsDTO columnPermissionsDTO : getColumnPermissionsApi().list(dataSetColumnPermissionsDTO)) {
                    TypeReference<List<Long>> listTypeReference = new TypeReference<List<Long>>() {
                    };
                    List<Long> userIdList = JsonUtil.parseList(columnPermissionsDTO.getWhiteListUser(), listTypeReference);
                    if (CollectionUtils.isEmpty(userIdList) || !userIdList.contains(userId)) {
                        roleColumnPermissionsDTOS.add(columnPermissionsDTO);
                    }
                }
                datasetColumnPermissions.addAll(roleColumnPermissionsDTOS);
            }
        }

        // Organization-level column policies apply to the user's current/default organization.
        UserFormVO columnUser = getRowPermissionsApi().getUserById(userId);
        Long activeColumnOid = Optional.ofNullable(V3UserUtil.getUser(userId))
                .map(io.dataease.permission.model.V3BaseUser::getOid)
                .orElse(columnUser == null ? null : columnUser.getDefaultOid());
        if (activeColumnOid != null) {
            dataSetColumnPermissionsDTO.setAuthTargetIds(Collections.singletonList(activeColumnOid));
            dataSetColumnPermissionsDTO.setAuthTargetType("dept");
            List<DataSetColumnPermissionsDTO> orgColumnPermissions = getColumnPermissionsApi().list(dataSetColumnPermissionsDTO);
            if (CollectionUtils.isNotEmpty(orgColumnPermissions)) {
                TypeReference<List<Long>> listTypeReference = new TypeReference<>() {};
                for (DataSetColumnPermissionsDTO columnPermissionsDTO : orgColumnPermissions) {
                    List<Long> whiteUsers = JsonUtil.parseList(columnPermissionsDTO.getWhiteListUser(), listTypeReference);
                    if (CollectionUtils.isEmpty(whiteUsers) || !whiteUsers.contains(userId)) {
                        datasetColumnPermissions.add(columnPermissionsDTO);
                    }
                }
            }
        }
        return datasetColumnPermissions;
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

    public List<DataSetRowPermissionsTreeDTO> getRowPermissionsTreeByRoles(Long datasetId, List<Long> roleIds) {
        // 按角色获取行权限（代理管理员场景：仅代理组织的内置管理员角色，用户个人不参与匹配，不查 sysParams 级）
        List<DataSetRowPermissionsTreeDTO> records = new ArrayList<>();
        DatasetRowPermissionsTreeRequest dataSetRowPermissionsDTO = new DatasetRowPermissionsTreeRequest();
        dataSetRowPermissionsDTO.setDatasetId(datasetId);
        dataSetRowPermissionsDTO.setEnable(true);

        if (CollectionUtils.isNotEmpty(roleIds)) {
            dataSetRowPermissionsDTO.setAuthTargetIds(roleIds);
            dataSetRowPermissionsDTO.setAuthTargetType("role");
            records.addAll(getRowPermissionsApi().list(dataSetRowPermissionsDTO));
        }

        // 白名单过滤：仅按角色白名单剔除（不按用户、部门）
        List<DataSetRowPermissionsTreeDTO> result = new ArrayList<>();
        TypeReference<List<Long>> listTypeReference = new TypeReference<>() {
        };
        for (DataSetRowPermissionsTreeDTO record : records) {
            List<Long> roleIdList = JsonUtil.parseList(record.getWhiteListRole(), listTypeReference);
            if (CollectionUtils.isNotEmpty(roleIds) && CollectionUtils.isNotEmpty(roleIdList) && CollectionUtils.isNotEmpty(intersectionForList(roleIds, roleIdList))) {
                continue;
            }
            getField(record.getTree(),datasetId,0,new int[]{0});
            result.add(record);
        }
        return result;
    }

    private List<DataSetRowPermissionsTreeDTO> rowPermissionsTree(Long datasetId, Long userId) {
        List<DataSetRowPermissionsTreeDTO> datasetRowPermissions = new ArrayList<>();
        Long currentUid = V3UserUtil.getUid();
        userId = userId != null ? userId : currentUid;
        var identity = io.dataease.enterprise.security.EnterpriseIdentityContext.get();
        var link = V3UserUtil.getLink();
        if (datasetId == null || currentUid == null || !Objects.equals(userId, currentUid)
                || (link == null && (identity == null || !Objects.equals(identity.userId(), currentUid)))
                || (link != null && !Objects.equals(link.creator(), currentUid))) {
            throw invalidPolicy();
        }
        // Only an authenticated system administrator, never a share or proxy, is exempt.
        if (link == null && identity.systemAdmin() && !V3UserUtil.getProxy().isProxy()) {
            return datasetRowPermissions;
        }
        Long trustedOrg = link == null ? identity.organizationId() : link.orgId();
        var scoped = V3UserUtil.getUser(userId);
        if (trustedOrg == null || scoped == null || !Objects.equals(scoped.getOid(), trustedOrg))
            throw invalidPolicy();
        if (getRowPermissionsApi() == null) throw invalidPolicy();
        UserFormVO userEntity = getRowPermissionsApi().getUserById(userId);
        if (userEntity == null || userEntity.getRoleIds() == null) throw invalidPolicy();
        List<Long> roleIds = userEntity.getRoleIds().stream().map(x -> Long.valueOf(x)).collect(Collectors.toList());
        DatasetRowPermissionsTreeRequest dataSetRowPermissionsDTO = new DatasetRowPermissionsTreeRequest();
        dataSetRowPermissionsDTO.setDatasetId(datasetId);
        dataSetRowPermissionsDTO.setEnable(true);

        if (ObjectUtils.isNotEmpty(userId)) {
            dataSetRowPermissionsDTO.setAuthTargetIds(Collections.singletonList(userId));
            dataSetRowPermissionsDTO.setAuthTargetType("user");
            datasetRowPermissions.addAll(getRowPermissionsApi().list(dataSetRowPermissionsDTO));
        }

        if (ObjectUtils.isNotEmpty(roleIds)) {
            dataSetRowPermissionsDTO.setAuthTargetIds(roleIds);
            dataSetRowPermissionsDTO.setAuthTargetType("role");
            datasetRowPermissions.addAll(getRowPermissionsApi().list(dataSetRowPermissionsDTO));
        }

        Long activeRowOid = trustedOrg;
        List<Long> organizationIds = organizationAncestors(activeRowOid);
        if (!organizationIds.isEmpty()) {
            dataSetRowPermissionsDTO.setAuthTargetIds(organizationIds);
            dataSetRowPermissionsDTO.setAuthTargetType("dept");
            datasetRowPermissions.addAll(getRowPermissionsApi().list(dataSetRowPermissionsDTO));
        }

        dataSetRowPermissionsDTO.setAuthTargetIds(null);
        dataSetRowPermissionsDTO.setAuthTargetType("sysParams");
        datasetRowPermissions.addAll(getRowPermissionsApi().list(dataSetRowPermissionsDTO));

        // 若当前用户是白名单中的，则忽略permission tree
        // 若当前规则是系统变量，则替换变量
        List<DataSetRowPermissionsTreeDTO> result = new ArrayList<>();
        TypeReference<List<Long>> listTypeReference = new TypeReference<List<Long>>() {
        };
        for (DataSetRowPermissionsTreeDTO record : datasetRowPermissions) {
            List<Long> userIdList = JsonUtil.parseList(record.getWhiteListUser(), listTypeReference);
            List<Long> roleIdList = JsonUtil.parseList(record.getWhiteListRole(), listTypeReference);
            List<Long> deptIdList = JsonUtil.parseList(record.getWhiteListDept(), listTypeReference);
            if (ObjectUtils.isNotEmpty(userId) && ObjectUtils.isNotEmpty(userIdList) && userIdList.contains(userId)) {
                continue;
            }
            if (ObjectUtils.isNotEmpty(roleIds) && ObjectUtils.isNotEmpty(roleIdList) && ObjectUtils.isNotEmpty(intersectionForList(roleIds, roleIdList))) {
                continue;
            }
            if (activeRowOid != null && ObjectUtils.isNotEmpty(deptIdList)
                    && deptIdList.contains(activeRowOid)) {
                continue;
            }
            // 替换系统变量
            if (StringUtils.equalsIgnoreCase(record.getAuthTargetType(), "sysParams")) {
                DatasetRowPermissionsTreeObj tree = JsonUtil.parseObject(record.getExpressionTree(), DatasetRowPermissionsTreeObj.class);
                // Bound recursion and validate field ownership before resolving variables.
                getField(tree, datasetId, 0, new int[]{0});
                replaceSysVariables(tree, userEntity);
                record.setTree(tree);
            }
            result.add(record);
        }
        return result;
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
        CoreDatasetTableField ele = coreDatasetTableFieldRepository.findById(id).orElse(null);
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
