package io.dataease.enterprise.security;

public final class EnterpriseRoles {
    public static final int USER = 0;
    public static final int ANALYST = 7;
    public static final int ORG_ADMIN = 9;
    public static final int SYSTEM_ADMIN = 10;
    public static boolean systemAdministrator(io.dataease.enterprise.domain.RoleEntity role) {
        return role != null && role.getTypeCode() == SYSTEM_ADMIN && role.isBuiltIn()
                && role.getOrganizationId() == null;
    }

    public static boolean appliesToAssignment(io.dataease.enterprise.domain.RoleEntity role, Long organizationId) {
        return role != null && organizationId != null && (systemAdministrator(role)
                || (role.getTypeCode() != SYSTEM_ADMIN && organizationId.equals(role.getOrganizationId())));
    }

    private EnterpriseRoles() {}
}
