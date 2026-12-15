package io.dataease.dataset.manage;

import com.fasterxml.jackson.core.type.TypeReference;
import com.querydsl.core.types.Projections;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.dataset.union.UnionDTO;
import io.dataease.api.dataset.vo.DataSetBarVO;
import io.dataease.commons.constants.OptConstants;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dao.auto.entity.CoreDatasetTable;
import io.dataease.dao.auto.entity.QCoreDatasetGroup;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetTableRepository;
import io.dataease.dataset.dao.ext.po.DataSetNodePO;
import io.dataease.dataset.dto.DataSetNodeBO;
import io.dataease.dataset.utils.DatasetUtils;
import io.dataease.dataset.utils.FieldUtils;
import io.dataease.dataset.utils.TableUtils;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.engine.constant.ExtFieldConstant;
import io.dataease.engine.func.FunctionConstant;
import io.dataease.engine.utils.Utils;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.api.PluginManageApi;
import io.dataease.extensions.datasource.dto.DatasetTableDTO;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.extensions.datasource.dto.DatasourceDTO;
import io.dataease.extensions.datasource.model.SQLObj;
import io.dataease.extensions.view.dto.SqlVariableDetails;
import io.dataease.i18n.Translator;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.BusiNodeVO;
import io.dataease.operation.manage.CoreOptRecentManage;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.system.manage.CoreUserManage;
import io.dataease.utils.*;
import jakarta.annotation.Resource;
import jakarta.persistence.criteria.Predicate;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

/**
 * @Author Junjun
 */
@Component
@Transactional(rollbackFor = Exception.class)
public class DatasetGroupManage {
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService communityCatalog;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.ResourceDeletionIsolation deletionIsolation;
    @Resource
    private io.dataease.enterprise.service.LineageInputIndex lineageInputIndex;

    @Resource
    private CoreDatasetGroupRepository coreDatasetGroupRepository;
    @Resource
    private DatasetSqlCompiler datasetSqlCompiler;
    @Resource
    private DatasetDataManage datasetDataManage;
    @Resource
    private DatasetQueryManage datasetQueryManage;
    @Resource
    private DatasetTableManage datasetTableManage;
    @Resource
    private DatasetTableFieldManage datasetTableFieldManage;
    @Resource
    private CoreDatasetTableRepository coreDatasetTableRepository;
    @Resource
    private CoreUserManage coreUserManage;
    @Resource
    private CoreOptRecentManage coreOptRecentManage;
    @Resource
    private io.dataease.chart.dao.auto.mapper.CoreChartViewRepository chartViews;
    @Resource
    private io.dataease.visualization.dao.auto.mapper.SnapshotCoreChartViewRepository snapshotChartViews;
    @Autowired
    private CoreDatasourceRepository coreDatasourceRepository;
    @Autowired(required = false)
    private PluginManageApi pluginManage;

    private final JPAQueryFactory queryFactory;

    @Autowired
    public DatasetGroupManage(JPAQueryFactory queryFactory) {
        this.queryFactory = queryFactory;
    }

    private static final String leafType = "dataset";

    private Lock lock = new ReentrantLock();


