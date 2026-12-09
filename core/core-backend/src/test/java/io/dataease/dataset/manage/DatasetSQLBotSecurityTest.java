package io.dataease.dataset.manage;

import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.exception.DEException;
import io.dataease.permission.util.V3UserUtil;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DatasetSQLBotSecurityTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void noLoginCannotReachCredentialQuery() {
        EnterpriseIdentityContext.clear();
        V3UserUtil.clear();
        try {
            assertThrows(DEException.class, () -> new DatasetSQLBotManage().getDatasourceList(1L,2L));
        } finally {
            EnterpriseIdentityContext.clear();
            V3UserUtil.clear();
        }
    }
}
