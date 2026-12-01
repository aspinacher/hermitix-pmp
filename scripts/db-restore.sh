#!/usr/bin/env bash
set -euo pipefail

: "${HERMITIX_DB_CONTAINER:?set HERMITIX_DB_CONTAINER}"
: "${HERMITIX_DB_NAME:?set HERMITIX_DB_NAME}"
: "${HERMITIX_DB_RESTORE_NAME:?set HERMITIX_DB_RESTORE_NAME}"
: "${HERMITIX_DB_USER:?set HERMITIX_DB_USER}"
: "${HERMITIX_DB_PASSWORD:?set HERMITIX_DB_PASSWORD}"
: "${HERMITIX_DB_BACKUP_FILE:?set HERMITIX_DB_BACKUP_FILE}"
if [[ ! "$HERMITIX_DB_NAME" =~ ^[A-Za-z0-9_]+$ ]]; then
  printf 'Invalid source database name\n' >&2
  exit 1
fi
if [[ ! "$HERMITIX_DB_RESTORE_NAME" =~ ^[A-Za-z0-9_]+$ ]]; then
  printf 'Invalid restore database name\n' >&2
  exit 1
fi
if [ "$HERMITIX_DB_RESTORE_NAME" = "$HERMITIX_DB_NAME" ]; then
  printf 'Restore target must differ from the source database\n' >&2
  exit 1
fi
if [ ! -s "$HERMITIX_DB_BACKUP_FILE" ]; then
  printf 'Backup file is missing or empty\n' >&2
  exit 1
fi

TARGET_EXISTS="$(docker exec --env MYSQL_PWD="$HERMITIX_DB_PASSWORD" "$HERMITIX_DB_CONTAINER" \
  mysql --user="$HERMITIX_DB_USER" --batch --skip-column-names \
  --execute="SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='$HERMITIX_DB_RESTORE_NAME'")"
if [ "$TARGET_EXISTS" != "0" ]; then
  printf 'Restore target already exists; refusing to overwrite\n' >&2
  exit 1
fi

docker exec --env MYSQL_PWD="$HERMITIX_DB_PASSWORD" "$HERMITIX_DB_CONTAINER" \
  mysql --user="$HERMITIX_DB_USER" \
  --execute="CREATE DATABASE \`$HERMITIX_DB_RESTORE_NAME\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
docker exec -i --env MYSQL_PWD="$HERMITIX_DB_PASSWORD" "$HERMITIX_DB_CONTAINER" \
  mysql --user="$HERMITIX_DB_USER" "$HERMITIX_DB_RESTORE_NAME" < "$HERMITIX_DB_BACKUP_FILE"
printf 'RESTORE: PASS target=%s\n' "$HERMITIX_DB_RESTORE_NAME"
