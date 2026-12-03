package io.dataease.enterprise.web;

import io.dataease.api.permissions.login.api.LoginApi;
import io.dataease.api.permissions.login.dto.*;
import io.dataease.api.permissions.login.vo.MfaQrVO;
import io.dataease.api.permissions.user.dto.ModifyPwdRequest;
import io.dataease.auth.vo.TokenVO;
import io.dataease.enterprise.security.EnterpriseJwtService;
import io.dataease.enterprise.service.AuthenticationService;
import io.dataease.utils.RsaUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;

@RestController("loginServer")
@RequestMapping
public class EnterpriseLoginServer implements LoginApi {
    private final AuthenticationService authentication;
    public EnterpriseLoginServer(AuthenticationService authentication) {
        this.authentication = authentication;
    }

    @Override
    public TokenVO localLogin(PwdLoginDTO dto) {
        String account = decrypt(dto == null ? null : dto.getName());
        String password = decrypt(dto == null ? null : dto.getPwd());
        if(dto!=null&&dto.getOrigin()!=null&&dto.getOrigin()!=0)
            throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        return token(authentication.login(account, password));
    }

    @Override
    public TokenVO refresh() {
        EnterpriseJwtService.IssuedToken issued = authentication.refresh();
        return new TokenVO(issued.token(), issued.expiresAt());
    }

    @Override
    public TokenVO platformLogin(Integer origin) {
        throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
    }

    @Override public void logout() { authentication.logout(); }

    @Override public MfaQrVO mfaQr(Long id, String challenge) { return authentication.loginMfaQr(id, challenge); }

    @Override public TokenVO mfaLogin(MfaLoginDTO dto) { return token(authentication.completeMfa(dto)); }

    @Override
    public void modifyInvalidPwd(ModifyPwdRequest request) {
        if (request != null) {
            request.setPwd(decrypt(request.getPwd()));
            request.setNewPwd(decrypt(request.getNewPwd()));
        }
        authentication.modifyInvalidPassword(request);
    }

    private TokenVO token(AuthenticationService.LoginResult result) {
        TokenVO vo = new TokenVO(result.token().token(), result.token().expiresAt());
        vo.setMfa(result.mfa());
        vo.setInvalidPwd(result.invalidPassword());
        return vo;
    }

    private String decrypt(String value) {
        if (StringUtils.isBlank(value)) return value;
        try {
            String decrypted = RsaUtils.decryptStr(value);
            return StringUtils.isBlank(decrypted) ? value : decrypted;
        } catch (RuntimeException ignored) {
            return value;
        }
    }
}
