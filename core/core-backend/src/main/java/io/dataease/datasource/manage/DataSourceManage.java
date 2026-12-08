package io.dataease.datasource.manage;

import com.querydsl.core.types.Projections;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import io.dataease.commons.constants.OptConstants;
import io.dataease.commons.constants.TaskStatus;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.dao.auto.entity.CoreDatasource;
import io.dataease.dao.auto.entity.QCoreDatasource;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.datasource.dao.ext.po.DataSourceNodePO;
import io.dataease.datasource.dto.DatasourceNodeBO;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasourceDTO;
import io.dataease.extensions.datasource.vo.DatasourceConfiguration;
import io.dataease.i18n.Translator;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.BusiNodeVO;
import io.dataease.operation.manage.CoreOptRecentManage;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.*;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.List;
import java.util.Optional;
import java.util.Stack;

@Component
public class DataSourceManage {
    @Resource
    private io.dataease.enterprise.service.ResourceAuthorizationService communityCatalog;


    private final JPAQueryFactory queryFactory;

    @Autowired
    public DataSourceManage(JPAQueryFactory queryFactory) {
        this.queryFactory = queryFactory;
    }

    @Autowired
    private CoreDatasourceRepository coreDatasourceRepository;
    @Resource
    private CoreOptRecentManage coreOptRecentManage;

    @Resource
    private EngineConfigManage engineConfigManage;

    private DatasourceNodeBO rootNode() {
        return new DatasourceNodeBO(0L, "root", false, 7, -1L, 0, "mysql");
    }

    private Integer getFlag(String type) {
        Integer flag = null;
        for (DatasourceConfiguration.DatasourceType datasourceType : DatasourceConfiguration.DatasourceType.values()) {
            if (datasourceType.getType().equals(type)) {
                flag = datasourceType.getFlag();
            }
        }
        if(type.equalsIgnoreCase("dm")){
            return 23;
        }
        if (ObjectUtils.isEmpty(flag)) {
            flag = 27;
        }
        return flag;
    }

    private DatasourceNodeBO convert(DataSourceNodePO po) {
        Integer flag = getFlag(po.getType());
        int extraFlag = StringUtils.equalsIgnoreCase("error", po.getStatus()) ? Math.negateExact(flag) : flag;
        return new DatasourceNodeBO(po.getId(), po.getName(), !StringUtils.equals(po.getType(), "folder"), 9, po.getPid(), extraFlag, po.getType());
    }

    public List<BusiNodeVO> tree(BusiNodeRequest request) {
        QCoreDatasource coreDatasource = QCoreDatasource.coreDatasource;
        JPAQuery<DataSourceNodePO> jpaQuery = queryFactory.select(
                        Projections.fields(DataSourceNodePO.class,
                                coreDatasource.id,
                                coreDatasource.pid,
                                coreDatasource.name,
                                coreDatasource.type,
                                coreDatasource.status,
                                coreDatasource.createTime
                        )
                )
                .from(coreDatasource);
        if (ObjectUtils.isNotEmpty(request.getLeaf()) && !request.getLeaf()) {
            jpaQuery.where(coreDatasource.type.eq("folder"));
        }

        // Do not hide catalogued resources before the authoritative RBAC check.

        List<DatasourceNodeBO> nodes = new ArrayList<>();
        List<DataSourceNodePO> pos = jpaQuery.fetch();
        if (ObjectUtils.isEmpty(request.getLeaf()) || !request.getLeaf()) nodes.add(rootNode());
        if (CollectionUtils.isNotEmpty(pos)) {
            nodes.addAll(pos.stream().map(this::convert).toList());
        }
        return communityCatalog.filterBusinessTree(BusiResourceEnum.DATASOURCE, TreeUtils.mergeTree(nodes, BusiNodeVO.class, false));
    }


    @org.springframework.transaction.annotation.Transactional
    public void innerSave(DatasourceDTO dataSourceDTO) {
        if (dataSourceDTO == null || dataSourceDTO.getId() == null || dataSourceDTO.getId() <= 0
                || coreDatasourceRepository.existsById(dataSourceDTO.getId()))
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        CoreDatasource coreDatasource = new CoreDatasource();
        coreDatasource.setTaskStatus(TaskStatus.WaitingForExecution.name());
        BeanUtils.copyBean(coreDatasource, dataSourceDTO);
        checkName(dataSourceDTO);
        coreDatasourceRepository.saveAndFlush(coreDatasource);
        communityCatalog.recordPersisted(BusiResourceEnum.DATASOURCE,coreDatasource.getId(),coreDatasource.getPid(),coreDatasource.getName(),!"folder".equals(coreDatasource.getType()),true);
        coreOptRecentManage.saveOpt(coreDatasource.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASOURCE, OptConstants.OPT_TYPE.NEW);
    }

    public void checkName(DatasourceDTO dto) {
        if (dto == null || StringUtils.isBlank(dto.getName()))
            DEException.throwException(Translator.get("i18n_df_name_can_not_empty"));
        Boolean leaf = dto.getNodeType() == null ? null : !"folder".equalsIgnoreCase(dto.getNodeType());
        communityCatalog.requireAvailableBusinessName(BusiResourceEnum.DATASOURCE, dto.getId(),
                dto.getPid(), dto.getName(), leaf);
    }

