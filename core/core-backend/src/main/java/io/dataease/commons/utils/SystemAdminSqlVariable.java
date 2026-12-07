package io.dataease.commons.utils;

import io.dataease.api.permissions.user.vo.UserFormVO;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import java.util.Objects;

final class SystemAdminSqlVariable {
    static final String ID = "sysParams.systemAdmin";
    private SystemAdminSqlVariable() {}
    static String value(UserFormVO user) {
        var actor = EnterpriseIdentityContext.verifiedActor();
        return actor != null && user != null && Objects.equals(actor.userId(),user.getId())
                && actor.systemAdmin() ? "1" : "0";
    }
}
