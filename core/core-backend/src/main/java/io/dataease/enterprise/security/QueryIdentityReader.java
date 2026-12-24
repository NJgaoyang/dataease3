package io.dataease.enterprise.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

/** Fresh committed identity facts, not an authentication/authorization cache.
 * Mirrors EnterpriseAccessService.authenticate and EnterpriseJwtService.verify. */
@Service
public class QueryIdentityReader {
    private final JdbcTemplate jdbc;
    private final EnterpriseJwtService jwt;
    private final EnterpriseAccessService access;
    @Value("${dataease.query.identity-join:true}") private boolean enabled=true;
    public QueryIdentityReader(JdbcTemplate jdbc,EnterpriseJwtService jwt,EnterpriseAccessService access){
        this.jdbc=jdbc;this.jwt=jwt;this.access=access;
    }
    public EnterpriseIdentityContext.Identity verify(String token) {
        if(!enabled)return access.identity(jwt.verify(token));
        var claims=jwt.signedClaims(token);
        long now=System.currentTimeMillis();
        var rows=jdbc.query("""
            SELECT
              EXISTS(SELECT 1 FROM core_user_role m JOIN core_role r ON r.id=m.role_id
                WHERE m.user_id=u.id AND m.org_id IS NOT NULL AND r.type_code=10
                  AND r.built_in=TRUE AND r.org_id IS NULL) AS sys_admin,
              EXISTS(SELECT 1 FROM core_user_role m JOIN core_role r ON r.id=m.role_id
                WHERE m.user_id=u.id AND m.org_id=s.org_id AND r.org_id=m.org_id
                  AND r.type_code=9) AS org_admin,
              EXISTS(SELECT 1 FROM core_org_member m WHERE m.user_id=u.id AND m.org_id=s.org_id) AS member
            FROM core_user_session s JOIN core_user u ON u.id=s.user_id
              JOIN core_org o ON o.id=s.org_id
            WHERE s.id=? AND s.user_id=? AND s.org_id=?
              AND s.revoked_at IS NULL AND s.expires_at>? AND u.enabled=TRUE AND u.locked=FALSE
            """,(rs,i)->new boolean[]{rs.getBoolean(1),rs.getBoolean(2),rs.getBoolean(3)},
                claims.sessionId(),claims.userId(),claims.organizationId(),now);
        if(rows.size()!=1 || (!rows.getFirst()[0]&&!rows.getFirst()[2]))
            throw new SecurityException("query session or membership invalid");
        var roles=rows.getFirst();
        return new EnterpriseIdentityContext.Identity(claims.userId(),claims.organizationId(),
                roles[0],roles[1],claims.sessionId(),claims.mfaVerified(), claims.mobile());
    }
}
