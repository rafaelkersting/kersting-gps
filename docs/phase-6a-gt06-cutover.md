# Phase 6A: GT06 baseline and production cutover

## Current baseline

- Production runs the legacy JAR with SHA-256 `8919b9b2b2d85263299b6e9d5a4d49c25a145b0e7d5dd60ac8412226e3262273`.
- HTTP is bound to loopback on port 8082 and published through `https://gps.kersting.net.br`.
- GT06 listens on TCP port 5023 and the firewall permits that port.
- Devices 2 and 3 resumed valid GT06 position updates on the legacy release on 2026-10-07.
- No correlated unknown-device, decoder, network, duplicate-ID, rejected-connection, or exception log was found.
- No production user or device is eligible for automatic commercial adoption.

## Rollback compatibility evidence

The legacy JAR was started in an isolated transient service against a temporary clone of the HML database. The clone contained the additive RBAC/provisioning schema and `uk_user_device_userid_deviceid`.

Results:

- legacy JAR HTTP response: 200;
- database counts before and after: unchanged;
- unique user-device constraint: retained;
- schema errors: zero;
- temporary database, user, service, files, and ports: removed after the test.

For this exact migration set, the preferred rollback is therefore JAR/config/unit only. The production database must not be restored unless the migration itself fails, data is corrupted, or a later non-additive migration is introduced.

## Next cutover procedure

1. Confirm both GT06 devices are online and record status, `lastUpdate`, `positionId`, position count, user count, device count, and user-device count.
2. Announce the maintenance window and stop the legacy Traccar service.
3. Confirm that the Java process and listeners have stopped.
4. Create the final consistent database dump only after the service is stopped.
5. Verify the dump, generate SHA-256 checksums, and record the final counts and position IDs.
6. Preserve the current JAR, configuration, unit, Java path, and their checksums.
7. Apply the reviewed legacy-profile transition and promote the canonical release, configuration, runtime, and unit.
8. Start the canonical service and validate HTTP, schema changes, profiles, unique constraint, process user, Java version, port 8082, and port 5023.
9. Wait up to five minutes for every GT06 device that was online immediately before the stop to submit a newer valid position.
10. If any such device does not reconnect within five minutes, stop the canonical service and restore the legacy JAR/config/unit without restoring the database.
11. Start the legacy service and verify HTTP plus new valid GT06 positions.
12. Use the final database dump only as an emergency rollback for database migration failure or corruption.

No frontend, commercial API, payment, email, or provisioning change belongs in this maintenance window.

## Binary logging assessment

Production MariaDB 10.11 currently has binary logging disabled. Enabling it requires configuration and a MariaDB restart, so it must be a separate maintenance action.

Initial operating proposal:

- row-based binary logging;
- seven-day retention initially;
- automatic expiration by `binlog_expire_logs_seconds`;
- durable flush policy reviewed against VPS I/O capacity;
- disk alerts and regular purge verification;
- backups retain their existing checksums and restore tests.

`max_binlog_size` rotates individual files and does not cap total disk usage. Actual growth must be measured after activation. The current database is small and the filesystem has substantial free space, but retention still needs monitoring because all databases on the MariaDB instance may contribute to the log.
