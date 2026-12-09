package io.dataease.enterprise.security;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueryIdentityReaderTest {
    @Test void readsCommittedSessionAndRoleFactsWithoutTrustingTokenPrivileges(){
        var jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:query_identity_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("CREATE TABLE core_user(id BIGINT PRIMARY KEY, enabled BOOLEAN, locked BOOLEAN)");
        jdbc.execute("CREATE TABLE core_org(id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE core_user_session(id VARCHAR(64) PRIMARY KEY,user_id BIGINT,org_id BIGINT,expires_at BIGINT,revoked_at BIGINT)");
        jdbc.execute("CREATE TABLE core_role(id BIGINT PRIMARY KEY,type_code INT,built_in BOOLEAN,org_id BIGINT)");
        jdbc.execute("CREATE TABLE core_user_role(user_id BIGINT,org_id BIGINT,role_id BIGINT)");
        jdbc.execute("CREATE TABLE core_org_member(user_id BIGINT,org_id BIGINT)");
        jdbc.update("INSERT INTO core_user VALUES(1,TRUE,FALSE)");
        jdbc.update("INSERT INTO core_org VALUES(2),(3)");
        jdbc.update("INSERT INTO core_user_session VALUES('s',1,2,?,NULL)",System.currentTimeMillis()+60000);
        jdbc.update("INSERT INTO core_org_member VALUES(1,2)");
        jdbc.update("INSERT INTO core_role VALUES(1,10,FALSE,NULL),(2,9,TRUE,3),(3,9,TRUE,2),(4,10,TRUE,NULL)");
        jdbc.update("INSERT INTO core_user_role VALUES(1,2,1),(1,2,2)");
        var jwt=mock(EnterpriseJwtService.class);
        when(jwt.signedClaims("token")).thenReturn(new EnterpriseJwtService.Claims(1L,2L,"s",Long.MAX_VALUE,true));
        var access=mock(EnterpriseAccessService.class);
        var reader=new QueryIdentityReader(jdbc,jwt,access);
        assertEquals(new EnterpriseIdentityContext.Identity(1L,2L,false,false,"s",true),reader.verify("token"));
        jdbc.update("INSERT INTO core_user_role VALUES(1,2,3)");
        assertTrue(reader.verify("token").organizationAdmin());
        jdbc.update("DELETE FROM core_org_member");
        assertThrows(SecurityException.class,()->reader.verify("token"));
        jdbc.update("INSERT INTO core_user_role VALUES(1,3,4)");
        assertTrue(reader.verify("token").systemAdmin());
        jdbc.update("UPDATE core_user SET locked=TRUE");
        assertThrows(SecurityException.class,()->reader.verify("token"));
        jdbc.update("UPDATE core_user SET locked=FALSE");
        jdbc.update("UPDATE core_user_session SET revoked_at=1");
        assertThrows(SecurityException.class,()->reader.verify("token"));
        jdbc.update("UPDATE core_user_session SET revoked_at=NULL,expires_at=1");
        assertThrows(SecurityException.class,()->reader.verify("token"));
        verifyNoInteractions(access);
    }
}
