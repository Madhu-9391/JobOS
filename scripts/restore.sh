#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/snapshot-common.sh"
TIMESTAMP="${1:?Usage: restore.sh YYYYMMDD-HHMMSS}"
[[ "$TIMESTAMP" =~ ^[0-9]{8}-[0-9]{6}$ ]] || { echo 'Invalid timestamp' >&2; exit 1; }
RUN_DIR="${BACKUP_DIR:-./backups}/$TIMESTAMP"
[[ "${JOBOS_CONFIRM_RESTORE:-}" == YES ]] || { echo 'Set JOBOS_CONFIRM_RESTORE=YES only on an isolated recovery target.' >&2; exit 1; }
[[ -f "$RUN_DIR/COMPLETE" && $(cat "$RUN_DIR/COMPLETE") == jobos-offline-v2 ]] || { echo 'Incomplete or legacy backup; do not restore automatically' >&2; exit 1; }
(cd "$RUN_DIR" && sha256sum -c SHA256SUMS)
python3 scripts/snapshot-validate.py "$RUN_DIR/minio-data.tar.gz"
"${compose[@]}" exec -T postgres pg_restore --list < "$RUN_DIR/postgres.dump" >/dev/null
# Require a fresh target. Refuse to destroy an existing application's database.
count=$("${compose[@]}" exec -T postgres sh -ec 'psql -XAt -U "$POSTGRES_USER" "$POSTGRES_DB" -c "SELECT count(*) FROM pg_tables WHERE schemaname NOT IN ( '\''pg_catalog'\'', '\''information_schema'\'')"')
[[ "$count" == 0 ]] || { echo 'Restore requires an empty database (use an isolated fresh recovery host)' >&2; exit 1; }
"${compose[@]}" run --rm --no-deps -T --entrypoint sh minio-data-permissions -ec 'test -z "$(ls -A /data)"' || { echo 'Restore requires an empty object storage volume' >&2; exit 1; }
"${compose[@]}" exec -T postgres sh -ec 'pg_restore --single-transaction --exit-on-error --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < "$RUN_DIR/postgres.dump"
"${compose[@]}" run --rm --no-deps -T --entrypoint tar minio-data-permissions xzf - -C /data < "$RUN_DIR/minio-data.tar.gz"
echo 'Restore commands completed. Keep writers stopped until database and object integrity are independently verified. If either restore fails, discard the isolated recovery target and retry.'
