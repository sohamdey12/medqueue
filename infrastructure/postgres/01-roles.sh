#!/bin/sh
set -eu
psql -X -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv migration_password MIGRATION_DB_PASSWORD
\getenv app_password APP_DB_PASSWORD
CREATE ROLE medqueue_migrator LOGIN PASSWORD :'migration_password';
CREATE ROLE medqueue_app LOGIN PASSWORD :'app_password';
CREATE SCHEMA medqueue AUTHORIZATION medqueue_migrator;
ALTER ROLE medqueue_app SET search_path TO medqueue;
ALTER DATABASE medqueue SET timezone TO 'UTC';
SQL
