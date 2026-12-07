package io.dataease.visualization.server;

import io.dataease.api.visualization.VisualizationStoreApi;
import io.dataease.api.visualization.request.VisualizationStoreRequest;
import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.visualization.vo.VisualizationStoreVO;
import io.dataease.i18n.Translator;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.result.PageResult;
import io.dataease.visualization.manage.VisualizationStoreManage;
import jakarta.annotation.Resource;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RequestMapping("/store")
@RestController
@EnterpriseEndpointAccess
public class VisualizationStoreServer implements VisualizationStoreApi {

    @Resource
    private VisualizationStoreManage visualizationStoreManage;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;

    @Override
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public void execute(VisualizationStoreRequest request) {
        visualizationStoreManage.execute(request);
    }

    @Override
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public List<VisualizationStoreVO> query(VisualizationWorkbranchQueryRequest request) {
        if (request == null) throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var snapshot = queryPolicy.capture();
        request.setQueryFrom("store");
        PageResult<VisualizationStoreVO> result = visualizationStoreManage.query(1, 20, request);
        List<VisualizationStoreVO> vos = result.getRecords();
        if (CollectionUtils.isNotEmpty(vos)) {
            vos.forEach(item -> {
                item.setCreator(StringUtils.equals(item.getCreator(), "1") ? Translator.get("i18n_sys_admin") : item.getCreator());
                item.setLastEditor(StringUtils.equals(item.getLastEditor(), "1") ? Translator.get("i18n_sys_admin") : item.getLastEditor());
            });
        }
        queryPolicy.requireCurrent(snapshot);
        return vos;
    }

    @Override
    @EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
    public boolean favorited(Long id) {
        var snapshot = queryPolicy.capture();
        boolean result = visualizationStoreManage.favorited(id);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }
}
