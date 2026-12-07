# JDBC connection recovery (standalone)

## Connection pool

Configuration in conf/application.yml (restart after changing):

```yaml
dataease:
  jdbc:
    pool:
      max-wait-ms: 10000
      starrocks-idle-check-ms: 15000
      max-lifetime-ms: 1800000
```

All external JDBC pools validate on borrow and fail fast after fatal SQLState disconnection errors. StarRocks validates all idle connections every 15 seconds by default and does not validate on return. Connection lifetime is checked by DBCP at activation/passivation/validation, not a timer that interrupts active SQL. Adjust lifetime and idle checks for FE, proxy, firewall and network timeouts; the 10 second pool wait does not cap DNS/connect/validation time.

The MySQL-protocol driver defaults are connectTimeout=5000 ms, socketTimeout=max(60000, queryTimeout*1000+15000) ms (0 if query timeout is disabled), tcpKeepAlive=true and transactionReplay=false. Explicit network timeouts are preserved. Query timeout remains in seconds and is applied to statements. Unsafe explicit autoReconnect/transactionReplay values must be removed or set to false. URL modes other than direct or sequential are rejected. The metadata database uses a separate pool and is not changed by these settings.

## StarRocks FE failover

Use JDBC URL mode with actual reachable FE hosts:

```text
jdbc:mariadb:sequential://fe1:9030,fe2:9030,fe3:9030/analytics?connectTimeout=5000&socketTimeout=90000&tcpKeepAlive=true&transactionReplay=false
```

Set database and credentials in the datasource UI. Replace the example names with your actual FE addresses. This does not discover FEs automatically or enable transaction replay. Use a read-only StarRocks account for BI queries. Sequential connection failover is not supported over the existing single SSH tunnel. Validate multi-host URL support using the bundled MariaDB Connector/J before production deployment.

## Failure and retry semantics

A connection failure before SQL dispatch may be retried exactly once. A failed connection borrow for a write may be retried because no write was sent; dispatched SQL is never automatically replayed by DataEase. Deadline-bound preview queries, cancelled requests, authentication and SQL errors, and socket/statement timeouts are not automatically retried. Direct JDBC query leases invalidate a broken connection in the same issuing pool before returning it. No partial result is returned. Oracle session initialization is not replayed.

Logs include datasource ID, category, stage, and pool active/idle/max on acquisition failure. Inspect the original cause chain in server logs. The application does not add SQL text, passwords or JDBC URLs to its new structured diagnostic message; driver exception details can still contain sensitive information, so protect log access.

## Local regression

Run the new JdbcConnectionRecoveryTest and JdbcNetworkOptionsTest with the normal backend test build. Then use a non-production StarRocks datasource to test idle disconnection, FE restart, unavailable FE failover, read timeouts, cancellation, connection exhaustion, successful query after recovery, and no repeated write. Compare before/after dashboard latency and FE connection counts. A live query interrupted after dispatch can still fail once; a subsequent manual refresh establishes or borrows a validated connection.
