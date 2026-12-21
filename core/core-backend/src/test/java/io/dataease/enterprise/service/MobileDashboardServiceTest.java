package io.dataease.enterprise.service;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.api.permissions.auth.vo.PermissionValVO;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MobileDashboardServiceTest extends MessageSourceTestSupport {
    private ResourceAuthorizationService authorization;
    private QueryPolicyGuard policy;
    private QueryPolicyGuard.Snapshot snapshot;
    private MobileDashboardService service;
    private JdbcTemplate jdbc;
    private static final long LARGE = 7534457799065997312L;

    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:mobile_"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa",""));
        jdbc.execute("""
                CREATE TABLE data_visualization_info (
                    id BIGINT PRIMARY KEY, name VARCHAR(255), pid BIGINT, org_id BIGINT,
                    node_type VARCHAR(16), type VARCHAR(20), status INT, delete_flag BOOLEAN,
                    create_time BIGINT, update_time BIGINT, mobile_layout BOOLEAN)
                """);
        jdbc.execute("CREATE TABLE core_resource (resource_type VARCHAR(32), resource_id BIGINT, org_id BIGINT, leaf BOOLEAN, PRIMARY KEY(resource_type,resource_id))");
        authorization=mock(ResourceAuthorizationService.class);
        policy=mock(QueryPolicyGuard.class);
        snapshot=new QueryPolicyGuard.Snapshot(1,null,null);
        when(policy.capture()).thenReturn(snapshot);
        when(policy.capturePermissions()).thenReturn(snapshot);
        service=new MobileDashboardService(jdbc,authorization,policy);
        row(LARGE,10L,"dashboard","leaf",1,false,0L,10);
        row(11,10L,"dashboard","leaf",2,false,0L,20);
        row(12,10L,"dashboard","leaf",0,false,0L,30);
        row(13,10L,"dataV","leaf",1,false,0L,40);
        row(14,10L,"dashboard","folder",1,false,0L,50);
        row(15,10L,"dashboard","leaf",1,true,0L,60);
        row(16,10L,"dashboard","leaf",1,false,-1L,70);
        row(17,11L,"dashboard","leaf",1,false,0L,80);
        row(18,10L,"dashboard","leaf",1,false,0L,90);
        jdbc.update("UPDATE core_resource SET org_id=11 WHERE resource_id=18");
        row(19,10L,"dashboard","leaf",1,false,0L,100);
        jdbc.update("DELETE FROM core_resource WHERE resource_id=19");
        row(20,10L,"dashboard","leaf",1,false,0L,110);
        jdbc.update("UPDATE core_resource SET leaf=false WHERE resource_id=20");
    }
    private void row(long id,long org,String type,String node,int status,boolean deleted,long pid,long time){
        jdbc.update("INSERT INTO data_visualization_info VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                id,"report-"+id,pid,org,node,type,status,deleted,time,time,true);
        jdbc.update("INSERT INTO core_resource VALUES(?,?,?,?)",type.equals("dashboard")?"panel":"screen",id,org,node.equals("leaf"));
    }
    private void actor(boolean system,boolean org){
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L,10L,system,org,"session",true));
    }
    private static PermissionValVO read(){return new PermissionValVO(1,0);}
    @AfterEach void cleanup(){
        EnterpriseIdentityContext.clear();
        jdbc.execute("DROP ALL OBJECTS");
    }
    @Test void normalUserOnlySeesGrantedPublishedDashboardAndLongIdsStayStrings(){
        actor(false,false);
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(11L,LARGE)))
                .thenReturn(Map.of(LARGE,read(),11L,new PermissionValVO(0,0)));
        assertEquals(List.of(new MobileDashboardService.Dashboard(Long.toString(LARGE),"report-"+LARGE)),service.list());
        verify(policy).requireCurrent(snapshot);
    }
    @Test void orgAdminOnlySeesOwnOrganizationAndPublishedCoreVersions(){
        actor(false,true);
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(11L,LARGE)))
                .thenReturn(Map.of(11L,read(),LARGE,read()));
        assertEquals(List.of("11",Long.toString(LARGE)),service.list().stream().map(MobileDashboardService.Dashboard::id).toList());
    }
    @Test void systemAdminSeesAllOrganizationsButNotDraftsScreensOrBrokenCatalog(){
        actor(true,false);
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(17L,11L,LARGE)))
                .thenReturn(Map.of(17L,read(),11L,read(),LARGE,read()));
        assertEquals(List.of("17","11",Long.toString(LARGE)),service.list().stream().map(MobileDashboardService.Dashboard::id).toList());
    }
    @Test void directPreviewRejectsUnauthorizedAndWrongType(){
        actor(false,false);
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(LARGE))).thenReturn(Map.of(LARGE,read()));
        assertEquals(Long.toString(LARGE),service.requireDashboard(LARGE).id());
        for(long id:new long[]{11,12,13,14,15,16,17,18,19,20})
            assertThrows(DEException.class,()->service.requireDashboard(id));
    }
    @Test void onlyExplicitlyEnabledPublishedDashboardsAppearEvenForSystemAdmin() {
        actor(true, false);
        jdbc.update("UPDATE data_visualization_info SET mobile_layout=false WHERE id=11");
        jdbc.update("UPDATE data_visualization_info SET mobile_layout=NULL WHERE id=17");
        when(authorization.currentBusinessPermissions(eq(BusiResourceEnum.PANEL), anyCollection()))
                .thenReturn(Map.of(11L, read(), 17L, read(), LARGE, read()));
        var first = service.catalog("7.10.1.1.0");
        assertEquals(List.of(Long.toString(LARGE)), first.items().stream()
                .map(MobileDashboardService.Entry::id).toList());
        assertEquals(List.of(service.requireDashboard(LARGE)), service.list());
        assertThrows(DEException.class, () -> service.requireDashboard(11L));
        assertThrows(DEException.class, () -> service.requireDashboard(17L));

        jdbc.update("UPDATE data_visualization_info SET mobile_layout=false WHERE id=?", LARGE);
        when(policy.capture()).thenReturn(new QueryPolicyGuard.Snapshot(2, null, null, 1, false));
        var refreshed = service.catalog(first.revision());
        assertEquals(List.of(), refreshed.items());
        assertNull(service.catalog(refreshed.revision()).items());
        assertThrows(DEException.class, () -> service.requireDashboard(LARGE));
    }
    @Test void noVerifiedIdentityNeverLoadsData(){
        assertThrows(DEException.class,service::list);
        verifyNoInteractions(authorization,policy);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L,10L,false,false,"s",false));
        assertThrows(DEException.class,service::list);
        verifyNoInteractions(authorization,policy);
    }
    @Test void permissionRevokedDuringReadRejectsEntireResponse(){
        actor(false,false);
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(11L,LARGE))).thenReturn(Map.of(LARGE,read()));
        doThrow(new IllegalStateException("stale")).when(policy).requireCurrent(snapshot);
        assertThrows(IllegalStateException.class,service::list);
    }
    @Test void catalogRechecksPermissionsAndOnlyIncludesAuthorizedFolderLabels() {
        actor(false, false);
        jdbc.update("UPDATE data_visualization_info SET pid=14, update_time=123 WHERE id=11");
        when(authorization.currentBusinessPermissions(BusiResourceEnum.PANEL,List.of(11L,14L,LARGE)))
                .thenReturn(Map.of(11L,read())).thenReturn(Map.of(11L,read(),14L,read()));
        var result = service.catalog(null);
        assertEquals(1, result.items().size());
        assertNull(result.items().getFirst().category());
        assertNull(service.catalog(result.revision()).items());
        var refreshed = service.catalog("outdated");
        assertEquals("report-14", refreshed.items().getFirst().category());
        assertEquals(123L, refreshed.items().getFirst().updatedAt());
        verify(authorization, times(2)).currentBusinessPermissions(eq(BusiResourceEnum.PANEL), anyCollection());
    }
}
