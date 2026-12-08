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
