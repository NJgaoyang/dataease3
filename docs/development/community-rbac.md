# Community RBAC role model

## Role semantics

- System administrator: existing verified global system administrator role; no ordinary grant can create this identity.
- Organization administrator: existing organization-scoped administrator role. Writes require the active organization; resource and row/column privileges remain scoped to that organization.
- Custom business role: authorization uses assigned role grants, direct user grants, directory inheritance and resource ownership. No special ceiling for ordinary user/analyst role types.

Existing ordinary user and analyst templates and custom analyst roles are exposed as type 0. Legacy stored type 7 is retained for compatibility and stable template identity. Existing IDs, memberships and grants remain intact. Built-in business templates can be renamed and have their grants edited; they remain protected from deletion because the default member assignment and organization bootstrap rely on them. New custom roles begin with no grants; an old client sending type 7 creates the same custom role. Creating an administrator through the generic role creation API is rejected. Existing administrator roles are assigned through organization membership management.

## Grant behavior

Both grant editors offer the same resource and menu permission levels for custom roles. Menu visibility and root creation authorization can be configured separately from permissions on an existing resource. The server still checks actual resource grants, organization scope, session identity and the independent row/column policy. Role grants displayed in a user editor are origins, not editable direct grants. Delegation requires authorization on the target resource; global system menu grants cannot be used by business roles.

The compatible grant representation is still the existing weight/ext hierarchy: READ/USER, independent export options, MANAGE, AUTH. MANAGE still groups editing, deletion, copying and sharing for existing resources. These operations are **not yet separately grantable**; an independent share-without-edit role or edit-without-delete role requires a subsequent end-to-end operation-grant redesign, including SDK contracts, endpoints, internal persistence authorization and frontend action availability. Existing resource-owner rights are retained. No database migration or grant expansion is performed here.

## Verification

Run the standalone backend test suite and frontend focused tests:

    mvn -f core/core-backend/pom.xml -Pstandalone -Dcheckstyle.skip=true test
    cd core/core-frontend
    node --test tests/custom-rbac/regression.cjs tests/retired-data-filling/regression.cjs tests/auth-session-scope/regression.cjs

Production packaging and interactive browser/StarRocks validation remain separate.
