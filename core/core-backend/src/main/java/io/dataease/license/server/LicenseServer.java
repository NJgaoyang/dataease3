package io.dataease.license.server;

import io.dataease.api.license.LicenseApi;
import io.dataease.api.license.dto.LicenseRequest;
import io.dataease.exception.DEException;
import io.dataease.license.bo.F2CLicResult;
import io.dataease.license.manage.CoreLicManage;
import io.dataease.license.manage.F2CLicManage;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/license")
public class LicenseServer implements LicenseApi {

    @Resource
    private CoreLicManage coreLicManage;

    @Resource
    private F2CLicManage f2CLicManage;


    @Override
    public F2CLicResult update(LicenseRequest request) {
        throw disabled();
    }

    @Override
    public F2CLicResult validate(LicenseRequest request) {
        // Legacy clients can inspect installed status; cannot install or validate new keys.
        if (request != null && StringUtils.isNotBlank(request.getLicense())) throw disabled();
        return f2CLicManage.validate();
    }

    @Override
    public String version() {
        return coreLicManage.getVersion();
    }

    @Override
    public void revert() {
        throw disabled();
    }

    private DEException disabled() {
        return DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN, "i18n_error_forbidden");
    }
}
