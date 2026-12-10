package io.dataease.share.server;

import io.dataease.api.visualization.request.VisualizationWorkbranchQueryRequest;
import io.dataease.api.xpack.share.XpackShareApi;
import io.dataease.api.xpack.share.request.*;
import io.dataease.api.xpack.share.vo.XpackShareGridVO;
import io.dataease.api.xpack.share.vo.XpackShareProxyVO;
import io.dataease.api.xpack.share.vo.XpackShareSubVO;
import io.dataease.api.xpack.share.vo.XpackShareVO;
import io.dataease.auth.DeLinkPermit;
import io.dataease.utils.BeanUtils;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.manage.XpackShareManage;
import io.dataease.share.manage.ShareAuthorizationManage;
import io.dataease.auth.DePermit;
import io.dataease.auth.DeApiPath;
import io.dataease.constant.AuthResourceEnum;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import io.dataease.share.manage.ShareVisitorPermissionManage;
import io.dataease.share.dao.auto.mapper.XpackShareRepository;
import io.dataease.exception.DEException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RequestMapping("/share")
@DeApiPath(value = "/share", rt = AuthResourceEnum.PANEL)
@RestController
@Profile("!desktop")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class XpackShareServer implements XpackShareApi {

    @Resource(name = "xpackShareManage")
    private XpackShareManage xpackShareManage;

    @Resource
    private ShareVisitorPermissionManage visitorPermissionManage;
    @Resource
    private XpackShareRepository shareRepository;

    @Resource
    private ShareAuthorizationManage shareAuthorizationManage;
    @Resource
    private io.dataease.enterprise.security.DataPolicyRevision dataPolicyRevision;
    @Resource
    private io.dataease.enterprise.security.VisualizationResourceGuard resourceGuard;
    @Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;

    @Override
    @PostMapping("/visitorPermissions")
    @org.springframework.transaction.annotation.Transactional
    @DePermit(value = "#p0.resourceId() + ':manage'", busiFlag = "PANEL|SCREEN")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void saveVisitorPermissions(@RequestBody VisitorPermissionsRequest request) {
        if (request == null || request.resourceId() == null || request.visitorPermissions() == null
                || request.visitorPermissions() < 0 || request.visitorPermissions() > 7) {
            DEException.throwException(io.dataease.i18n.Translator.get("i18n_share_operation_denied"));
        }
        // Independently enforce the community resource ACL and the creator's
        // effective permissions; commercial license state is not an authorization decision.
        shareAuthorizationManage.lockMutation();
        shareAuthorizationManage.requireManage(request.resourceId());
        // queryByResource is scoped to the logged-in creator; cannot edit another user's link.
        XpackShare share = xpackShareManage.queryByResource(request.resourceId());
        if (share == null) DEException.throwException(io.dataease.i18n.Translator.get("i18n_share_operation_denied"));
        int allowed = visitorPermissionManage.creatorPermissions(request.resourceId());
        if ((request.visitorPermissions() & allowed) != request.visitorPermissions()) {
            DEException.throwException(io.dataease.i18n.Translator.get("i18n_share_operation_denied"));
        }
        dataPolicyRevision.bump();
        share.setVisitorPermissions(request.visitorPermissions());
        shareRepository.saveAndFlush(share);
    }

    @Override
    @GetMapping("/visitorPermissions/{resourceId}")
    @DeLinkPermit(value = "#p0", subResource = true)
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public int visitorPermissions(@PathVariable("resourceId") Long resourceId) {
        resourceGuard.canvas(resourceId, io.dataease.constant.AuthEnum.READ);
        return visitorPermissionManage.currentPermissions();
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public boolean status(Long resourceId) {
        shareAuthorizationManage.requireManage(resourceId);
        return ObjectUtils.isNotEmpty(xpackShareManage.queryByResource(resourceId));
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void switcher(Long resourceId) {
        xpackShareManage.switcher(resourceId);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void editExp(XpackShareExpRequest request) {
        xpackShareManage.editExp(request.getResourceId(), request.getExp());
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void editPwd(XpackSharePwdRequest request) {
        xpackShareManage.editPwd(request.getResourceId(), request.getPwd(), request.getAutoPwd());
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public XpackShareVO detail(Long resourceId) {
        shareAuthorizationManage.requireManage(resourceId);
        XpackShare xpackShare = xpackShareManage.queryByResource(resourceId);
        if (ObjectUtils.isEmpty(xpackShare)) return null;
        XpackShareVO vo = BeanUtils.copyBean(new XpackShareVO(), xpackShare);
        vo.setAllowedVisitorPermissions(visitorPermissionManage.creatorPermissions(resourceId));
        return vo;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<XpackShareGridVO> query(VisualizationWorkbranchQueryRequest request) {
        var snapshot = queryPolicy.capture();
        var result = xpackShareManage.query(1, 20, request).getRecords();
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public XpackShareProxyVO proxyInfo(XpackShareProxyRequest request) {
        return xpackShareManage.proxyInfo(request);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public boolean validatePwd(XpackSharePwdValidator validator) {
        return xpackShareManage.validatePwd(validator);
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public Map<String, String> queryRelationByUserId(Long uid) {
        var snapshot = queryPolicy.capture();
        var result = xpackShareManage.queryRelationByUserId(uid);
        queryPolicy.requireCurrent(snapshot);
        return result;
    }

    @Override
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String editUuid(XpackShareUuidEditor editor) {
        return xpackShareManage.editUuid(editor);
    }

    @Override
    @DeLinkPermit(value = "#p0", subResource = true)
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public XpackShareSubVO subShareInfo(Long resourceId) {
        if(io.dataease.permission.util.V3UserUtil.getLink()==null)
            resourceGuard.canvas(resourceId,io.dataease.constant.AuthEnum.READ);
        return xpackShareManage.subShareInfo(resourceId);
    }
}