    public String getTenantAccessToken() {
        return null;
    }


    @org.springframework.transaction.annotation.Transactional
    public void innerEdit(CoreDatasource coreDatasource) {
        var stored = coreDatasourceRepository.findById(coreDatasource.getId()).orElseThrow(() ->
                io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found"));
        if (!Objects.equals(stored.getType(), coreDatasource.getType()) || "folder".equalsIgnoreCase(stored.getType())) throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        coreDatasource.setCreateBy(stored.getCreateBy());
        coreDatasource.setCreateTime(stored.getCreateTime());
        coreDatasource.setPid(stored.getPid());
        coreDatasource.setUpdateTime(System.currentTimeMillis());
        coreDatasource.setUpdateBy(V3UserUtil.getUid());
        coreDatasource.setTaskStatus(TaskStatus.WaitingForExecution.name());
        coreDatasourceRepository.saveAndFlush(coreDatasource);
        communityCatalog.recordPersisted(BusiResourceEnum.DATASOURCE,coreDatasource.getId(),coreDatasource.getPid(),coreDatasource.getName(),!"folder".equals(coreDatasource.getType()),false);
        coreOptRecentManage.saveOpt(coreDatasource.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASOURCE, OptConstants.OPT_TYPE.UPDATE);
    }


    @org.springframework.transaction.annotation.Transactional
    public void innerEditName(CoreDatasource coreDatasource) {
        Optional<CoreDatasource> optionalCoreDatasource = coreDatasourceRepository.findById(coreDatasource.getId());
        if (optionalCoreDatasource.isEmpty())
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        if (optionalCoreDatasource.isPresent()) {
            coreDatasourceRepository.move(coreDatasource.getId(), System.currentTimeMillis(), coreDatasource.getPid(), coreDatasource.getName(), V3UserUtil.getUid());
            communityCatalog.recordPersisted(BusiResourceEnum.DATASOURCE,coreDatasource.getId(),coreDatasource.getPid(),coreDatasource.getName(),null,false);
        }
        coreOptRecentManage.saveOpt(coreDatasource.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASOURCE, OptConstants.OPT_TYPE.UPDATE);
    }

    public void innerEditStatus(CoreDatasource coreDatasource) {
        coreDatasourceRepository.updateStatusById(coreDatasource.getStatus(), coreDatasource.getId());
    }


    @org.springframework.transaction.annotation.Transactional
    public void move(DatasourceDTO dataSourceDTO) {
        Long id = dataSourceDTO.getId();
        CoreDatasource sourceData = null;
        if (ObjectUtils.isEmpty(id) || ObjectUtils.isEmpty(sourceData = getCoreDatasource(id))) {
            DEException.throwException("resource not exist");
        }
        checkName(dataSourceDTO);
        coreDatasourceRepository.move(id, System.currentTimeMillis(), dataSourceDTO.getPid(), dataSourceDTO.getName(), V3UserUtil.getUid());
        communityCatalog.recordPersisted(BusiResourceEnum.DATASOURCE,id,dataSourceDTO.getPid(),dataSourceDTO.getName(),null,false);
        coreOptRecentManage.saveOpt(sourceData.getId(), OptConstants.OPT_RESOURCE_TYPE.DATASOURCE, OptConstants.OPT_TYPE.UPDATE);
    }

    public CoreDatasource getCoreDatasource(Long id) {
        if (id == null) return null;
        // Decrypt on a detached copy only, never mutate a persistence entity or
        // share the decrypted connection configuration with another chart worker.
        CoreDatasource coreDatasource = io.dataease.enterprise.security.ChartBatchContext.datasourceMetadata(id,
                () -> id == -1L ? engineConfigManage.getDeEngine()
                        : coreDatasourceRepository.findById(id).orElse(null));
        if (coreDatasource == null) {
            return null;
        }
        coreDatasource.setConfiguration((String) EncryptUtils.aesDecrypt(coreDatasource.getConfiguration()));
        return coreDatasource;

    }

    public List<Long> getPidList(Long pid) {
        if (ObjectUtils.isEmpty(pid) || pid.equals(0L)) {
            return null;
        }
        List<Long> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        Stack<Long> stack = new Stack<>();
        stack.push(pid);
        while (!stack.isEmpty()) {
            Long cid = stack.pop();
            if (!seen.add(cid) || seen.size() > 10000) throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
            coreDatasourceRepository.findById(cid).ifPresent(coreDatasource -> {
                result.add(cid);
                Long cpid = null;
                if (ObjectUtils.isNotEmpty(cpid = coreDatasource.getPid()) && !cpid.equals(0L)) {
                    stack.add(cpid);
                }
            });
        }
        return result;
    }

    public CoreDatasource getDatasource(Long id) {
        return getCoreDatasource(id);
    }

    public DatasourceDTO getDs(Long id) {
        CoreDatasource coreDatasource = getCoreDatasource(id);
        DatasourceDTO dto = new DatasourceDTO();
        BeanUtils.copyBean(dto, coreDatasource);
        return dto;
    }
}
