package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ResourceAuthorizationServiceTest extends io.dataease.testutil.MessageSourceTestSupport {
    private ResourceRepository resources;
    private UserRepository users;
    private ResourceGrantRepository grants;
    private MembershipService memberships;
    private EnterpriseAccessService access;
    private ResourceAuthorizationService service;

    @BeforeEach
    void setUp(){
        resources=mock(ResourceRepository.class);
        grants=mock(ResourceGrantRepository.class);
        users=mock(UserRepository.class);
        RoleRepository roles=mock(RoleRepository.class);
        memberships=mock(MembershipService.class);
        access=mock(EnterpriseAccessService.class);
        service=new ResourceAuthorizationService(resources,grants,users,roles,memberships,access);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"dataPolicyRevision",mock(io.dataease.enterprise.security.DataPolicyRevision.class));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"rowPolicies",mock(RowPolicyRepository.class));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"columnPolicies",mock(ColumnPolicyRepository.class));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,false,false,"s",true));
    }

    @AfterEach
    void clear(){EnterpriseIdentityContext.clear();}

    @Test
    void metricAlertMenuCannotBeDelegatedToViewers() {
        long menu = io.dataease.enterprise.init.EnterpriseMenuBootstrap.METRIC_ALERT;
        assertThat(service.currentReadableMenus(List.of(menu))).isEmpty();
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, false, true, "s", true));
        assertThat(service.currentReadableMenus(List.of(menu))).containsExactly(menu);
    }

    @Test
    void datasetDeletionRemovesPoliciesAndGrants() {
        var rowPolicies = mock(RowPolicyRepository.class);
        var columnPolicies = mock(ColumnPolicyRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"rowPolicies",rowPolicies);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"columnPolicies",columnPolicies);
        var dataset=resource(200L,null);
        var grant=grant(200L,"USER",100L,10L,AuthEnum.READ.getWeight());
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(grant));
        var revision=(DataPolicyRevision)org.springframework.test.util.ReflectionTestUtils.getField(service,"dataPolicyRevision");
        service.forgetPersisted(BusiResourceEnum.DATASET,200L,true);
        verify(revision).bumpIsolatedDeletion(200L,null);
        verify(revision,never()).bump();
        verify(rowPolicies).deleteByDatasetId(200L);
        verify(columnPolicies).deleteByDatasetId(200L);
        verify(grants).delete(grant);
        verify(resources).delete(dataset);
    }

    @Test
    void businessNameCheckDoesNotLeakOtherOrganizationNames() {
        var foreign = resource(201L, null);
        foreign.setOrganizationId(11L);
        foreign.setName("sales");
        foreign.setLeaf(true);
        when(resources.findByResourceTypeAndOrganizationId("datasource", 10L)).thenReturn(List.of(foreign));
        Assertions.assertDoesNotThrow(() -> service.requireAvailableBusinessName(
                BusiResourceEnum.DATASOURCE, null, 0L, "sales", true));
        var local = resource(202L, null);
        local.setName("sales");
        local.setLeaf(true);
        when(resources.findByResourceTypeAndOrganizationId("datasource", 10L)).thenReturn(List.of(local));
        Assertions.assertThrows(io.dataease.exception.DEException.class, () -> service.requireAvailableBusinessName(
                BusiResourceEnum.DATASOURCE, null, 0L, "sales", true));
    }

    @Test
    void persistedBusinessCannotSilentlyAdoptMissingOrDuplicateCatalogRow() {
        Assertions.assertThrows(io.dataease.exception.DEException.class, () -> service.recordPersisted(
                BusiResourceEnum.DATASET, 300L, 0L, "sales", true, false));
        when(resources.findByResourceTypeAndResourceId("dataset", 300L)).thenReturn(Optional.of(resource(300L, null)));
        Assertions.assertThrows(io.dataease.exception.DEException.class, () -> service.recordPersisted(
                BusiResourceEnum.DATASET, 300L, 0L, "sales", true, true));
        verify(resources, never()).save(any());
    }

    @Test
    void existingCanvasDraftDoesNotInvalidateAuthorizationButMoveDoes(){
        var revision=mock(DataPolicyRevision.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"dataPolicyRevision",revision);
        var panel=resource(400L,null);
        panel.setResourceType("panel");
        panel.setLeaf(true);
        panel.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("panel",400L)).thenReturn(Optional.of(panel));
        service.recordPersisted(BusiResourceEnum.PANEL,400L,0L,"new name",true,false,true);
        verify(revision).bumpBusiness();
        service.recordPersisted(BusiResourceEnum.PANEL,400L,0L,"new name",true,false,true,true);
        verify(revision).bumpLocalPublicationBusiness();
        verify(revision,never()).bump();
        // Moving to the active virtual organization root is an ACL hierarchy change.
        service.recordPersisted(BusiResourceEnum.PANEL,400L,10L,"new name",true,false,true);
        verify(revision).bump();
    }

    @Test
    void datasetContentUpdateInvalidatesOnlyThatDataset(){
        var revision=mock(DataPolicyRevision.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"dataPolicyRevision",revision);
        var dataset=resource(401L,null);
        dataset.setLeaf(true);
        dataset.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",401L)).thenReturn(Optional.of(dataset));
        service.recordPersisted(BusiResourceEnum.DATASET,401L,0L,"sales",true,false);
        verify(revision).bumpDataset(401L);
        verify(revision,never()).bump();
        service.recordPersisted(BusiResourceEnum.DATASET,401L,10L,"sales",true,false);
        verify(revision).bump();
    }

    @Test
    void retiredFillingResourceCannotBeGrantedEvenToSystemAdministrator(){
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        Assertions.assertFalse(service.check(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(
                401L,BusiResourceEnum.DATA_FILLING,AuthEnum.MANAGE)));
        Assertions.assertTrue(service.currentBusinessPermissions(BusiResourceEnum.DATA_FILLING,List.of(401L)).isEmpty());
        verifyNoInteractions(resources);
    }

    @Test
    void customRolesUseGrantUnionWithoutTypeLimits(){
        var dataset=resource(200L,null);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(20L,21L));
        var read=grant(200L,"ROLE",20L,10L,AuthEnum.READ.getWeight());
        var edit=grant(200L,"ROLE",21L,10L,AuthEnum.MANAGE.getWeight());
        var foreign=grant(200L,"ROLE",20L,11L,AuthEnum.AUTH.getWeight());
        edit.setPermissionExt(1);
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(read,edit,foreign));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.MANAGE))).isTrue();
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.EXPORT))).isTrue();
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.AUTH))).isFalse();
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(20L));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.MANAGE))).isFalse();
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ))).isTrue();
    }

    @Test
    void userGrantEditorShowsRoleGrantsAsOriginsNotDirectGrants(){
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        when(access.hasOrganization(301L,10L)).thenReturn(true);
        var role=new RoleEntity();
        role.setId(20L);role.setName("财务");role.setOrganizationId(10L);role.setTypeCode(0);
        when(memberships.rolesFor(301L,10L)).thenReturn(List.of(role));
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(resource(200L,null)));
        var g=grant(200L,"ROLE",20L,10L,AuthEnum.MANAGE.getWeight());
        when(grants.findBySubjectTypeAndSubjectIdAndResourceType("ROLE",20L,"dataset")).thenReturn(List.of(g));
        var request=new io.dataease.api.permissions.auth.dto.BasePermissionRequest();
        request.setFlag("dataset");request.setType(0);request.setId(301L);request.setOid(10L);
        var permission=service.subjectPermission(request);
        assertThat(permission.getPermissions()).isEmpty();
        assertThat(permission.getPermissionOrigins()).hasSize(1);
        assertThat(permission.getPermissionOrigins().getFirst().getId()).isEqualTo(20L);
        assertThat(permission.getPermissionOrigins().getFirst().getPermissions().getFirst().getWeight()).isEqualTo(7);
    }

    @Test
    void legacyGlobalMenuGrantCannotPromoteBusinessRole(){
        var menu=resource(111L,null);menu.setResourceType("menu");
        when(resources.findByResourceTypeAndResourceId("menu",111L)).thenReturn(Optional.of(menu));
        when(grants.findByResourceTypeAndResourceId("menu",111L)).thenReturn(List.of(grant(111L,"USER",100L,10L,9)));
        assertThat(service.check(new BusiPerCheckDTO(111L,BusiResourceEnum.MENU,AuthEnum.READ))).isFalse();
        assertThat(service.check(new BusiPerCheckDTO(111L,BusiResourceEnum.MENU,AuthEnum.AUTH))).isFalse();
    }

    @Test
    void resourceGrantEditorShowsOnlyRoleInheritanceForActualOrganizationMembers(){
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        var roleRepository=(RoleRepository)org.springframework.test.util.ReflectionTestUtils.getField(service,"roles");
        var assignments=mock(MembershipRepository.class);
        var orgMembers=mock(OrgMemberRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"roleAssignments",assignments);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"orgMembers",orgMembers);
        var role=new RoleEntity();role.setId(20L);role.setName("财务");role.setOrganizationId(10L);
        when(roleRepository.findAllById(any())).thenReturn(List.of(role));
        var member=new OrgMemberEntity();member.setUserId(301L);member.setOrganizationId(10L);
        when(orgMembers.findByOrganizationId(10L)).thenReturn(List.of(member));
        var assignment=new MembershipEntity();assignment.setUserId(301L);assignment.setOrganizationId(10L);assignment.setRoleId(20L);
        var stale=new MembershipEntity();stale.setUserId(302L);stale.setOrganizationId(10L);stale.setRoleId(20L);
        when(assignments.findByOrganizationId(10L)).thenReturn(List.of(assignment,stale));
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(resource(200L,null)));
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(grant(200L,"ROLE",20L,10L,7)));
        var request=new io.dataease.api.permissions.auth.dto.BasePermissionRequest();
        request.setFlag("dataset");request.setType(0);request.setId(200L);
        var result=service.resourcePermission(request);
        assertThat(result.getPermissions()).isEmpty();
        assertThat(result.getPermissionOrigins()).hasSize(1);
        assertThat(result.getPermissionOrigins().getFirst().getPermissions()).hasSize(1);
        assertThat(result.getPermissionOrigins().getFirst().getPermissions().getFirst().getId()).isEqualTo(301L);
    }

    @Test
    void exportScopeAllowsOnlySystemAdministratorAcrossOrganizations() {
        var foreign = resource(203L, null);
        foreign.setOrganizationId(11L);
        foreign.setLeaf(true);
        when(resources.findByResourceTypeAndResourceId("dataset", 203L)).thenReturn(Optional.of(foreign));
        Assertions.assertThrows(RuntimeException.class, () -> service.requireExportDatasetScope(203L, 100L, 10L));
        when(access.isSystemAdmin(100L)).thenReturn(true);
        Assertions.assertDoesNotThrow(() -> service.requireExportDatasetScope(203L, 100L, 10L));
        Assertions.assertThrows(RuntimeException.class,
                () -> service.requireReferenceOrganization(BusiResourceEnum.DATASET, 203L, 10L));
    }

    @Test
    void grantEncodingAcceptsOnlyDeclaredWeightsAndDecimalBits(){
        for(int weight : new int[]{0,1,2,4,5,6,7,9}) assertThat(ResourceAuthorizationService.validWeight(weight)).isTrue();
        for(int weight : new int[]{-1,3,8,10,999}) assertThat(ResourceAuthorizationService.validWeight(weight)).isFalse();
        for(int ext : new int[]{0,1,10,11,100,101,110,111}) assertThat(ResourceAuthorizationService.validExt(ext)).isTrue();
        for(int ext : new int[]{-1,2,20,112,1000}) assertThat(ResourceAuthorizationService.validExt(ext)).isFalse();
    }

    @Test
    void systemAdministratorTreeUsesAuthenticatedIdentityWithoutPerNodeRoleLookup() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        var node = new io.dataease.model.BusiNodeVO();
        node.setId(200L);
        node.setName("Other user's dataset");
        node.setLeaf(true);
        when(resources.findByResourceTypeAndResourceIdIn(eq("dataset"), anyCollection()))
                .thenReturn(List.of(resource(200L,null)));
        var result = service.filterBusinessTree(BusiResourceEnum.DATASET, List.of(node));
        assertThat(result).containsExactly(node);
        assertThat(node.getWeight()).isEqualTo(AuthEnum.AUTH.getWeight());
        assertThat(node.getExt()).isEqualTo(111);
        verifyNoInteractions(users, grants, memberships);
        verify(resources).findByResourceTypeAndResourceIdIn(eq("dataset"), anyCollection());
    }

    @Test
    void systemAdministratorCannotAuthorizeMissingResourceButCanReadForeignResource() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        var foreign = resource(200L,null);
        foreign.setOrganizationId(11L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(foreign));
        when(resources.findByResourceTypeAndResourceIdIn(eq("dataset"),anyCollection())).thenReturn(List.of(foreign));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ))).isTrue();
        assertThat(service.check(new BusiPerCheckDTO(999L,BusiResourceEnum.DATASET,AuthEnum.READ))).isFalse();
        assertThat(service.check(new BusiPerCheckDTO(0L,BusiResourceEnum.DATASET,AuthEnum.READ))).isFalse();
        var batch=service.currentBusinessPermissions(BusiResourceEnum.DATASET,List.of(200L,999L));
        assertThat(batch.get(200L).getWeight()).isEqualTo(service.currentPermission(BusiResourceEnum.DATASET,200L).getWeight());
        assertThat(batch.get(999L).getWeight()).isZero();
    }

    @Test
    void systemAdministratorReadsGloballyButMutationsRequireTargetOrganizationSession() {
        var foreign = resource(200L,null);
        foreign.setOrganizationId(11L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(foreign));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,false,"s",true));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ))).isTrue();
        Assertions.assertThrows(io.dataease.exception.DEException.class, () ->
                service.requireAvailableBusinessName(BusiResourceEnum.DATASET,200L,0L,"updated",true));
        Assertions.assertThrows(io.dataease.exception.DEException.class, () ->
                service.requireDeleteSubtree(BusiResourceEnum.DATASET,200L,id->List.of()));
        // Simulate a verified session after switching organization. No grant is required.
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,11L,true,false,"new-session",true));
        Assertions.assertDoesNotThrow(() ->
                service.requireAvailableBusinessName(BusiResourceEnum.DATASET,200L,0L,"updated",true));
        Assertions.assertDoesNotThrow(() ->
                service.requireDeleteSubtree(BusiResourceEnum.DATASET,200L,id->List.of()));
        verifyNoInteractions(grants,memberships);
        verify(resources,never()).delete(any());
    }

    @Test
    void batchDatasourcePermissionsMatchIndividualChecksAndPreserveOrganizationIsolation() {
        var child = resource(200L, 201L);
        child.setResourceType("datasource");
        var parent = resource(201L, null);
        parent.setResourceType("datasource");
        parent.setLeaf(false);
        var owned = resource(202L, null);
        owned.setResourceType("datasource");
        owned.setOwnerId(100L);
        var foreign = resource(203L, null);
        foreign.setResourceType("datasource");
        foreign.setOrganizationId(11L);
        var grant = grant(201L, "ROLE", 300L, 10L, AuthEnum.MANAGE.getWeight());
        when(resources.findByResourceTypeAndOrganizationId("datasource", 10L))
                .thenReturn(List.of(child, parent, owned, foreign));
        when(grants.findByResourceTypeAndOrganizationId("datasource", 10L)).thenReturn(List.of(grant));
        when(memberships.roleIds(100L, 10L)).thenReturn(List.of(300L));
        var batch = service.currentBusinessPermissions(BusiResourceEnum.DATASOURCE, List.of(200L, 202L, 203L, 999L));
        assertThat(batch.get(200L).getWeight()).isEqualTo(AuthEnum.MANAGE.getWeight());
        assertThat(batch.get(202L).getWeight()).isEqualTo(AuthEnum.AUTH.getWeight());
        assertThat(batch.get(203L).getWeight()).isZero();
        assertThat(batch.get(999L).getWeight()).isZero();
        verify(resources).findByResourceTypeAndOrganizationId("datasource", 10L);
        verify(grants).findByResourceTypeAndOrganizationId("datasource", 10L);
        verify(memberships).roleIds(100L, 10L);
        verify(resources, never()).findByResourceTypeAndResourceId(anyString(), anyLong());
        when(resources.findByResourceTypeAndResourceId("datasource", 200L)).thenReturn(Optional.of(child));
        when(resources.findByResourceTypeAndResourceId("datasource", 201L)).thenReturn(Optional.of(parent));
        when(grants.findByResourceTypeAndResourceId("datasource", 201L)).thenReturn(List.of(grant));
        assertThat(service.currentPermission(BusiResourceEnum.DATASOURCE, 200L).getWeight())
                .isEqualTo(batch.get(200L).getWeight());
    }

    @Test
    void incompleteMfaCannotUseAdministratorResourcePermissions() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", false));
        assertThat(service.check(new BusiPerCheckDTO(200L, BusiResourceEnum.DATASOURCE, AuthEnum.READ))).isFalse();
        assertThat(service.currentPermission(BusiResourceEnum.DATASOURCE, 200L).getWeight()).isZero();
        assertThat(service.currentBusinessPermissions(BusiResourceEnum.DATASOURCE, List.of(200L))).isEmpty();
        verifyNoInteractions(resources, grants, memberships);
    }

    @Test
    void organizationAdministratorBatchDoesNotRequireExplicitDatasourceGrant() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, false, true, "s", true));
        var local = resource(200L, null);
        local.setResourceType("datasource");
        var foreign = resource(201L, null);
        foreign.setResourceType("datasource");
        foreign.setOrganizationId(11L);
        when(resources.findByResourceTypeAndOrganizationId("datasource", 10L)).thenReturn(List.of(local, foreign));
        var batch = service.currentBusinessPermissions(BusiResourceEnum.DATASOURCE, List.of(200L, 201L, 999L));
        assertThat(batch.get(200L).getWeight()).isEqualTo(AuthEnum.AUTH.getWeight());
        assertThat(batch.get(201L).getWeight()).isZero();
        assertThat(batch.get(999L).getWeight()).isZero();
        verifyNoInteractions(grants, memberships);
    }

    @Test
    void ordinaryUserDoesNotSeeUnregisteredBusinessTreeResource() {
        var node = new io.dataease.model.BusiNodeVO();
        node.setId(200L);
        assertThat(service.filterBusinessTree(BusiResourceEnum.DATASET, List.of(node))).isEmpty();
    }

    @Test
    void organizationAdminHasImplicitBusinessPermissionsOnlyInActiveOrganization() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,false,true,"s",true));
        for (BusiResourceEnum kind : List.of(BusiResourceEnum.DATASOURCE, BusiResourceEnum.DATASET,
                BusiResourceEnum.PANEL, BusiResourceEnum.SCREEN)) {
            String type = kind.name().toLowerCase(Locale.ROOT);
            var local = resource(200L, null);
            local.setResourceType(type);
            local.setOwnerId(900L);
            var foreign = resource(201L, null);
            foreign.setResourceType(type);
            foreign.setOrganizationId(11L);
            var unassigned = resource(202L, null);
            unassigned.setResourceType(type);
            unassigned.setOrganizationId(null);
            when(resources.findByResourceTypeAndResourceId(type, 200L)).thenReturn(Optional.of(local));
            when(resources.findByResourceTypeAndResourceId(type, 201L)).thenReturn(Optional.of(foreign));
            when(resources.findByResourceTypeAndResourceId(type, 202L)).thenReturn(Optional.of(unassigned));
            for (AuthEnum permission : AuthEnum.values()) {
                assertThat(service.check(new BusiPerCheckDTO(200L, kind, permission))).isTrue();
                assertThat(service.check(new BusiPerCheckDTO(201L, kind, permission))).isFalse();
                assertThat(service.check(new BusiPerCheckDTO(202L, kind, permission))).isFalse();
                assertThat(service.check(new BusiPerCheckDTO(999L, kind, permission))).isFalse();
            }
        }
        verifyNoInteractions(grants);
    }

    @Test
    void organizationAdminHasBusinessMenusButNotGlobalSettings() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,false,true,"s",true));
        for (long menu : new long[]{2L, 3L, 5L, 6L, 8L, 9L, 920004L, 920012L}) {
            assertThat(service.check(new BusiPerCheckDTO(menu, BusiResourceEnum.MENU, AuthEnum.AUTH))).isTrue();
        }
        assertThat(service.check(new BusiPerCheckDTO(7L, BusiResourceEnum.MENU, AuthEnum.READ))).isTrue();
        for (long menu : new long[]{7L, 111L, 16L, 28L, 100L, 920007L}) {
            assertThat(service.check(new BusiPerCheckDTO(menu, BusiResourceEnum.MENU, AuthEnum.MANAGE))).isFalse();
        }
    }

    @Test
    void resolvedOrganizationAdminReceivesSameImplicitBusinessPermission() {
        var user = mock(UserEntity.class);
        when(user.isEnabled()).thenReturn(true);
        when(users.findById(100L)).thenReturn(Optional.of(user));
        when(access.hasOrganization(100L, 10L)).thenReturn(true);
        when(access.isOrganizationAdmin(100L, 10L)).thenReturn(true);
        when(resources.findByResourceTypeAndResourceId("dataset", 200L))
                .thenReturn(Optional.of(resource(200L, null)));
        assertThat(service.checkFor(100L, 10L,
                new BusiPerCheckDTO(200L, BusiResourceEnum.DATASET, AuthEnum.EXPORT))).isTrue();
    }

    @Test
    void parentRoleGrantIsInheritedWithinActiveOrganization(){
        ResourceEntity child=resource(200L,100L);
        ResourceEntity parent=resource(100L,null);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(child));
        when(resources.findByResourceTypeAndResourceId("dataset",100L)).thenReturn(Optional.of(parent));
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(300L));
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of());
        ResourceGrantEntity grant=grant(100L,"ROLE",300L,10L,AuthEnum.READ.getWeight());
        when(grants.findByResourceTypeAndResourceId("dataset",100L)).thenReturn(List.of(grant));

        boolean allowed=service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ));

        assertThat(allowed).isTrue();
    }

    @Test
    void exportPermissionsUseIndependentExtBits(){
        ResourceEntity dataset=resource(200L,null);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(300L));
        ResourceGrantEntity grant=grant(200L,"ROLE",300L,10L,4);
        grant.setPermissionExt(1);
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(grant));

        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.EXPORT))).isTrue();
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.EXPORT_VIEW))).isFalse();
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.EXPORT_DETAIL))).isFalse();
    }

    @Test
    void grantFromAnotherOrganizationIsIgnored(){
        ResourceEntity dataset=resource(200L,null);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(300L));
        when(grants.findByResourceTypeAndResourceId("dataset",200L))
                .thenReturn(List.of(grant(200L,"ROLE",300L,11L,AuthEnum.MANAGE.getWeight())));

        boolean allowed=service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ));

        assertThat(allowed).isFalse();
    }

    @Test
    void resourceCannotMoveUnderUnauthorizedParent(){
        ResourceEntity source=resource(200L,null);source.setOwnerId(100L);
        ResourceEntity parent=resource(201L,null);parent.setLeaf(false);parent.setOwnerId(900L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(source));
        when(resources.findByResourceTypeAndResourceId("dataset",201L)).thenReturn(Optional.of(parent));
        var move=new io.dataease.api.permissions.auth.dto.BusiResourceMover();
        move.setId(200L);move.setPid(201L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.move(move));
        verify(resources,never()).save(any());
    }

    @Test
    void authorizedUserListExcludesOtherOrganizationsAndRevokedMembers(){
        ResourceEntity dataset=resource(200L,null);dataset.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(
                grant(200L,"USER",301L,10L,AuthEnum.READ.getWeight()),
                grant(200L,"USER",302L,11L,AuthEnum.READ.getWeight()),
                grant(200L,"USER",303L,10L,AuthEnum.READ.getWeight())));
        when(access.hasOrganization(301L,10L)).thenReturn(true);
        UserEntity member=mock(UserEntity.class);when(member.isEnabled()).thenReturn(true);
        when(users.findById(301L)).thenReturn(Optional.of(member));
        var request=new io.dataease.api.permissions.auth.dto.SubjectByResourceRequest();
        request.setResourceId(200L);
        request.setResourceFlag(BusiResourceEnum.DATASET.getFlag());
        assertThat(service.authorizedUserIds(request)).containsExactly(301L);
    }

    @Test
    void permissionQueryDoesNotTrustClientSuppliedRoles(){
        ResourceEntity dataset=resource(200L,null);dataset.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        when(grants.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(List.of(
                grant(200L,"ROLE",999L,10L,AuthEnum.READ.getWeight()),
                grant(200L,"USER",301L,11L,AuthEnum.READ.getWeight())));
        when(access.hasOrganization(301L,10L)).thenReturn(true);
        UserEntity member=mock(UserEntity.class);when(member.isEnabled()).thenReturn(true);
        when(users.findById(301L)).thenReturn(Optional.of(member));
        when(memberships.roleIds(301L,10L)).thenReturn(List.of(500L));
        var request=new io.dataease.api.permissions.auth.dto.ResourcePermissionRequest();
        request.setResourceType(BusiResourceEnum.DATASET.getFlag());
        request.setResourceIds(List.of(200L));
        var target=new io.dataease.api.permissions.user.vo.UserReciVO(301L);
        target.setRoleIds(List.of(999L));
        request.setTargets(List.of(target));
        var result=service.queryResourcePermission(request).getFirst();
        assertThat(result.isEnable()).isFalse();
        assertThat(result.getRoleIds()).containsExactly(500L);
    }

    @Test
    void referenceCannotTargetOtherOrganizationOrFolderEvenForAdministrator(){
        var dataset=resource(200L,null);
        dataset.setLeaf(true);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L,10L,true,true,"s",true));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->service.requireReferenceOrganization(BusiResourceEnum.DATASET,200L,10L));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.requireReferenceOrganization(BusiResourceEnum.DATASET,200L,11L));
        dataset.setLeaf(false);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.requireReferenceOrganization(BusiResourceEnum.DATASET,200L,10L));
    }

    @Test
    void ownerCannotAccessResourceFromAnotherOrganization(){
        var dataset=resource(200L,null);
        dataset.setOwnerId(100L);
        dataset.setOrganizationId(11L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.AUTH))).isFalse();
    }

    @Test
    void resourceCannotInheritGrantAcrossOrganizationBoundary(){
        var child=resource(200L,201L);
        var parent=resource(201L,null);
        parent.setOrganizationId(11L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(child));
        when(resources.findByResourceTypeAndResourceId("dataset",201L)).thenReturn(Optional.of(parent));
        when(memberships.roleIds(100L,10L)).thenReturn(List.of(300L));
        when(grants.findByResourceTypeAndResourceId("dataset",201L)).thenReturn(List.of(
                grant(201L,"ROLE",300L,10L,AuthEnum.AUTH.getWeight())));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ))).isFalse();
    }

    @Test
    void unassignedLegacyResourceIsNotVisibleToNonSystemAdmin(){
        var dataset=resource(200L,null);
        dataset.setOrganizationId(null);
        dataset.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(dataset));
        assertThat(service.check(new BusiPerCheckDTO(200L,BusiResourceEnum.DATASET,AuthEnum.READ))).isFalse();
    }

    @Test
    void menuEditorExcludesHiddenRoutesAndExcludedExtensionSubtrees() {
        // Use synthetic IDs that do not collide with retired production menu IDs.
        var parent = menu(1000L, 0L, false);
        var visible = menu(101L, parent.getId(), false);
        var hidden = menu(102L, parent.getId(), true);
        var hiddenChild = menu(103L, 102L, false);
        var excluded = menu(io.dataease.enterprise.init.EnterpriseMenuBootstrap.AUDIT, 0L, false);
        var excludedChild = menu(104L, excluded.getId(), false);
        var orphan = menu(105L, 999L, false);
        var cycle = menu(106L, 106L, false);
        var retired = menu(100L, 0L, false);
        var retiredChild = menu(107L, retired.getId(), false);
        var definitions = Map.of(parent.getId(), parent, visible.getId(), visible,
                hidden.getId(), hidden, hiddenChild.getId(), hiddenChild,
                excluded.getId(), excluded, excludedChild.getId(), excludedChild,
                orphan.getId(), orphan, cycle.getId(), cycle,
                retired.getId(), retired, retiredChild.getId(), retiredChild);
        assertThat(ResourceAuthorizationService.isDisplayedMenu(visible, definitions)).isTrue();
        for (var item : List.of(hidden, hiddenChild, excluded, excludedChild, orphan, cycle, retired, retiredChild)) {
            assertThat(ResourceAuthorizationService.isDisplayedMenu(item, definitions)).isFalse();
        }
    }

    @Test
    void retiredSpreadsheetMenuCannotBeAuthorizedEvenBySystemAdmin() {
        var request = new BusiPerCheckDTO(100L, BusiResourceEnum.MENU, AuthEnum.AUTH);
        assertThat(service.check(request)).isFalse();
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        assertThat(service.check(request)).isFalse();
    }

    @Test
    void retiredPluginMenuCannotBeAuthorizedOrRegistered() {
        var request = new BusiPerCheckDTO(28L, BusiResourceEnum.MENU, AuthEnum.AUTH);
        assertThat(service.check(request)).isFalse();
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        assertThat(service.check(request)).isFalse();
        var query = new io.dataease.api.permissions.auth.dto.ResourcePermissionRequest();
        query.setResourceType(BusiResourceEnum.MENU.getFlag());
        query.setResourceIds(List.of(28L));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.queryResourcePermission(query));
        var creator = new io.dataease.api.permissions.auth.dto.BusiResourceCreator();
        creator.setId(28L);
        creator.setFlag("menu");
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.register(creator));
        verify(resources, never()).save(any());
        verify(grants, never()).findByResourceTypeAndResourceId("menu", 28L);
    }

    @Test
    void retiredMenuCannotSupplyInheritedGrants() {
        var child = resource(201L, 28L);
        child.setResourceType("menu");
        var parent = resource(28L, null);
        parent.setResourceType("menu");
        when(resources.findByResourceTypeAndResourceId("menu", 201L)).thenReturn(Optional.of(child));
        when(resources.findByResourceTypeAndResourceId("menu", 28L)).thenReturn(Optional.of(parent));
        assertThat(service.check(new BusiPerCheckDTO(201L, BusiResourceEnum.MENU, AuthEnum.READ))).isFalse();
        verify(grants, never()).findByResourceTypeAndResourceId("menu", 28L);
    }

    @Test
    void systemAdminCannotQueryOrRegisterRetiredMenu() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        var request = new io.dataease.api.permissions.auth.dto.ResourcePermissionRequest();
        request.setResourceType(BusiResourceEnum.MENU.getFlag());
        request.setResourceIds(List.of(100L));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.queryResourcePermission(request));
        verify(grants, never()).findByResourceTypeAndResourceId("menu", 100L);

        var creator = new io.dataease.api.permissions.auth.dto.BusiResourceCreator();
        creator.setId(100L);
        creator.setFlag("menu");
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.register(creator));
        verify(resources, never()).save(any());

        request.setResourceType(BusiResourceEnum.DATASET.getFlag());
        when(resources.findByResourceTypeAndResourceId("dataset", 100L)).thenReturn(Optional.of(resource(100L, null)));
        assertThat(service.queryResourcePermission(request)).isEmpty();
        verify(grants).findByResourceTypeAndResourceId("dataset", 100L);
    }

    @Test
    void systemAdminCannotEditOrGrantRetiredMenu() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        var edit = new io.dataease.api.permissions.auth.dto.BusiResourceEditor();
        edit.setId(100L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.edit(edit));
        verify(resources, never()).save(any());

        when(access.hasOrganization(301L, 10L)).thenReturn(true);
        var item = new io.dataease.api.permissions.auth.vo.PermissionItem();
        item.setId(100L);
        item.setWeight(AuthEnum.MANAGE.getWeight());
        item.setExt(0);
        var editor = new io.dataease.api.permissions.auth.dto.SubjectPermissionEditor();
        editor.setId(301L);
        editor.setType(0);
        editor.setFlag("menu");
        editor.setOid(10L);
        editor.setPermissions(List.of(item));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.saveSubjectPermission(editor));
        verify(grants, never()).save(any());
    }

    @Test
    void subjectGrantCannotTargetAnotherActiveOrganization() {
        var editor = new io.dataease.api.permissions.auth.dto.SubjectPermissionEditor();
        editor.setId(301L);
        editor.setType(0);
        editor.setFlag("menu");
        editor.setOid(11L);
        editor.setPermissions(List.of());
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.saveSubjectPermission(editor));
        verify(grants, never()).save(any());
    }

    @Test
    void systemAdminCannotAuthorizeMissingResource() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        var request = new io.dataease.api.permissions.auth.dto.ResourcePermissionRequest();
        request.setResourceType(BusiResourceEnum.DATASET.getFlag());
        request.setResourceIds(List.of(999L));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,
                () -> service.queryResourcePermission(request));
        verify(grants, never()).findByResourceTypeAndResourceId("dataset", 999L);
    }

    @Test
    void ambiguousIdCannotMutateEitherResource() {
        var dataset = resource(201L, null);
        var menu = resource(201L, null);
        menu.setResourceType("menu");
        when(resources.findByResourceTypeAndResourceId("dataset", 201L)).thenReturn(Optional.of(dataset));
        when(resources.findByResourceTypeAndResourceId("menu", 201L)).thenReturn(Optional.of(menu));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        var edit = new io.dataease.api.permissions.auth.dto.BusiResourceEditor();
        edit.setId(201L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class, () -> service.edit(edit));
        assertThat(service.canDelete(201L)).isFalse();
        verify(resources, never()).save(any());
    }

    @Test
    void subjectPermissionDeltaRevokesOnlyExplicitlySubmittedGrant() {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(100L, 10L, true, true, "s", true));
        when(access.hasOrganization(301L, 10L)).thenReturn(true);
        var removed = grant(200L, "USER", 301L, 10L, AuthEnum.READ.getWeight());
        var untouched = grant(201L, "USER", 301L, 10L, AuthEnum.READ.getWeight());
        when(grants.findBySubjectTypeAndSubjectIdAndResourceType("USER", 301L, "dataset"))
                .thenReturn(List.of(removed, untouched));
        when(resources.findByResourceTypeAndResourceId("dataset", 200L))
                .thenReturn(Optional.of(resource(200L, null)));
        when(grants.findByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId(
                "dataset", 200L, "USER", 301L, 10L)).thenReturn(Optional.of(removed));
        var item = new io.dataease.api.permissions.auth.vo.PermissionItem();
        item.setId(200L);
        item.setWeight(0);
        item.setExt(0);
        var editor = new io.dataease.api.permissions.auth.dto.SubjectPermissionEditor();
        editor.setId(301L);
        editor.setType(0);
        editor.setFlag("dataset");
        editor.setOid(10L);
        editor.setPermissions(List.of(item));
        service.saveSubjectPermission(editor);
        verify(grants).delete(removed);
        verify(grants, never()).delete(untouched);
    }

    private io.dataease.menu.dao.auto.entity.CoreMenu menu(Long id, Long parent, boolean hidden) {
        var menu = new io.dataease.menu.dao.auto.entity.CoreMenu();
        menu.setId(id);
        menu.setPid(parent);
        menu.setHidden(hidden);
        return menu;
    }

    private ResourceEntity resource(Long id,Long parent){
        ResourceEntity entity=new ResourceEntity();
        entity.setId(id+1000);entity.setResourceType("dataset");entity.setResourceId(id);
        entity.setParentResourceId(parent);entity.setOrganizationId(10L);entity.setName("r"+id);return entity;
    }

    private ResourceGrantEntity grant(Long resourceId,String subjectType,Long subjectId,Long orgId,int weight){
        ResourceGrantEntity grant=new ResourceGrantEntity();
        grant.setId(resourceId+2000);grant.setResourceType("dataset");grant.setResourceId(resourceId);
        grant.setSubjectType(subjectType);grant.setSubjectId(subjectId);grant.setOrganizationId(orgId);
        grant.setPermissionWeight(weight);return grant;
    }

    @Test void deletionPreflightRejectsCrossOrganizationOrMismatchedChildren(){
        var parent=resource(200L,null);
        parent.setLeaf(false);
        parent.setOwnerId(100L);
        var child=resource(201L,200L);
        child.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(parent));
        when(resources.findByResourceTypeAndResourceId("dataset",201L)).thenReturn(Optional.of(child));
        when(resources.findByResourceTypeAndParentResourceId("dataset",200L)).thenReturn(List.of(child));
        java.util.function.Function<Long,List<Long>> children=id->id==200L?List.of(201L):List.of();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->service.requireDeleteSubtree(BusiResourceEnum.DATASET,200L,children));
        child.setOrganizationId(11L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.requireDeleteSubtree(BusiResourceEnum.DATASET,200L,children));
        child.setOrganizationId(10L);
        child.setParentResourceId(999L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.requireDeleteSubtree(BusiResourceEnum.DATASET,200L,children));
        child.setParentResourceId(200L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.requireDeleteSubtree(
                BusiResourceEnum.DATASET,200L,id->id==200L?List.of(201L):List.of(200L)));
        verify(resources,never()).delete(any());
        verify(grants,never()).delete(any());
    }

    @Test void publicCatalogSyncCannotReparentOrDeleteAnExistingBusinessResource(){
        var resource=resource(200L,100L);
        resource.setOwnerId(100L);
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.of(resource));
        var request=new io.dataease.api.permissions.auth.dto.BusiResourceCreator();
        request.setId(200L);
        request.setFlag("dataset");
        request.setName(resource.getName());
        request.setPid(100L);
        service.registerExisting(request);
        request.setPid(201L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.registerExisting(request));
        var move=new io.dataease.api.permissions.auth.dto.BusiResourceMover();
        move.setId(200L);move.setPid(201L);
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.confirmExistingMove(move));
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.confirmExistingDelete(200L));
        verify(resources,never()).save(any());
        verify(resources,never()).delete(any());
        verify(grants,never()).delete(any());
    }

    @Test void publicCatalogSyncCannotClaimAnUnregisteredBusinessResource(){
        var request=new io.dataease.api.permissions.auth.dto.BusiResourceCreator();
        request.setId(200L);request.setFlag("dataset");
        when(resources.findByResourceTypeAndResourceId("dataset",200L)).thenReturn(Optional.empty());
        org.junit.jupiter.api.Assertions.assertThrows(io.dataease.exception.DEException.class,()->service.registerExisting(request));
        verify(resources,never()).save(any());
    }
}
