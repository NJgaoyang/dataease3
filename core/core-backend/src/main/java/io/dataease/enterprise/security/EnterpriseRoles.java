package io.dataease.enterprise.security;

public final class EnterpriseRoles {
    public static final int CUSTOM = 0;
    // Legacy storage codes identify the two default templates only.
    public static final int USER = CUSTOM;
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

    public static int effectiveType(int storedType) {
        return storedType == ORG_ADMIN || storedType == SYSTEM_ADMIN ? storedType : CUSTOM;
    }

    public static boolean businessRole(io.dataease.enterprise.domain.RoleEntity role) {
        return role != null && (role.getTypeCode() == USER || role.getTypeCode() == ANALYST)
                && role.getOrganizationId() != null;
    }

    public static int newRoleType(Integer requested) {
        // Old clients may still send ANALYST; it creates a custom role without implicit grants.
        if (requested == null || requested == USER || requested == ANALYST) return CUSTOM;
        throw new IllegalArgumentException("请使用内置管理员角色，新增角色仅支持自定义角色");
    }

    private EnterpriseRoles() {}
}
