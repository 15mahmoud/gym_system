#!/usr/bin/env bash
set -euo pipefail
# Run against a new, empty Neon database only; NEVER point this at a real gym DB.
if [[ $# != 5 ]]; then
  printf 'Usage: %s <app.jar> <Neon direct hostname> <new db name> <migration role> <CA bundle file>\n' "$0" >&2
  exit 64
fi
jar=$1 host=$2 db=$3 migrator=$4 cert=$5
[[ -r "$jar" && -r "$cert" && "$host" =~ ^[a-z0-9][a-z0-9.-]*\.neon\.tech$ && "$host" != *-pooler.* && "$db" =~ ^[A-Za-z0-9_]+$ && "$migrator" =~ ^[A-Za-z0-9_]+$ && "$migrator" != orbit_app ]] || exit 65
export PGHOST="$host" PGPORT=5432 PGUSER="$migrator" PGDATABASE="$db" PGSSLMODE=verify-full PGSSLROOTCERT="$cert"
read -rsp 'Migration role password: ' PGPASSWORD; printf '\n'; export PGPASSWORD
read -rsp 'New strong orbit_app password (32+ random printable characters): ' ORBIT_APP_PASSWORD; printf '\n'
[[ ${#ORBIT_APP_PASSWORD} -ge 32 ]] || exit 66
export ORBIT_APP_PASSWORD
jdbc="jdbc:postgresql://$host:5432/$db?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"
if [[ "$(psql -XAtq -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM pg_catalog.pg_tables WHERE schemaname = 'public';")" != 0 ]]; then
  printf 'This workflow requires an empty public schema. No existing database modified.\n' >&2
  exit 67
fi
FLYWAY_URL="$jdbc" FLYWAY_USER="$migrator" FLYWAY_PASSWORD="$PGPASSWORD" \
  java -Dloader.main=com.gym.gym_system.DatabaseMigrate -cp "$jar" org.springframework.boot.loader.launch.PropertiesLauncher
psql -X -v ON_ERROR_STOP=1 --single-transaction <<'SQL'
\getenv new_password ORBIT_APP_PASSWORD
CREATE ROLE orbit_app LOGIN PASSWORD :'new_password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT CONNECT ON DATABASE %I TO orbit_app', current_database()) \gexec
GRANT USAGE ON SCHEMA public TO orbit_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO orbit_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO orbit_app;
REVOKE ALL ON public.flyway_schema_history FROM orbit_app;
SQL
unset PGPASSWORD ORBIT_APP_PASSWORD
printf 'Use only orbit_app in Render, with this JDBC URL (no embedded credentials):\n%s\n' "$jdbc"
