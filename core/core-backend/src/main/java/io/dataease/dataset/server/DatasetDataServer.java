package io.dataease.dataset.server;

import io.dataease.api.dataset.DatasetDataApi;
import io.dataease.api.dataset.dto.*;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.exception.DEException;
import io.dataease.enterprise.security.QueryPolicyGuard;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * @Author Junjun
 */
@RestController
@RequestMapping("datasetData")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class DatasetDataServer implements DatasetDataApi {
    @Resource
    private DatasetDataManage datasetDataManage;
    @Resource
    private QueryPolicyGuard queryPolicy;

    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService authorization;

    private void requireResource(Long id, io.dataease.constant.BusiResourceEnum type, io.dataease.constant.AuthEnum mode) {
        if (id == null || id <= 0) throw io.dataease.exception.DEException.of(
                io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
        authorization.require(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(id, type, mode));
    }

    private void requireDatasource(Long id) {
        requireResource(id, io.dataease.constant.BusiResourceEnum.DATASOURCE, io.dataease.constant.AuthEnum.USER);
    }

    private void requireDataset(Long id, io.dataease.constant.AuthEnum mode) {
        requireResource(id, io.dataease.constant.BusiResourceEnum.DATASET, mode);
    }

    private void requireDraft(DatasetGroupInfoDTO draft) {
        if (draft == null || draft.getUnion() == null || draft.getUnion().isEmpty())
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        if (draft.getId() != null && draft.getId() > 0)
            requireDataset(draft.getId(), io.dataease.constant.AuthEnum.MANAGE);
        java.util.ArrayDeque<io.dataease.api.dataset.union.UnionDTO> nodes = new java.util.ArrayDeque<>(draft.getUnion());
        while (!nodes.isEmpty()) {
            var node = nodes.removeFirst();
            if (node.getCurrentDs() == null)
                throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
            requireDatasource(node.getCurrentDs().getDatasourceId());
            if (node.getChildrenDs() != null) nodes.addAll(node.getChildrenDs());
        }
    }


    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Map<String, Object> previewData(DatasetGroupInfoDTO datasetGroupInfoDTO) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDraft(datasetGroupInfoDTO);
        var result=datasetDataManage.previewDataWithLimit(datasetGroupInfoDTO, 0, 100, datasetGroupInfoDTO.getId() != null && datasetGroupInfoDTO.getId() > 0, true);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<DatasetTableFieldDTO> tableField(DatasetTableDTO datasetTableDTO) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDatasource(datasetTableDTO.getDatasourceId());
        var result=datasetDataManage.getTableFields(datasetTableDTO);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Map<String, Object> previewSql(PreviewSqlDTO dto) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDatasource(dto.getDatasourceId());
        var result=datasetDataManage.previewSqlWithLog(dto);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    // @Override
    public Map<String, Object> previewSqlCheck(PreviewSqlDTO dto) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDatasource(dto.getDatasourceId());
        var result=datasetDataManage.previewSql(dto);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<String> getFieldEnumDs(EnumObj map) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDraft(map.getDataset());
        var result=datasetDataManage.getFieldEnumDs(map);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<String> getFieldEnum(MultFieldValuesRequest multFieldValuesRequest) {
        var snapshot=queryPolicy.capture();
        try {
            var result=datasetDataManage.getFieldEnum(multFieldValuesRequest, true);
            queryPolicy.requireCurrentScoped(snapshot,datasetDataManage.policyDatasetIds(multFieldValuesRequest.getFieldIds()));
            return result;
        } catch (DEException e) {
            throw e;
        } catch (Exception e) {
            io.dataease.utils.LogUtil.error(e);
            throw DEException.of(io.dataease.exception.ErrorCategory.INTERNAL,"i18n_error_internal");
        }
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<Map<String, Object>> getFieldEnumObj(EnumValueRequest request) throws Exception {
        var snapshot=queryPolicy.capture();
        var result=datasetDataManage.getFieldEnumObj(request);
        queryPolicy.requireCurrentScoped(snapshot,datasetDataManage.policyDatasetIds(
                java.util.Arrays.asList(request.getQueryId(),request.getDisplayId(),request.getSortId())));
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Long getDatasetCount(DatasetGroupInfoDTO datasetGroupInfoDTO) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDataset(datasetGroupInfoDTO.getId(), io.dataease.constant.AuthEnum.MANAGE);
        var result=datasetDataManage.getDatasetTotal(datasetGroupInfoDTO.getId());
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Long getDatasetTotal(DatasetGroupInfoDTO datasetGroupInfoDTO) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDataset(datasetGroupInfoDTO.getId(), io.dataease.constant.AuthEnum.READ);
        var result=datasetDataManage.getDatasetCountWithWhere(datasetGroupInfoDTO.getId());
        queryPolicy.requireCurrent(snapshot,datasetGroupInfoDTO.getId());
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<BaseTreeNodeDTO> getFieldValueTree(MultFieldValuesRequest multFieldValuesRequest) throws Exception {
        var snapshot=queryPolicy.capture();
        var result=datasetDataManage.getFieldValueTree(multFieldValuesRequest);
        queryPolicy.requireCurrentScoped(snapshot,datasetDataManage.policyDatasetIds(multFieldValuesRequest.getFieldIds()));
        return result;
    }
}
