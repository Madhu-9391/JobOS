#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/snapshot-common.sh"
RUN_DIR="${BACKUP_DIR:-./backups}/$(date -u +%Y%m%d-%H%M%S)"
mkdir "$RUN_DIR"
# Use the container's configured identity, not potentially different host defaults.
"${compose[@]}" exec -T postgres sh -ec 'pg_dump --format=custom --no-owner --no-acl -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$RUN_DIR/postgres.dump"
"${compose[@]}" exec -T postgres pg_restore --list < "$RUN_DIR/postgres.dump" >/dev/null
# The object-store daemon is stopped. A separate helper mounts the same volume read-only by convention.
"${compose[@]}" run --rm --no-deps -T --entrypoint tar minio-data-permissions czf - -C /data . > "$RUN_DIR/minio-data.tar.gz"
python3 scripts/snapshot-validate.py "$RUN_DIR/minio-data.tar.gz"
(cd "$RUN_DIR" && sha256sum postgres.dump minio-data.tar.gz > SHA256SUMS)
printf 'jobos-offline-v2\n' > "$RUN_DIR/COMPLETE"
echo "Offline snapshot created: $RUN_DIR. Keep encryption key separately; encrypt the snapshot before offsite transfer."
