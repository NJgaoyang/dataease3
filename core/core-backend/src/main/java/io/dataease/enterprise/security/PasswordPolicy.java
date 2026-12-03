package io.dataease.enterprise.security;

import io.dataease.enterprise.service.SecuritySettingService;
import io.dataease.exception.DEException;
import io.dataease.result.ResultCode;
import org.springframework.stereotype.Component;

@Component
public class PasswordPolicy {
    private final SecuritySettingService settings;
    public PasswordPolicy(SecuritySettingService settings){this.settings=settings;}

    public record Policy(int minLength, int maxLength, int maxBytes) { }

    public Policy current() {
        int minLength=Math.min(64,Math.max(8,settings.intValue("security.password.minLength",10)));
        int maxLength=Math.min(72,Math.max(minLength,settings.intValue("security.password.maxLength",72)));
        return new Policy(minLength,maxLength,72);
    }

    public void validate(String value) {
        Policy policy=current();
        validate(value,policy.minLength(),policy.maxLength());
    }

    /** Temporary credentials are rotated at first login and have a fixed safe minimum. */
    public void validateInitial(String value) {
        validate(value,10,72);
    }

    private void validate(String value,int minLength,int maxLength) {
        if (value == null || value.length() < minLength || value.length() > maxLength
                || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
                || !value.codePoints().anyMatch(Character::isLetter)
                || !value.codePoints().anyMatch(Character::isDigit)) {
            throw new DEException(ResultCode.PARAM_IS_INVALID.code(),
                    "密码必须为" + minLength + "-" + maxLength + "位且同时包含字母和数字（UTF-8 不超过 72 字节）");
        }
    }
}
