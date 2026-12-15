package io.dataease.dataset.server;


import io.dataease.api.dataset.DatasetTreeApi;
import io.dataease.api.dataset.dto.DataSetExportRequest;
import io.dataease.api.dataset.dto.DatasetNodeDTO;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.dataset.vo.DataSetBarVO;
import io.dataease.constant.LogOT;
import io.dataease.constant.LogST;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.constant.XpackSettingConstants;
import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.exportCenter.manage.ExportCenterDownLoadManage;
import io.dataease.exportCenter.manage.ExportCenterManage;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.view.dto.*;
import io.dataease.log.DeLog;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.BusiNodeVO;
import io.dataease.model.ResourceDeleteRequest;
import io.dataease.resource.RootFolderCreatePermissionManage;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


import java.util.*;


@RestController
@RequestMapping("datasetTree")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class DatasetTreeServer implements DatasetTreeApi {
    @Resource
    private DatasetGroupManage datasetGroupManage;
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService resourceAuthorization;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;

    private void requireDataset(Long id, io.dataease.constant.AuthEnum permission) {
        resourceAuthorization.require(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(id,
                BusiResourceEnum.DATASET, permission));
    }

    @Resource
    private io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository coreDatasetGroupRepository;
    @Resource
    private RootFolderCreatePermissionManage rootFolderCreatePermissionManage;
    @Resource
    private ExportCenterManage exportCenterManage;
    @Resource
    private ExportCenterDownLoadManage exportCenterDownLoadManage;


    @DeLog(id = "#p0.id", ot = LogOT.MODIFY, st = LogST.DATASET)
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    public DatasetGroupInfoDTO save(DatasetGroupInfoDTO datasetNodeDTO) throws Exception {
        if (datasetNodeDTO == null || Boolean.TRUE.equals(datasetNodeDTO.getOrgRoot()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        if (datasetNodeDTO.getId() != null) requireDataset(datasetNodeDTO.getId(), io.dataease.constant.AuthEnum.MANAGE);
        if (datasetNodeDTO.getId() == null) {
            rootFolderCreatePermissionManage.check(datasetNodeDTO.getPid(), BusiResourceEnum.DATASET);
        } else if (datasetNodeDTO.getPid() != null) {
            var saved = coreDatasetGroupRepository.findById(datasetNodeDTO.getId()).orElseThrow(() ->
                    io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,
                            "i18n_error_not_found"));
            if (!Objects.equals(saved.getPid(), datasetNodeDTO.getPid())) {
                rootFolderCreatePermissionManage.check(datasetNodeDTO.getPid(), BusiResourceEnum.DATASET);
            }
        }
        return datasetGroupManage.save(datasetNodeDTO, false, true);
    }

    @DeLog(id = "#p0.id", ot = LogOT.MODIFY, st = LogST.DATASET)
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    public DatasetNodeDTO rename(DatasetGroupInfoDTO dto) throws Exception {
        requireDataset(dto.getId(), io.dataease.constant.AuthEnum.MANAGE);
        if (Boolean.TRUE.equals(dto.getOrgRoot())) {
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        }
        return datasetGroupManage.renamePersisted(dto);
    }

    @DeLog(id = "#p0.id", pid = "#p0.pid", ot = LogOT.CREATE, st = LogST.DATASET)
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    public DatasetNodeDTO create(DatasetGroupInfoDTO dto) throws Exception {
        if(dto==null||dto.getId()!=null||Boolean.TRUE.equals(dto.getOrgRoot()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        rootFolderCreatePermissionManage.check(dto.getPid(), BusiResourceEnum.DATASET);
        return datasetGroupManage.save(dto, false, true);
    }

    @DeLog(id = "#p0.id", ot = LogOT.MODIFY, st = LogST.DATASET)
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    public DatasetNodeDTO move(DatasetGroupInfoDTO dto) throws Exception {
        if (dto == null || dto.getId() == null || dto.getPid() == null || Boolean.TRUE.equals(dto.getOrgRoot()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        requireDataset(dto.getId(), io.dataease.constant.AuthEnum.MANAGE);
        rootFolderCreatePermissionManage.check(dto.getPid(), BusiResourceEnum.DATASET);
        return datasetGroupManage.move(dto);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    public boolean perDelete(Long id) {
        requireDataset(id, io.dataease.constant.AuthEnum.MANAGE);
        return datasetGroupManage.perDelete(id);
    }

    @DeLog(id = "#p0.id", ot = LogOT.DELETE, st = LogST.DATASET)
    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.MANAGE)
    @org.springframework.transaction.annotation.Transactional(rollbackFor=Exception.class)
    public void delete(ResourceDeleteRequest request) {
        if(request==null||request.getId()==null||Boolean.TRUE.equals(request.getRootOrgNode()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        requireDataset(request.getId(), io.dataease.constant.AuthEnum.MANAGE);
        if(!coreDatasetGroupRepository.existsById(request.getId()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        resourceAuthorization.requireDeleteSubtree(BusiResourceEnum.DATASET,request.getId(),pid->
                coreDatasetGroupRepository.findAll((root,query,cb)->cb.equal(root.get("pid"),pid))
                        .stream().map(io.dataease.dao.auto.entity.CoreDatasetGroup::getId).toList());
        datasetGroupManage.delete(request.getId(), false);
    }


    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public List<BusiNodeVO> tree(BusiNodeRequest request) {
        return datasetGroupManage.tree(request);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public DataSetBarVO barInfo(Long id) {
        requireDataset(id, io.dataease.constant.AuthEnum.READ);
        return datasetGroupManage.queryBarInfo(id);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public DatasetGroupInfoDTO get(Long id) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDataset(id, io.dataease.constant.AuthEnum.READ);
        var result=datasetGroupManage.getDatasetGroupInfoDTO(id, "preview");
        if(result!=null&&!resourceAuthorization.check(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(
                id,BusiResourceEnum.DATASET,io.dataease.constant.AuthEnum.MANAGE))){
            result.setInfo(null);
            result.setUnion(null);
            result.setUnionSql(null);
            result.setSql(null);
        }
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public DatasetGroupInfoDTO details(Long id) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDataset(id, io.dataease.constant.AuthEnum.MANAGE);
        var result=datasetGroupManage.getDetail(id);
        queryPolicy.requireCurrent(snapshot,id);
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public List<DatasetTableDTO> panelGetDsDetails(List<Long> ids) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDatasetBatch(ids);
        var result=datasetGroupManage.getDetail(ids);
        queryPolicy.requireCurrentScoped(snapshot,ids.stream().distinct().toList());
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public List<SqlVariableDetails> getSqlParams(List<Long> ids) throws Exception {
        var snapshot=queryPolicy.capture();
        if(ids==null||ids.isEmpty()) {
            queryPolicy.requireCurrent(snapshot);
            return List.of();
        }
        requireDatasetBatch(ids);
        var result=datasetGroupManage.getSqlParams(ids);
        queryPolicy.requireCurrentScoped(snapshot,ids.stream().distinct().toList());
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public List<DatasetTableDTO> detailWithPerm(List<Long> ids) throws Exception {
        var snapshot=queryPolicy.capture();
        requireDatasetBatch(ids);
        var result=datasetGroupManage.getDetailWithPerm(ids);
        queryPolicy.requireCurrentScoped(snapshot,ids.stream().distinct().toList());
        return result;
    }

    private void requireDatasetBatch(List<Long> ids){
        if(ids==null||ids.size()>200||ids.stream().anyMatch(id->id==null||id<=0))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        ids.stream().distinct().forEach(id->requireDataset(id,io.dataease.constant.AuthEnum.READ));
    }

    @Override
    // Menus only grant entry. The dataset itself carries the independent export permission.
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ)
    public void exportDataset(DataSetExportRequest request, HttpServletResponse response) throws Exception {
        boolean embeddedSyncExport = request.isDataEaseBi() && !StringUtils.equalsIgnoreCase(
                exportCenterManage.singleValue(XpackSettingConstants.EMBEDDED_EXPORT_MODE), "async");
        var snapshot = embeddedSyncExport ? queryPolicy.capture() : null;
        requireDataset(request.getId(), io.dataease.constant.AuthEnum.EXPORT);
        if (embeddedSyncExport) {
            exportCenterDownLoadManage.downloadDataset(request, response, snapshot);
        } else {
            exportCenterManage.addTask(request.getId(), "dataset", request);
        }
    }

}
