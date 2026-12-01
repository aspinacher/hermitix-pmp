#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=dev-env.sh
source "$REPO_ROOT/scripts/dev-env.sh" >/dev/null

: "${HERMITIX_DB_CONTAINER:?set HERMITIX_DB_CONTAINER}"
: "${HERMITIX_DB_NAME:?set HERMITIX_DB_NAME}"
: "${HERMITIX_DB_USER:?set HERMITIX_DB_USER}"
: "${HERMITIX_DB_PASSWORD:?set HERMITIX_DB_PASSWORD}"
if [[ ! "$HERMITIX_DB_NAME" =~ ^[A-Za-z0-9_]+$ ]]; then
  printf 'Invalid database name\n' >&2
  exit 1
fi

BACKUP_DIR="${HERMITIX_DB_BACKUP_DIR:-$HERMITIX_TMP_DIR/db-backups}"
mkdir -p "$BACKUP_DIR"
BACKUP_FILE="$BACKUP_DIR/$(date -u +%Y%m%dT%H%M%SZ)-$$-$HERMITIX_DB_NAME.sql"
TEMP_FILE="$BACKUP_FILE.tmp"
cleanup() {
  rm -f "$TEMP_FILE"
}
trap cleanup EXIT INT TERM

docker exec --env MYSQL_PWD="$HERMITIX_DB_PASSWORD" "$HERMITIX_DB_CONTAINER" \
  mysqldump --user="$HERMITIX_DB_USER" --single-transaction --quick \
  --routines --triggers --set-gtid-purged=OFF --no-tablespaces \
  "$HERMITIX_DB_NAME" > "$TEMP_FILE"
if [ ! -s "$TEMP_FILE" ]; then
  printf 'Backup is empty\n' >&2
  exit 1
fi
mv "$TEMP_FILE" "$BACKUP_FILE"
sha256sum "$BACKUP_FILE" > "$BACKUP_FILE.sha256"
printf '%s\n' "$BACKUP_FILE"
