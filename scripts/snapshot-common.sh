# Source this from backup.sh/restore.sh. All writers must remain stopped throughout.
cd "$(dirname "${BASH_SOURCE[0]}")/.."
if [[ "${JOBOS_SNAPSHOT_MODE:-}" == production ]]; then
  compose=(docker compose -f docker-compose.yml -f docker-compose.prod.yml)
elif [[ "${JOBOS_SNAPSHOT_MODE:-}" == development ]]; then
  compose=(docker compose -f docker-compose.yml)
else
  echo 'Set JOBOS_SNAPSHOT_MODE=production or development explicitly.' >&2; exit 1
fi
[[ "${JOBOS_CONFIRM_MAINTENANCE:-}" == YES ]] || { echo 'Stop all writers and set JOBOS_CONFIRM_MAINTENANCE=YES' >&2; exit 1; }
running=$("${compose[@]}" ps --status running --services)
for writer in caddy core-api frontend automation minio minio-init; do
  if grep -Fxq "$writer" <<< "$running"; then
    echo "Stop $writer before taking or restoring an offline snapshot." >&2; exit 1
  fi
done
grep -Fxq postgres <<< "$running" || { echo 'Postgres must remain running' >&2; exit 1; }
# Prevent simultaneous maintenance scripts on the same host.
command -v flock >/dev/null || { echo 'flock required' >&2; exit 1; }
umask 077
mkdir -p "${BACKUP_DIR:-./backups}"
exec 9>"${BACKUP_DIR:-./backups}/.snapshot.lock"
flock -n 9 || { echo 'Another snapshot operation is active' >&2; exit 1; }
