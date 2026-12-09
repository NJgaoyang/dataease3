# Community production acceptance

Use the checked-out target revision on a local build host. This procedure does
not create GitHub Actions, deploy a package or connect to an AI provider.
Run the ordinary standalone build and all Node regression entry points with:

```bash
bash scripts/verify-community-local.sh --package
```

Without `--package`, the same entry runs the SDK/backend tests, frontend lint
and regression suites without creating a release archive. Do not promote a
package when any check fails. All real-system checks below must be recorded
separately against the exact deployed source revision.

| Check | Expected result |
| --- | --- |
| Global administrator, organization A/B | Read registered resources across both organizations without explicit grants; use the target organization for mutations. |
| Organization administrator | Read and manage registered business resources in the active organization without explicit grants; deny foreign resource IDs. |
| Custom role | Check view/use/edit/copy/share/export/delete/authorization; deny missing grants, hidden fields and cross-organization references. |
| Registry consistency | Compare resource type, ID, leaf, owning organization and canvas organization; investigate missing registrations without automatically adopting or reassigning ownership. |
| Share and Ticket | Test exact expiry, invalid duration, incorrect password, revoked creator access, revoked Ticket and unrelated resource IDs. No unauthorized data or Ticket arguments. |
| Editor | Edit without saving; rotate the token, interrupt a heartbeat, switch account/organization and reload only after an identity-scoped draft has persisted. |
| SQL dataset | Test StarRocks physical table, explicit alias, qualified join, star projection, CTE and existing stored field names. Explicit aliases win; unsupported or ambiguous projections must not guess metadata. |
| Authentication/mobile | Test first-login restriction, expiry, logout, organization switch, signed SSO and mobile report list with real test accounts. |
| Startup | Compare cold/warm PC and mobile navigation; verify HMAC and the checked permission bootstrap. |
| Queries | Compare individual, batch and progressive results using identical RBAC, cancellation, slow/fast charts, connection limits and error scenarios. Query result reuse remains off until isolated checks pass. |
| Rendering | Test G2 duplicate dimensions and S2 ordinary/complex tables, pagination, resize, export and navigation during asynchronous render. |
| Retired modules | Check absent source trees, disabled capabilities, menu visibility and fail-closed legacy routes. Ordinary Excel import/export and table charts remain supported. |
| AI | Test configured model, conversation and task execution, model settings only for system administrators, organization audit scope, session-family rotation and revocation. Use separate test credentials. |
| Performance | Compare equivalent Datart and DataEase dashboards on the same StarRocks cluster. Capture cold/warm HAR and actual first/last chart paint separately. |

A successful local suite is not evidence that a real StarRocks connection,
mini-program or AI model was exercised. Do not record those checks as passed
until the target test environment supplies results.