    @Transactional(rollbackFor = Exception.class)
    public DatasetGroupInfoDTO save(DatasetGroupInfoDTO datasetGroupInfoDTO, boolean rename, boolean encode) throws Exception {
        if (datasetGroupInfoDTO == null || Boolean.TRUE.equals(datasetGroupInfoDTO.getOrgRoot())
                || !("dataset".equals(datasetGroupInfoDTO.getNodeType()) || "folder".equals(datasetGroupInfoDTO.getNodeType())))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        communityCatalog.lockBusinessMutation();
        try {
            boolean isCreate;
            // 用于重命名获取pid
            if (ObjectUtils.isEmpty(datasetGroupInfoDTO.getPid()) && ObjectUtils.isNotEmpty(datasetGroupInfoDTO.getId())) {
                CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(datasetGroupInfoDTO.getId()).orElse(null);
                if (coreDatasetGroup == null) throw missingDataset();
                datasetGroupInfoDTO.setPid(coreDatasetGroup.getPid());
            }
            checkMove(datasetGroupInfoDTO);
            if (!rename && datasetGroupInfoDTO.getId() != null && leafType.equals(datasetGroupInfoDTO.getNodeType())) {
                datasetDataManage.requireUnrestrictedDraft(datasetGroupInfoDTO.getId());
            }
            datasetGroupInfoDTO.setUpdateBy(V3UserUtil.getUid() + "");
            datasetGroupInfoDTO.setLastUpdateTime(System.currentTimeMillis());
            if (StringUtils.equalsIgnoreCase(datasetGroupInfoDTO.getNodeType(), leafType)) {
                if (!rename && ObjectUtils.isEmpty(datasetGroupInfoDTO.getAllFields())) {
                    DEException.throwException(Translator.get("i18n_no_fields"));
                }
                // get union sql
                Map<String, Object> sqlMap = datasetSqlCompiler.getUnionSQLForEdit(datasetGroupInfoDTO, null);
                if (ObjectUtils.isNotEmpty(sqlMap)) {
                    String sql = (String) sqlMap.get("sql");
                    datasetGroupInfoDTO.setUnionSql(sql);
                    datasetGroupInfoDTO.setInfo(Objects.requireNonNull(JsonUtil.toJSONString(datasetGroupInfoDTO.getUnion())).toString());
                }
            }
            // save dataset/group
            long time = System.currentTimeMillis();
            if (ObjectUtils.isEmpty(datasetGroupInfoDTO.getId())) {
                isCreate = true;
                datasetGroupInfoDTO.setId(IDUtils.snowID());
                datasetGroupInfoDTO.setCreateBy(V3UserUtil.getUid() + "");
                datasetGroupInfoDTO.setUpdateBy(V3UserUtil.getUid() + "");
                datasetGroupInfoDTO.setCreateTime(time);
                datasetGroupInfoDTO.setLastUpdateTime(time);
                datasetGroupInfoDTO.setPid(datasetGroupInfoDTO.getPid() == null ? 0L : datasetGroupInfoDTO.getPid());
                Objects.requireNonNull(CommonBeanFactory.getBean(this.getClass())).innerSave(datasetGroupInfoDTO);
            } else {
                isCreate = false;
                if (Objects.equals(datasetGroupInfoDTO.getId(), datasetGroupInfoDTO.getPid())) {
                    DEException.throwException(Translator.get("i18n_pid_not_eq_id"));
                }
                Objects.requireNonNull(CommonBeanFactory.getBean(this.getClass())).innerEdit(datasetGroupInfoDTO);
            }
            // node_type=dataset需要创建dataset_table和field
            if (StringUtils.equalsIgnoreCase(datasetGroupInfoDTO.getNodeType(), "dataset")) {
                if (encode) {
                    DatasetUtils.dsDecode(datasetGroupInfoDTO);
                }
                List<Long> tableIds = new ArrayList<>();
                List<Long> fieldIds = new ArrayList<>();
                // 解析tree，保存
                saveTable(datasetGroupInfoDTO, datasetGroupInfoDTO.getUnion(), tableIds, isCreate);
                saveField(datasetGroupInfoDTO, fieldIds);
                // 删除不要的table和field
                datasetTableManage.deleteByDatasetGroupUpdate(datasetGroupInfoDTO.getId(), tableIds);
                datasetTableFieldManage.deleteByDatasetGroupUpdate(datasetGroupInfoDTO.getId(), fieldIds);
                lineageInputIndex.invalidateDataset(datasetGroupInfoDTO.getId());
                if (encode) {
                    DatasetUtils.dsEncode(datasetGroupInfoDTO);
                }
            }
            if (StringUtils.isNotEmpty(datasetGroupInfoDTO.getUnionSql())) {
                datasetGroupInfoDTO.setUnionSql(DatasetUtils.getEncode(datasetGroupInfoDTO.getUnionSql()));
            }
            return datasetGroupInfoDTO;
        } catch (DEException e) {
            throw e;
        } catch (Exception e) {
            DEException.throwException(e.getMessage());
        }
        return null;
    }

