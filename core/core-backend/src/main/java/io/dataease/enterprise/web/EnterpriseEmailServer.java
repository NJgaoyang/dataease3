package io.dataease.enterprise.web;

import io.dataease.api.email.EmailApi;
import io.dataease.api.system.vo.SettingItemVO;
import io.dataease.enterprise.service.EmailSettingService;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController("emailServer")
@RequestMapping("/email")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterpriseEmailServer implements EmailApi {
    private final EmailSettingService service;
    public EnterpriseEmailServer(EmailSettingService service) { this.service = service; }

    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public List<SettingItemVO> queryEmailSetting() { return service.query(); }
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void saveEmailSetting(List<SettingItemVO> settings) { service.save(settings); }
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    @Override public void validate(List<SettingItemVO> settings) { service.validate(settings); }
}
