#!/usr/bin/env bash
# Backs up the production databases into a dated folder:
#   <backup-root>/<YYYYmmdd-HHMMSS>/mysql-Flux_Gate_Shield.sql.gz   (mysqldump, consistent snapshot)
#   <backup-root>/<YYYYmmdd-HHMMSS>/mongo-analytics.archive.gz       (mongodump --archive --gzip)
#   <backup-root>/<YYYYmmdd-HHMMSS>/SHA256SUMS
#
# Usage:  bash scripts/backup-prod.sh [backup-root]          (default: ./backups, mode 700)
# Cron (daily 02:30, keep 14 days):
#   30 2 * * * cd /opt/fluxgateshield && KEEP_DAYS=14 bash scripts/backup-prod.sh >> backups/backup.log 2>&1
#
# Passwords are never on the host command line: the dump tools run INSIDE the containers and read the
# credentials from the containers' own environment. Redis/Kafka are not backed up (rate-limit counters and
# in-flight events only). Copy the backups (and .env!) off the server regularly.
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="${1:-./backups}"
STAMP="$(date +%Y%m%d-%H%M%S)"
DIR="$ROOT/$STAMP"
DC=(docker compose -f compose.prod.yaml)

umask 077
mkdir -p "$DIR"
echo "[$(date -Is)] backup -> $DIR"

"${DC[@]}" exec -T mysql sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --routines --triggers --set-gtid-purged=OFF --databases "$MYSQL_DATABASE"' \
  | gzip -9 > "$DIR/mysql-Flux_Gate_Shield.sql.gz"

"${DC[@]}" exec -T mongo sh -c \
  'exec mongodump --quiet --username "$MONGO_INITDB_ROOT_USERNAME" --password "$MONGO_INITDB_ROOT_PASSWORD" --authenticationDatabase admin --db flux_gate_shield_analytics --archive --gzip' \
  > "$DIR/mongo-analytics.archive.gz"

# a dump of a few bytes means something went wrong even if the command "succeeded"
for f in "$DIR"/*.gz; do
  if [ "$(stat -c %s "$f")" -lt 100 ]; then echo "ERROR: $f is suspiciously small" >&2; exit 1; fi
done
( cd "$DIR" && sha256sum ./*.gz > SHA256SUMS )
echo "[$(date -Is)] done: $(du -sh "$DIR" | cut -f1)"

# optional retention: only when KEEP_DAYS is set explicitly (nothing is deleted by default)
if [ -n "${KEEP_DAYS:-}" ]; then
  [[ "$KEEP_DAYS" =~ ^[0-9]+$ ]] || { echo "KEEP_DAYS must be a number" >&2; exit 1; }
  find "$ROOT" -mindepth 1 -maxdepth 1 -type d -name '20*' -mtime +"$KEEP_DAYS" -print -exec rm -rf {} +
fi
