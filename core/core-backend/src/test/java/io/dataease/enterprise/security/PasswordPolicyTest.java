package io.dataease.enterprise.security;

import io.dataease.enterprise.service.SecuritySettingService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PasswordPolicyTest {
    @Test
    void policyReadsLiveSettingsAndRejectsWeakPasswords(){
        SecuritySettingService settings=mock(SecuritySettingService.class);
        when(settings.intValue("security.password.minLength",10)).thenReturn(12);
        when(settings.intValue("security.password.maxLength",72)).thenReturn(64);
        PasswordPolicy policy=new PasswordPolicy(settings);

        assertThatThrownBy(()->policy.validate("abcdefgh123"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->policy.validate("abcdefghijkl"))
                .isInstanceOf(RuntimeException.class);
        assertThatCode(()->policy.validate("abcdefghij12")).doesNotThrowAnyException();
    }

    @Test
    void rejectsPasswordsExceedingBcryptByteLimitEvenWhenCharacterLimitAllowsThem() {
        SecuritySettingService settings=mock(SecuritySettingService.class);
        when(settings.intValue("security.password.minLength",10)).thenReturn(10);
        when(settings.intValue("security.password.maxLength",72)).thenReturn(72);
        PasswordPolicy policy=new PasswordPolicy(settings);
        assertThatThrownBy(()->policy.validate("a1"+"界".repeat(24)))
                .isInstanceOf(RuntimeException.class);
        assertThatCode(()->policy.validate("DE-A9-"+"a".repeat(32))).doesNotThrowAnyException();
    }
}
