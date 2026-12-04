package io.dataease.enterprise.security;

import io.dataease.api.permissions.org.api.OrgApi;
import io.dataease.api.permissions.org.api.SysOrgApi;
import io.dataease.api.permissions.role.api.RoleApi;
import io.dataease.api.permissions.user.api.UserApi;
import io.dataease.enterprise.web.EnterpriseOrgServer;
import io.dataease.enterprise.web.EnterpriseRoleServer;
import io.dataease.enterprise.web.EnterpriseSysOrgServer;
import io.dataease.enterprise.web.EnterpriseUserServer;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Map;

import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.*;
import static org.assertj.core.api.Assertions.assertThat;

class EnterpriseEndpointAccessTest {
    @Test
    void everyHttpMethodOnMigratedControllersHasExplicitAccess() {
        Map<Class<?>, Class<?>> contracts = Map.of(
                io.dataease.api.ds.DatasourceApi.class, io.dataease.datasource.server.DatasourceServer.class,
                io.dataease.api.dataset.DatasetTreeApi.class, io.dataease.dataset.server.DatasetTreeServer.class,
                UserApi.class, EnterpriseUserServer.class,
                RoleApi.class, EnterpriseRoleServer.class,
                OrgApi.class, EnterpriseOrgServer.class,
                SysOrgApi.class, EnterpriseSysOrgServer.class,
                io.dataease.api.permissions.dataset.api.RowPermissionsApi.class, io.dataease.enterprise.web.EnterpriseRowPermissionsServer.class,
                io.dataease.api.permissions.dataset.api.ColumnPermissionsApi.class, io.dataease.enterprise.web.EnterpriseColumnPermissionsServer.class,
                io.dataease.api.dataset.DatasetDataApi.class, io.dataease.dataset.server.DatasetDataServer.class,
                io.dataease.api.permissions.auth.api.ResourceAuthApi.class, io.dataease.enterprise.web.EnterpriseResourceAuthServer.class);
        contracts.forEach((contract, controller) -> {
            assertThat(controller.isAnnotationPresent(EnterpriseEndpointAccess.class)).isTrue();
            for (Method method : contract.getMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) continue;
                assertThat(EnterpriseApiAuthorizationInterceptor.explicitMode(controller, method))
                        .as(controller.getSimpleName() + "." + method.getName())
                        .isNotEqualTo(UNCLASSIFIED);
            }
        });
    }

    @Test
    void sensitiveAndPersonalOperationsCannotBeMisclassifiedByHttpVerbOrPath() throws Exception {
        assertThat(EnterpriseApiAuthorizationInterceptor.explicitMode(EnterpriseUserServer.class,
                UserApi.class.getMethod("clearErrorRecord", String.class))).isEqualTo(MANAGE);
        assertThat(EnterpriseApiAuthorizationInterceptor.explicitMode(EnterpriseUserServer.class,
                UserApi.class.getMethod("personInfo"))).isEqualTo(SESSION);
        assertThat(EnterpriseApiAuthorizationInterceptor.explicitMode(EnterpriseRoleServer.class,
                RoleApi.class.getMethod("query"))).isEqualTo(READ);
        assertThat(EnterpriseApiAuthorizationInterceptor.explicitMode(EnterpriseUserServer.class,
                UserApi.class.getMethod("getRecipientUserIds", io.dataease.api.permissions.user.dto.UserReciRequest.class)))
                .isEqualTo(UNCLASSIFIED);
    }
}
