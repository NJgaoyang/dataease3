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