    public void innerEdit(DatasetGroupInfoDTO datasetGroupInfoDTO) {
        if (Boolean.TRUE.equals(datasetGroupInfoDTO.getOrgRoot())) {
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        }
        CoreDatasetGroup stored=coreDatasetGroupRepository.findById(datasetGroupInfoDTO.getId())
                .orElseThrow(DatasetGroupManage::missingDataset);
        if(!Objects.equals(stored.getNodeType(),datasetGroupInfoDTO.getNodeType()))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        datasetGroupInfoDTO.setCreateBy(stored.getCreateBy());
        datasetGroupInfoDTO.setCreateTime(stored.getCreateTime());
        checkName(datasetGroupInfoDTO);
        CoreDatasetGroup coreDatasetGroup = BeanUtils.copyBean(new CoreDatasetGroup(), datasetGroupInfoDTO);
        coreDatasetGroup.setLastUpdateTime(System.currentTimeMillis());
        coreDatasetGroupRepository.saveAndFlush(coreDatasetGroup);
        communityCatalog.recordPersisted(BusiResourceEnum.DATASET,coreDatasetGroup.getId(),coreDatasetGroup.getPid(),coreDatasetGroup.getName(),"dataset".equals(coreDatasetGroup.getNodeType()),false);
        coreOptRecentManage.saveOpt(datasetGroupInfoDTO.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASET, OptConstants.OPT_TYPE.UPDATE);
    }

    public void innerSave(DatasetGroupInfoDTO datasetGroupInfoDTO) {
        if(datasetGroupInfoDTO==null||datasetGroupInfoDTO.getId()==null||coreDatasetGroupRepository.existsById(datasetGroupInfoDTO.getId()))
            throw DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        checkName(datasetGroupInfoDTO);
        CoreDatasetGroup coreDatasetGroup = BeanUtils.copyBean(new CoreDatasetGroup(), datasetGroupInfoDTO);
        coreDatasetGroupRepository.saveAndFlush(coreDatasetGroup);
        communityCatalog.recordPersisted(BusiResourceEnum.DATASET,coreDatasetGroup.getId(),coreDatasetGroup.getPid(),coreDatasetGroup.getName(),"dataset".equals(coreDatasetGroup.getNodeType()),true);
        coreOptRecentManage.saveOpt(coreDatasetGroup.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASET, OptConstants.OPT_TYPE.NEW);
    }

    public DatasetGroupInfoDTO move(DatasetGroupInfoDTO datasetGroupInfoDTO) {
        return patchMetadata(datasetGroupInfoDTO,true);
    }

    public DatasetGroupInfoDTO renamePersisted(DatasetGroupInfoDTO request){
        return patchMetadata(request,false);
    }

    private DatasetGroupInfoDTO patchMetadata(DatasetGroupInfoDTO request,boolean move){
        if(request==null||request.getId()==null)throw missingDataset();
        if(Boolean.TRUE.equals(request.getOrgRoot()))
            throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        var stored=coreDatasetGroupRepository.findById(request.getId()).orElseThrow(DatasetGroupManage::missingDataset);
        var candidate=BeanUtils.copyBean(new DatasetGroupInfoDTO(),stored);
        if(move){
            if(request.getPid()==null||request.getPid()<0)
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            candidate.setPid(request.getPid());
            if(request.getLevel()!=null)candidate.setLevel(request.getLevel());
            checkMove(candidate);
        }
        if(request.getName()!=null)candidate.setName(request.getName().trim());
        if(StringUtils.isBlank(candidate.getName()))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        checkName(candidate);
        stored.setName(candidate.getName());
        stored.setPid(candidate.getPid());
        stored.setLevel(candidate.getLevel());
        stored.setUpdateBy(String.valueOf(V3UserUtil.getUid()));
        stored.setLastUpdateTime(System.currentTimeMillis());
        communityCatalog.recordPersisted(BusiResourceEnum.DATASET,stored.getId(),stored.getPid(),stored.getName(),"dataset".equals(stored.getNodeType()),false);
        coreDatasetGroupRepository.saveAndFlush(stored);
        coreOptRecentManage.saveOpt(stored.getId(),OptConstants.OPT_RESOURCE_TYPE.DATASET,OptConstants.OPT_TYPE.UPDATE);
        return BeanUtils.copyBean(candidate,stored);
    }

    private static DEException missingDataset(){
        return DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_not_found");
    }

    public boolean perDelete(Long id) {
        // Warn about persisted chart dependencies even without a commercial license.
        // No chart names or foreign-organization metadata are returned.
        var pending = new java.util.ArrayDeque<Long>();
        var seen = new HashSet<Long>();
        pending.add(id);
        while (!pending.isEmpty()) {
            Long current = pending.removeFirst();
            if (!seen.add(current) || seen.size() > 10000)
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            if (chartViews.exists((root, query, cb) -> cb.equal(root.get("tableId"), current))
                    || snapshotChartViews.exists((root, query, cb) -> cb.equal(root.get("tableId"), current))
                    || (deletionIsolation!=null && deletionIsolation.hasAiDatasetReference(current))) return true;
            coreDatasetGroupRepository.findAll((root,query,cb)->cb.equal(root.get("pid"),current))
                    .forEach(child -> pending.addLast(child.getId()));
        }
        return false;
    }

