package io.dataease.dataset.server;

import io.dataease.api.dataset.DatasetTableApi;
import io.dataease.api.dataset.dto.MultFieldValuesRequest;
import io.dataease.api.dataset.engine.SQLFunctionDTO;
import io.dataease.api.dataset.engine.SQLFunctionsEnum;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.dataset.manage.DatasetTableFieldManage;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * @Author Junjun
 */
@RestController
@RequestMapping("datasetField")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class DatasetFieldServer implements DatasetTableApi {
    @Resource
    private DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private DatasetDataManage datasetDataManage;
    @Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard guard;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;
    @Resource
    private io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository fieldRepository;

    private io.dataease.dao.auto.entity.CoreDatasetTableField existing(Long id) {
        if(id==null)throw denied();
        return fieldRepository.findById(id).orElseThrow(this::denied);
    }
    private io.dataease.exception.DEException denied(){return io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");}
    private void dataset(Long id,io.dataease.constant.AuthEnum mode){guard.dataset(id,mode);}
    private void authorizeField(io.dataease.dao.auto.entity.CoreDatasetTableField field,boolean write){
        if(field.getChartId()!=null){
            if(write)guard.editableChart(field.getChartId());
            else guard.chart(field.getChartId(),"core",io.dataease.constant.AuthEnum.READ);
        }
        if(field.getDatasetGroupId()!=null)dataset(field.getDatasetGroupId(),write?io.dataease.constant.AuthEnum.MANAGE:io.dataease.constant.AuthEnum.READ);
        else if(field.getChartId()==null)throw denied();
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public DatasetTableFieldDTO save(DatasetTableFieldDTO datasetTableFieldDTO) throws Exception {
        if(datasetTableFieldDTO==null||datasetTableFieldDTO.getId()==null||datasetTableFieldDTO.getChartId()==null)throw denied();
        var chart=guard.editableChart(datasetTableFieldDTO.getChartId());
        if(chart.tableId()!=null)dataset(chart.tableId(),io.dataease.constant.AuthEnum.READ);
        var old=fieldRepository.findById(datasetTableFieldDTO.getId());
        if(old.isPresent()){
            if(!java.util.Objects.equals(old.get().getChartId(),datasetTableFieldDTO.getChartId()))throw denied();
            authorizeField(old.get(),true);
        }
        if(datasetTableFieldDTO.getDatasetGroupId()!=null&&!java.util.Objects.equals(chart.tableId(),datasetTableFieldDTO.getDatasetGroupId()))throw denied();
        return datasetTableFieldManage.chartFieldSave(datasetTableFieldDTO);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public DatasetTableFieldDTO get(Long id) {
        var field=existing(id);
        authorizeField(field,false);
        if(field.getDatasetGroupId()!=null)dataset(field.getDatasetGroupId(),io.dataease.constant.AuthEnum.MANAGE);
        return datasetTableFieldManage.selectById(id);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<DatasetTableFieldDTO> listByDatasetGroup(Long id) {
        dataset(id,io.dataease.constant.AuthEnum.MANAGE);
        List<DatasetTableFieldDTO> datasetTableFieldDTOS = datasetTableFieldManage.selectByDatasetGroupId(id);
        DatasetUtils.listEncode(datasetTableFieldDTOS);
        return datasetTableFieldDTOS;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Map<String, List<DatasetTableFieldDTO>> listByDsIds(List<Long> ids) {
        if(ids==null||ids.size()>200)throw denied();
        ids.forEach(id->dataset(id,io.dataease.constant.AuthEnum.MANAGE));
        return datasetTableFieldManage.selectByDatasetGroupIds(ids);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public void delete(Long id) {
        authorizeField(existing(id),true);
        datasetTableFieldManage.deleteById(id);
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Map<String, List<DatasetTableFieldDTO>> listByDQ(Long id) {
        var snapshot=queryPolicy.capture();
        dataset(id,io.dataease.constant.AuthEnum.READ);
        var result=datasetTableFieldManage.listByDQWithPermissions(id);
        queryPolicy.requireCurrent(snapshot,id);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public Map<String, List<DatasetTableFieldDTO>> copilotFields(Long id) throws Exception {
        var snapshot = queryPolicy.capture();
        dataset(id,io.dataease.constant.AuthEnum.READ);
        var result = datasetTableFieldManage.copilotFields(id);
        queryPolicy.requireCurrent(snapshot, id);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<DatasetTableFieldDTO> listFieldsWithPermissions(Long id) {
        var snapshot = queryPolicy.capture();
        dataset(id,io.dataease.constant.AuthEnum.READ);
        var result = datasetTableFieldManage.listFieldsWithPermissionsRemoveAgg(id);
        queryPolicy.requireCurrent(snapshot, id);
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<String> multFieldValuesForPermissions(@RequestBody MultFieldValuesRequest multFieldValuesRequest) throws Exception {
        var snapshot = queryPolicy.capture();
        var result = datasetDataManage.getFieldEnum(multFieldValuesRequest, true);
        queryPolicy.requireCurrentScoped(snapshot,datasetDataManage.policyDatasetIds(multFieldValuesRequest.getFieldIds()));
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<String> multFieldValues(@RequestBody MultFieldValuesRequest multFieldValuesRequest) throws Exception {
        var snapshot = queryPolicy.capture();
        var result = datasetDataManage.getFieldEnum(multFieldValuesRequest, false);
        queryPolicy.requireCurrentScoped(snapshot,datasetDataManage.policyDatasetIds(multFieldValuesRequest.getFieldIds()));
        return result;
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public List<SQLFunctionDTO> getFunction() {
        SQLFunctionsEnum[] values = SQLFunctionsEnum.values();
        return Arrays.stream(values).map(ele -> {
            SQLFunctionDTO dto = new SQLFunctionDTO();
            dto.setName(ele.getName());
            dto.setFunc(ele.getFunc());
            dto.setType(ele.getType());
            dto.setDesc(ele.getDesc());
            dto.setCustom(ele.isCustom());
            return dto;
        }).collect(Collectors.toList());
    }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override
    public void deleteByChartId(Long id) {
        guard.editableChart(id);
        datasetTableFieldManage.deleteByChartId(id);
    }
}
