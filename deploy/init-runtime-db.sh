#!/bin/sh
set -eu
# Entry-point init scripts run only when the production PostgreSQL volume is empty.
psql -X --set=ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=runtime_password="$ORBIT_APP_DB_PASSWORD" <<'SQL'
CREATE ROLE orbit_app LOGIN PASSWORD :'runtime_password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE nadiorbit TO orbit_app;
GRANT USAGE ON SCHEMA public TO orbit_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO orbit_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO orbit_app;
SQL