    public void delete(Long id) {
        delete(id, false);
    }

    public void delete(Long id, boolean rootOrgNode) {
        if (!rootOrgNode) {
            CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(id).orElse(null);
            if (ObjectUtils.isEmpty(coreDatasetGroup)) {
                return;
            }
            if (perDelete(id)) throw DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,"i18n_error_version_conflict");
            recursionDel(id);
            coreOptRecentManage.saveOpt(coreDatasetGroup.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASET, OptConstants.OPT_TYPE.DELETE);
            return;
        }
        // 组织同名根目录为虚拟目录：自身 deleteById 幂等，同时删除挂载其下的数据集并递归子组
        throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
    }

    private void recursionDel(Long id) {
        boolean isolated=deletionIsolation!=null && deletionIsolation.independentDatasetOrDatasource(id);
        coreDatasetGroupRepository.deleteById(id);
        communityCatalog.forgetPersisted(BusiResourceEnum.DATASET,id,isolated);
        lineageInputIndex.invalidateDataset(id);
        datasetTableManage.deleteByDatasetGroupDelete(id);
        datasetTableFieldManage.deleteByDatasetGroupDelete(id);
        Specification<CoreDatasetGroup> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("pid"), id));
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        List<CoreDatasetGroup> coreDatasetGroups = coreDatasetGroupRepository.findAll(spec);
        if (ObjectUtils.isNotEmpty(coreDatasetGroups)) {
            for (CoreDatasetGroup record : coreDatasetGroups) {
                recursionDel(record.getId());
            }
        }
    }


    public List<BusiNodeVO> tree(BusiNodeRequest request) {
        QCoreDatasetGroup coreDatasetGroup = QCoreDatasetGroup.coreDatasetGroup;
        JPAQuery<DataSetNodePO> jpaQuery = queryFactory.select(
                        Projections.fields(DataSetNodePO.class,
                                coreDatasetGroup.id,
                                coreDatasetGroup.name,
                                coreDatasetGroup.nodeType,
                                coreDatasetGroup.pid
                        )
                )
                .from(coreDatasetGroup);
        // Community RBAC is enforced by filterBusinessTree after loading the business rows.
        if (ObjectUtils.isNotEmpty(request.getLeaf()) && !request.getLeaf()) {
            jpaQuery.where(coreDatasetGroup.nodeType.eq(request.getLeaf() ? "dataset" : "folder"));
        }
        jpaQuery.orderBy(coreDatasetGroup.createTime.desc());

        List<DataSetNodePO> pos = jpaQuery.fetch();
        List<DataSetNodeBO> nodes = new ArrayList<>();
        if (ObjectUtils.isEmpty(request.getLeaf()) || !request.getLeaf()) nodes.add(rootNode());
        List<DataSetNodeBO> bos = pos.stream().map(this::convert).toList();
        if (CollectionUtils.isNotEmpty(bos)) {
            nodes.addAll(bos);
        }
        return communityCatalog.filterBusinessTree(BusiResourceEnum.DATASET, TreeUtils.mergeTree(nodes, BusiNodeVO.class, false));
    }

    public DataSetBarVO queryBarInfo(Long id) {
        DataSetBarVO dataSetBarVO = new DataSetBarVO();
        CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(id).orElse(null);
        if (ObjectUtils.isNotEmpty(coreDatasetGroup)) {
            BeanUtils.copyBean(dataSetBarVO, coreDatasetGroup);
        }
        // get creator
        String userName = coreUserManage.getUserName(Long.valueOf(dataSetBarVO.getCreateBy()));
        if (StringUtils.isNotBlank(userName)) {
            dataSetBarVO.setCreator(userName);
        }
        String updateUserName = coreUserManage.getUserName(Long.valueOf(dataSetBarVO.getUpdateBy()));
        if (StringUtils.isNotBlank(updateUserName)) {
            dataSetBarVO.setUpdater(updateUserName);
        }
        dataSetBarVO.setDatasourceDTOList(getDatasource(id));
        return dataSetBarVO;
    }

    private List<DatasourceDTO> getDatasource(Long datasetId) {
        List<CoreDatasetTable> coreDatasetTables = coreDatasetTableRepository.findByDatasetGroupId(datasetId);
        List<Long> ids = new ArrayList<>();
        coreDatasetTables.forEach(ele -> {
            if (!ids.contains(ele.getDatasourceId())) {
                ids.add(ele.getDatasourceId());
            }
        });
        if (CollectionUtils.isEmpty(ids)) {
            DEException.throwException(Translator.get("i18n_dataset_create_error"));
        }
        List<DatasourceDTO> datasourceDTOList = coreDatasourceRepository.findAllById(ids).stream().map(ele -> {
            DatasourceDTO dto = new DatasourceDTO();
            BeanUtils.copyBean(dto, ele);
            dto.setConfiguration(null);
            return dto;
        }).collect(Collectors.toList());
        if (ids.size() != datasourceDTOList.size()) {
            DEException.throwException(Translator.get("i18n_dataset_ds_delete"));
        }
        return datasourceDTOList;
    }

    private DataSetNodeBO rootNode() {
        return new DataSetNodeBO(0L, "root", false, 7, -1L, 0);
    }

    private DataSetNodeBO convert(DataSetNodePO po) {
        return new DataSetNodeBO(po.getId(), po.getName(), StringUtils.equals(po.getNodeType(), leafType), 9, po.getPid(), 0);
    }

    public void checkName(DatasetGroupInfoDTO dto) {
        if (dto == null || StringUtils.isBlank(dto.getName()))
            throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION, "i18n_error_invalid_parameter");
        Boolean leaf = dto.getNodeType() == null ? null : leafType.equalsIgnoreCase(dto.getNodeType());
        communityCatalog.requireAvailableBusinessName(BusiResourceEnum.DATASET, dto.getId(),
                dto.getPid(), dto.getName(), leaf);
    }

    public void saveTable(DatasetGroupInfoDTO datasetGroupInfoDTO, List<UnionDTO> union, List<Long> tableIds, boolean isCreate) {
        // table和field均由前端生成id（如果没有id）
        Long datasetGroupId = datasetGroupInfoDTO.getId();
        if (ObjectUtils.isNotEmpty(union)) {
            for (UnionDTO unionDTO : union) {
                DatasetTableDTO currentDs = unionDTO.getCurrentDs();
                CoreDatasetTable coreDatasetTable = datasetTableManage.selectById(currentDs.getId());
                if (tableIds.contains(currentDs.getId()) || (coreDatasetTable != null && (isCreate || !Objects.equals(coreDatasetTable.getDatasetGroupId(), datasetGroupId)))) {
                    DEException.throwException(Translator.get("i18n_table_duplicate"));
                }
                currentDs.setDatasetGroupId(datasetGroupId);
                datasetTableManage.save(currentDs);
                tableIds.add(currentDs.getId());

                saveTable(datasetGroupInfoDTO, unionDTO.getChildrenDs(), tableIds, isCreate);
            }
        }
    }

    public void saveField(DatasetGroupInfoDTO datasetGroupInfoDTO, List<Long> fieldIds) throws Exception {
        if (ObjectUtils.isEmpty(datasetGroupInfoDTO.getUnion())) {
            return;
        }
        datasetDataManage.previewDataWithLimit(datasetGroupInfoDTO, 0, 1, false, false);
        // table和field均由前端生成id（如果没有id）
        Long datasetGroupId = datasetGroupInfoDTO.getId();
        List<DatasetTableFieldDTO> allFields = datasetGroupInfoDTO.getAllFields();
        if (ObjectUtils.isNotEmpty(allFields)) {
            // 获取内层union sql和字段
            Map<String, Object> map = datasetSqlCompiler.getUnionSQLForEdit(datasetGroupInfoDTO, null);
            List<DatasetTableFieldDTO> unionFields = (List<DatasetTableFieldDTO>) map.get("field");

            for (DatasetTableFieldDTO datasetTableFieldDTO : allFields) {
                DatasetTableFieldDTO dto = datasetTableFieldManage.selectById(datasetTableFieldDTO.getId());
                if (datasetTableFieldDTO.getChartId() != null || fieldIds.contains(datasetTableFieldDTO.getId()) || (dto != null && (dto.getChartId() != null || !Objects.equals(dto.getDatasetGroupId(), datasetGroupId)))) {
                    throw DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_no_dataset_permission");
                }
                if (ObjectUtils.isEmpty(dto)) {
                    if (Objects.equals(datasetTableFieldDTO.getExtField(), ExtFieldConstant.EXT_NORMAL)) {
                        for (DatasetTableFieldDTO fieldDTO : unionFields) {
                            if (Objects.equals(datasetTableFieldDTO.getDatasetTableId(), fieldDTO.getDatasetTableId())
                                    && Objects.equals(datasetTableFieldDTO.getOriginName(), fieldDTO.getOriginName())) {
                                datasetTableFieldDTO.setDataeaseName(fieldDTO.getDataeaseName());
                                datasetTableFieldDTO.setFieldShortName(fieldDTO.getFieldShortName());
                            }
                        }
                    }
                    if (Objects.equals(datasetTableFieldDTO.getExtField(), ExtFieldConstant.EXT_CALC)) {
                        String dataeaseName = TableUtils.fieldNameShort(datasetTableFieldDTO.getId() + "_" + datasetTableFieldDTO.getOriginName());
                        datasetTableFieldDTO.setDataeaseName(dataeaseName);
                        datasetTableFieldDTO.setFieldShortName(dataeaseName);
                        datasetTableFieldDTO.setDeExtractType(datasetTableFieldDTO.getDeType());
                    }
                    if (Objects.equals(datasetTableFieldDTO.getExtField(), ExtFieldConstant.EXT_GROUP)) {
                        String dataeaseName = TableUtils.fieldNameShort(datasetTableFieldDTO.getId() + "_" + datasetTableFieldDTO.getOriginName());
                        datasetTableFieldDTO.setDataeaseName(dataeaseName);
                        datasetTableFieldDTO.setFieldShortName(dataeaseName);
                        datasetTableFieldDTO.setDeExtractType(0);
                        datasetTableFieldDTO.setDeType(0);
                        datasetTableFieldDTO.setGroupType("d");
                        datasetTableFieldDTO.setChecked(true);
                    }
                    datasetTableFieldDTO.setDatasetGroupId(datasetGroupId);
                } else {
                    datasetTableFieldDTO.setDataeaseName(dto.getDataeaseName());
                    datasetTableFieldDTO.setFieldShortName(dto.getFieldShortName());
                }
                datasetTableFieldDTO.setDatasetGroupId(datasetGroupId);
                datasetTableFieldDTO = datasetTableFieldManage.save(datasetTableFieldDTO);
                fieldIds.add(datasetTableFieldDTO.getId());
            }
        }
    }

    public DatasetGroupInfoDTO getForCount(Long id) throws Exception {
        return datasetQueryManage.getForCount(id);
    }

    public DatasetGroupInfoDTO getDetail(Long id) throws Exception {
        CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(id).orElse(null);
        if (coreDatasetGroup == null) {
            return null;
        }
        DatasetGroupInfoDTO dto = new DatasetGroupInfoDTO();
        BeanUtils.copyBean(dto, coreDatasetGroup);
        // get creator
        String userName = coreUserManage.getUserName(Long.valueOf(dto.getCreateBy()));
        if (StringUtils.isNotBlank(userName)) {
            dto.setCreator(userName);
        }
        String updateUserName = coreUserManage.getUserName(Long.valueOf(dto.getUpdateBy()));
        if (StringUtils.isNotBlank(updateUserName)) {
            dto.setUpdater(updateUserName);
        }
        dto.setUnionSql(null);
        if (StringUtils.equalsIgnoreCase(dto.getNodeType(), "dataset")) {
            List<UnionDTO> unionDTOList = JsonUtil.parseList(coreDatasetGroup.getInfo(), new TypeReference<>() {
            });
            dto.setUnion(unionDTOList);

            // 获取field
            List<DatasetTableFieldDTO> dsFields = datasetTableFieldManage.selectByDatasetGroupId(id);
            List<DatasetTableFieldDTO> allFields = dsFields.stream().map(ele -> {
                DatasetTableFieldDTO datasetTableFieldDTO = new DatasetTableFieldDTO();
                BeanUtils.copyBean(datasetTableFieldDTO, ele);
                datasetTableFieldDTO.setFieldShortName(ele.getDataeaseName());
                return datasetTableFieldDTO;
            }).collect(Collectors.toList());

            DatasetUtils.listEncode(allFields);

            dto.setAllFields(allFields);
        }
        return dto;
    }

    public DatasetGroupInfoDTO getQueryDatasetInfo(Long id) {
        return datasetQueryManage.getQueryDatasetInfo(id);
    }

    public DatasetGroupInfoDTO getDatasetGroupInfoDTO(Long id, String type) throws Exception {
        DatasetGroupInfoDTO dto = datasetQueryManage.getDatasetGroupInfoDTO(id, type);
        if (dto != null && StringUtils.equalsIgnoreCase(dto.getNodeType(), "dataset") && "preview".equalsIgnoreCase(type)) {
            // 请求数据
            Map<String, Object> map = datasetDataManage.previewStoredDataset(id, 0, 100);
            // 获取data,sql
            Map<String, List> data = (Map<String, List>) map.get("data");
            String sql = (String) map.get("sql");
            Long total = (Long) map.get("total");
            dto.setData(data);
            dto.setSql(Base64.getEncoder().encodeToString(sql.getBytes()));
            dto.setTotal(total);
            dto.setAllFields(datasetTableFieldManage.listFieldsWithPermissions(id));
        }
        return dto;
    }

    public List<DatasetTableDTO> getDetail(List<Long> ids) {
        if (ObjectUtils.isEmpty(ids)) {
            DEException.throwException(Translator.get("i18n_table_id_can_not_empty"));
        }
        List<DatasetTableDTO> list = new ArrayList<>();
        for (Long id : ids) {
            CoreDatasetGroup coreDatasetGroup = coreDatasetGroupRepository.findById(id).orElse(null);
            if (coreDatasetGroup == null) {
                list.add(null);
            } else {
                DatasetTableDTO dto = new DatasetTableDTO();
                BeanUtils.copyBean(dto, coreDatasetGroup);
                Map<String, List<DatasetTableFieldDTO>> listByDQ = datasetTableFieldManage.listByDQWithPermissions(id);
                dto.setFields(listByDQ);
                dto.setInfo(null);
                list.add(dto);
            }
        }
        return list;
    }

    public List<SqlVariableDetails> getChartSqlParams(Long id) {
        return datasetQueryManage.getChartSqlParams(id);
    }

    public List<SqlVariableDetails> getSqlParams(List<Long> ids) {
        return datasetQueryManage.getSqlParams(ids);
    }

    public void checkMove(DatasetGroupInfoDTO datasetGroupInfoDTO) {
        if (datasetGroupInfoDTO.getId()!=null && Objects.equals(datasetGroupInfoDTO.getId(), datasetGroupInfoDTO.getPid())) {
            DEException.throwException(Translator.get("i18n_pid_not_eq_id"));
        }
        Set<Long> seen=new HashSet<>();
        Long parentId=datasetGroupInfoDTO.getPid();
        while(parentId!=null&&parentId!=0L){
            if(Objects.equals(parentId,datasetGroupInfoDTO.getId())||!seen.add(parentId)||seen.size()>10000)
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            var parent=coreDatasetGroupRepository.findById(parentId).orElse(null);
            if(parent==null){
                // The organization root has no business row.
                if(Objects.equals(parentId,io.dataease.enterprise.security.EnterpriseIdentityContext.require().organizationId()))break;
                throw missingDataset();
            }
            if(!"folder".equals(parent.getNodeType()))
                throw DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            parentId=parent.getPid();
        }
    }

    public void geFullName(Long pid, List<String> fullName) {
        datasetQueryManage.geFullName(pid, fullName);
    }

    public List<DatasetTableDTO> getDetailWithPerm(List<Long> ids) {
        var result = new ArrayList<DatasetTableDTO>();
        if (CollectionUtils.isNotEmpty(ids)) {
            var dsList = coreDatasetGroupRepository.findAllById(ids);
            if (CollectionUtils.isNotEmpty(dsList)) {
                SQLObj tableObj = new SQLObj();
                tableObj.setTableAlias("");
                dsList.forEach(ds -> {
                    DatasetTableDTO dto = new DatasetTableDTO();
                    BeanUtils.copyBean(dto, ds);
                    dto.setInfo(null);
                    var fields = datasetTableFieldManage.listFieldsWithPermissions(ds.getId());
                    var p_fields = fields.stream().filter(ele -> {
                        boolean flag = true;
                        if (Objects.equals(ele.getExtField(), ExtFieldConstant.EXT_CALC)) {
                            String originField = Utils.calcFieldRegex(ele, tableObj, fields, true, null, Utils.mergeParam(Utils.getParams(fields), null), pluginManage);
                            for (String func : FunctionConstant.AGG_FUNC) {
                                if (Utils.matchFunction(func, originField)) {
                                    flag = false;
                                    break;
                                }
                            }
                        }
                        return flag;
                    }).toList();
                    List<DatasetTableFieldDTO> dimensionList = p_fields.stream().filter(ele -> StringUtils.equalsIgnoreCase(ele.getGroupType(), "d")).toList();
                    List<DatasetTableFieldDTO> quotaList = p_fields.stream().filter(ele -> StringUtils.equalsIgnoreCase(ele.getGroupType(), "q")).toList();
                    Map<String, List<DatasetTableFieldDTO>> map = new LinkedHashMap<>();
                    DatasetUtils.listEncode(dimensionList);
                    DatasetUtils.listEncode(quotaList);
                    map.put("dimensionList", dimensionList);
                    map.put("quotaList", quotaList);
                    dto.setFields(map);
                    result.add(dto);
                });
            }
        }
        return result;
    }

    public List<DatasetGroupInfoDTO> getAllList() {
        List<CoreDatasetGroup> coreDatasetGroupList = coreDatasetGroupRepository.findAll();
        if (CollectionUtils.isEmpty(coreDatasetGroupList)) {
            return new ArrayList<>();
        }
        List<DatasetGroupInfoDTO> list = new ArrayList<>();
        for (CoreDatasetGroup coreDatasetGroup : coreDatasetGroupList) {
            DatasetGroupInfoDTO dto = new DatasetGroupInfoDTO();
            BeanUtils.copyBean(dto, coreDatasetGroup);
            dto.setUnionSql(null);
            if (StringUtils.equalsIgnoreCase(dto.getNodeType(), "dataset")) {
                List<UnionDTO> unionDTOList = JsonUtil.parseList(coreDatasetGroup.getInfo(), new TypeReference<>() {
                });
                dto.setUnion(unionDTOList);

                // 获取field
                List<DatasetTableFieldDTO> dsFields = datasetTableFieldManage.selectByDatasetGroupId(coreDatasetGroup.getId());
                List<DatasetTableFieldDTO> allFields = dsFields.stream().map(ele -> {
                    DatasetTableFieldDTO datasetTableFieldDTO = new DatasetTableFieldDTO();
                    BeanUtils.copyBean(datasetTableFieldDTO, ele);
                    datasetTableFieldDTO.setFieldShortName(ele.getDataeaseName());
                    return datasetTableFieldDTO;
                }).collect(Collectors.toList());

                DatasetUtils.listEncode(allFields);

                dto.setAllFields(allFields);

                list.add(dto);
            }
        }
        return list;
    }

    public void datasetCrossDefault() {
        List<DatasetGroupInfoDTO> allList = getAllList();
        for (DatasetGroupInfoDTO ele : allList) {
            mergeDatasetCrossDefault(ele);
            CoreDatasetGroup record = new CoreDatasetGroup();
            BeanUtils.copyBean(record, ele);
            coreDatasetGroupRepository.saveAndFlush(record);
        }
    }

    public void mergeDatasetCrossDefault(DatasetGroupInfoDTO ele) {
        Set<Long> allDs = getAllDs(ele.getUnion());
        boolean isCross = allDs.size() > 1;
        ele.setIsCross(isCross);
    }

    private Set<Long> getAllDs(List<UnionDTO> union) {
        Set<Long> set = new HashSet<>();
        for (UnionDTO unionDTO : union) {
            Long datasourceId = unionDTO.getCurrentDs().getDatasourceId();
            set.add(datasourceId);
            getChildrenDs(unionDTO.getChildrenDs(), set);
        }
        return set;
    }

    private void getChildrenDs(List<UnionDTO> childrenDs, Set<Long> set) {
        for (UnionDTO unionDTO : childrenDs) {
            set.add(unionDTO.getCurrentDs().getDatasourceId());
            if (!CollectionUtils.isEmpty(unionDTO.getChildrenDs())) {
                getChildrenDs(unionDTO.getChildrenDs(), set);
            }
        }
    }
}
