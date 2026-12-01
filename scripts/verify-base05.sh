#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=dev-env.sh
source "$REPO_ROOT/scripts/dev-env.sh" >/dev/null

for required in "$REPO_ROOT/scripts/db-backup.sh" "$REPO_ROOT/scripts/db-restore.sh"; do
  if [ ! -x "$required" ]; then
    printf 'BASE05_RECOVERY: FAIL missing executable %s\n' "$required" >&2
    exit 1
  fi
done

"$REPO_ROOT/scripts/mvnw" -q -Pmysql-it clean verify --no-transfer-progress

DB_CONTAINER="hermitix-base05-recovery-$$"
DB_PASSWORD="hermitix-disposable-test-only"
cleanup() {
  docker rm -f "$DB_CONTAINER" >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM

docker run --detach --name "$DB_CONTAINER" \
  --env MYSQL_ROOT_PASSWORD="$DB_PASSWORD" \
  --env MYSQL_DATABASE=hermitix_source \
  mysql:8.4 >/dev/null

READY=0
for _ in $(seq 1 60); do
  if docker exec --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
      mysql --user=root --execute="SELECT 1" >/dev/null 2>&1; then
    READY=1
    break
  fi
  sleep 2
done
if [ "$READY" -ne 1 ]; then
  printf 'BASE05_RECOVERY: FAIL MySQL did not become ready\n' >&2
  exit 1
fi

docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root hermitix_source \
  < "$REPO_ROOT/hermitix-orbit/hermitix-app/src/main/resources/db/migration/V1__create_platform_migration_probe.sql"
docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root hermitix_source \
  --execute="INSERT INTO platform_migration_probe (id, probe_key) VALUES (1, 'rollback-row')"

BACKUP_FILE="$(HERMITIX_DB_CONTAINER="$DB_CONTAINER" \
  HERMITIX_DB_NAME=hermitix_source \
  HERMITIX_DB_USER=root \
  HERMITIX_DB_PASSWORD="$DB_PASSWORD" \
  "$REPO_ROOT/scripts/db-backup.sh")"
sha256sum --check "$BACKUP_FILE.sha256"

docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root hermitix_source \
  < "$REPO_ROOT/hermitix-orbit/hermitix-app/src/main/resources/db/migration/V2__add_probe_details.sql"

HERMITIX_DB_CONTAINER="$DB_CONTAINER" \
HERMITIX_DB_NAME=hermitix_source \
HERMITIX_DB_RESTORE_NAME=hermitix_restored \
HERMITIX_DB_USER=root \
HERMITIX_DB_PASSWORD="$DB_PASSWORD" \
HERMITIX_DB_BACKUP_FILE="$BACKUP_FILE" \
  "$REPO_ROOT/scripts/db-restore.sh"

if HERMITIX_DB_CONTAINER="$DB_CONTAINER" \
    HERMITIX_DB_NAME=hermitix_source \
    HERMITIX_DB_RESTORE_NAME=hermitix_restored \
    HERMITIX_DB_USER=root \
    HERMITIX_DB_PASSWORD="$DB_PASSWORD" \
    HERMITIX_DB_BACKUP_FILE="$BACKUP_FILE" \
    "$REPO_ROOT/scripts/db-restore.sh"; then
  printf 'BASE05_RECOVERY: FAIL existing restore target was overwritten\n' >&2
  exit 1
fi

RESTORED_ROW="$(docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root --batch --skip-column-names hermitix_restored \
  --execute="SELECT CONCAT(id, ':', probe_key) FROM platform_migration_probe")"
SOURCE_DETAIL_COLUMNS="$(docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root --batch --skip-column-names \
  --execute="SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='hermitix_source' AND table_name='platform_migration_probe' AND column_name='details'")"
RESTORED_DETAIL_COLUMNS="$(docker exec -i --env MYSQL_PWD="$DB_PASSWORD" "$DB_CONTAINER" \
  mysql --user=root --batch --skip-column-names \
  --execute="SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='hermitix_restored' AND table_name='platform_migration_probe' AND column_name='details'")"

[ "$RESTORED_ROW" = "1:rollback-row" ]
[ "$SOURCE_DETAIL_COLUMNS" = "1" ]
[ "$RESTORED_DETAIL_COLUMNS" = "0" ]
printf 'BASE05_MIGRATION: PASS H2 and MySQL 8.4 tests\n'
printf 'BASE05_RECOVERY: PASS checksum=yes existing_target_rejected=yes backup=%s restored_row=%s source_v2=yes restored_v1=yes\n' \
  "$BACKUP_FILE" "$RESTORED_ROW"
