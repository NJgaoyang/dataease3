# Independent community capability and RBAC boundary

Capabilities describe installed functionality, not user grants. The frontend consumes
/community/capabilities; unknown features remain disabled. RBAC and verified session
checks remain authoritative in the backend. AUTH (9) is required to edit row/column
policies; MANAGE (7) does not grant permission administration.

The independently implemented lineage drawer, SMTP settings, share visitor controls
and password expiry hint no longer depend on commercial status. The old dynamic
plugin loader fails closed and cannot execute remote scripts. The five retired
report and XPack sync task classes have been removed. Normal datasource health
checks and export task execution remain; exports still require the verified export
snapshot and recheck permissions before delivering results.

Material reference authorization uses the existing community RBAC provider; the
optional material bundle HTTP API is NOT advertised because its controller is
not present in this source tree. Embedded integration, thresholds, platform binding,
proxy login, plugins, data filling, scheduled reports and XPack sync remain disabled.
Retained SDK compatibility contracts are not evidence of a running feature.

Run the community-startup and route-config-parallel frontend regression tests and
the MaterialResourceAccessTest, then verify with an unlicensed server, system
administrator, organization administrator and custom role. Include permission
revocation, cross-organization access, export, share and mobile navigation.

## Independent SDK cleanup

The api-sync, extensions-sync and extensions-datafilling Maven modules and their
unused XPack component/data-filling API contracts were removed. Existing API
and remote Excel ingestion are not XPack sync and remain supported. The old
sync-import entry rejects requests. Frontend synchronization and plugin management pages have been removed.
Compatibility placeholders for unsupported stored charts and old transport paths
are not evidence that the retired features are available.

AI production deployment mode now requires CommunityAiIdentity. No license
reader or commercial fallback is selected. Historical mode names remain
deserializable, but cannot authorize a current AI execution. The old synthetic
license matrix is isolated to source-only regression fixtures; it is not part
of the product build. Existing model configuration, conversation and tasks remain.

Progressive chart cancellation now removes the exact queued FutureTask rather
than a completion-service wrapper. The batch pool scales between two and eight
core workers with demand, while retaining the original hard limit and queue.
This is bounded concurrency tuning, not an automatic StarRocks load optimizer.

Business catalog mutations and recursive deletion use the same active-organization
constraint as canvas writes. System administrators can read globally and switch
to any target organization before writing, without an explicit resource grant.
Menu and explicit organization-scoped grant management remain separate.

## Production acceptance after the cold-start and query changes

The combined permission bootstrap returns the same current-user profile as
`/user/info` together with menus and a checked policy revision. A cold PC
navigation can reuse that response; mobile report-list and preview routes
continue to avoid loading the full resource tree. Final policy and session
checks are retained. Older profile-less bootstrap responses still use the
ordinary user endpoint.

Chart field enumeration now verifies that separately authorized datasets
belong to the canvas organization, including published shares. Batch queries
may reuse an in-flight response only for the same live AbortSignal and
purpose; new refresh generations get fresh server authorization. JDBC
buffered row decoding observes the existing cancellation registration on each
row. No change is made to SQL retry or StarRocks driver cursor settings.

Before production acceptance, run the SDK and backend suites, the frontend
lint and regression suites, and the ordinary local package.sh. Verify an
isolated test organization's custom-role field restrictions, drill-through,
cross-filtering, both exports, copy/import and share expiration, with a
second organization to check denial. Verify configured AI and mobile SSO
against actual test accounts; do not use production keys in test fixtures.

For controlled performance comparison, export a HAR for each system from a
fresh browser navigation of equivalent dashboards. Keep both HAR files local
(they can contain credentials or report data). Run:

```bash
python3 scripts/compare-dashboard-har.py --dataease dataease.har \
  --datart datart.har --datart-query-pattern 'YOUR_DATART_QUERY_ENDPOINT_REGEX'
```

The script reports only aggregate request timings and detected result counts,
never the URL or response content. The HAR must include response content to
identify successful progressive result pages rather than empty polls. Network
completion is not chart paint; record actual first/last chart paint separately
and repeat under matched cold/warm conditions. No benchmark or live AI call
is implied by passing unit tests.

## Retired scheduled report management

The scheduled-report management route, page tree, dedicated API wrappers and
report-only browser fixtures are removed. Normal visualization loading no
longer consumes caller-selected historical delivery task filter settings.
The database entities and historical schema are intentionally retained to
avoid a destructive migration. This does not remove ordinary dashboard
preview/export, chart filters, notification infrastructure, or community
remote Excel/API datasource refresh schedules. The existing unsupported
plugin chart placeholders remain fail-closed for imported legacy layouts.

## Workspace and canvas metadata

Workspace list queries require a matching registered leaf resource even
for system administrators; visualization ownership must match the catalog.
Non-system sessions retain the existing organization and RBAC restrictions.
Canvas chart configuration loading first selects the chart IDs in the actual
canvas, then parses JSON and loads dataset metadata only for those charts.
Permission/session state is rechecked before delivering canvas metadata.
The configuration request cache does not transfer an obsolete caller to a
new login or organization. Batch queries are opt-in via server capability.
