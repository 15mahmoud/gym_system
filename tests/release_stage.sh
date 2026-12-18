#!/usr/bin/env bash
# Disposable PostgreSQL + production-profile app. This script never accepts a remote host.
set -euo pipefail
umask 077
if [[ $# != 3 || ($1 != baseline && $1 != upgrade) ]]; then
  printf 'Usage: %s baseline|upgrade BASELINE_JAR CANDIDATE_JAR\n' "$0" >&2
  exit 64
fi
mode=$1
baseline=$(realpath "$2")
candidate=$(realpath "$3")
[[ -f "$baseline" && -f "$candidate" ]]
tests=$(cd -- "$(dirname -- "$0")" && pwd)
PG_SERVER_BIN=${PG_SERVER_BIN:-$(pg_config --bindir)}
PG_CLIENT_BIN=${PG_CLIENT_BIN:-$(pg_config --bindir)}
for name in psql pg_dump pg_restore; do [[ -x "$PG_CLIENT_BIN/$name" ]]; done
for name in initdb pg_ctl; do [[ -x "$PG_SERVER_BIN/$name" ]]; done
for name in openssl java python3; do command -v "$name" >/dev/null; done
work=$(mktemp -d /tmp/nadi-release-qa.XXXXXXXX)
trap 'printf "Release QA interruption.\n" >&2; exit 130' INT TERM
app=
operator_app=
edge_app=
db_up=
cleanup () {
  status=$?
  trap - EXIT
  if [[ -n $app ]]; then kill "$app" 2>/dev/null || true; wait "$app" 2>/dev/null || true; fi
  if [[ -n $operator_app ]]; then kill "$operator_app" 2>/dev/null || true; wait "$operator_app" 2>/dev/null || true; fi
  if [[ -n $edge_app ]]; then kill "$edge_app" 2>/dev/null || true; wait "$edge_app" 2>/dev/null || true; fi
  if [[ -n $db_up ]]; then "$PG_SERVER_BIN/pg_ctl" -D "$work/pg" -m fast -w stop >/dev/null 2>&1 || true; fi
  if [[ $status != 0 ]]; then
    printf '\nRelease QA failed. Last application lines (synthetic fixture only):\n' >&2
    for log in "$work/baseline.log" "$work/rollback-compatibility.log" "$work/candidate.log" "$work/operator.log" "$work/restored.log"; do
      if [[ -f "$log" ]]; then
        grep -E 'permission denied|constraint .*violat|SQLState:|Caused by:.*PSQLException' "$log" | tail -12 >&2 || true
        tail -16 "$log" >&2
      fi
    done
  fi
  if [[ ${QA_KEEP_TMP:-0} == 1 ]]; then
    printf 'Retained synthetic artifacts in %s\n' "$work"
  elif [[ $work == /tmp/nadi-release-qa.* && -d "$work" ]]; then
    rm -rf -- "$work"
  fi
  exit "$status"
}
trap cleanup EXIT
cd -- "$work"
random() { python3 -c 'import secrets; print(secrets.token_hex(24))'; }
freeport() { python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])'; }
pgport=$(freeport)
appport=$(freeport)
opsport=$(freeport)
[[ $opsport != "$appport" && $pgport != "$opsport" && $pgport != "$appport" ]]
# Ignore ambient Spring/JVM overrides so the child cannot connect to a
# different JDBC URL or pick up the evaluator's runtime configuration.
for setting in ${!SPRING_@}; do unset "$setting"; done
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS
migrator_password=$(random)
export GYM_DB_PASSWORD=$(random)
export QA_DESKTOP_PASSWORD=$(random)
printf '%s\n' "$migrator_password" > pg-bootstrap-password
export PGHOST=127.0.0.1 PGPORT=$pgport PGUSER=orbit_migrator PGPASSWORD="$migrator_password" PGDATABASE=orbit_qa
export PGSERVICEFILE=/dev/null PGSSLMODE=disable
unset PGSERVICE PGOPTIONS PGHOSTADDR PGAPPNAME PGPASSFILE GYM_TWILIO_ACCOUNT_SID GYM_TWILIO_AUTH_TOKEN GYM_TWILIO_VERIFY_SERVICE_SID SPRING_FLYWAY_USER SPRING_FLYWAY_PASSWORD
if [[ -n ${PG_SERVER_SHARE:-} ]]; then share=(-L "$PG_SERVER_SHARE"); else share=(); fi
"$PG_SERVER_BIN/initdb" "${share[@]}" -D "$work/pg" --no-sync -U orbit_migrator -A scram-sha-256 --pwfile="$work/pg-bootstrap-password" > init.log
"$PG_SERVER_BIN/pg_ctl" -D "$work/pg" -l "$work/db.log" -o "-h 127.0.0.1 -p $pgport -c unix_socket_directories=''" -w start
db_up=yes
psql() { "$PG_CLIENT_BIN/psql" -X -q -v ON_ERROR_STOP=1 "$@"; }
psql -d postgres <<'SQL'
\getenv runtimepw GYM_DB_PASSWORD
\getenv desktoppw QA_DESKTOP_PASSWORD
CREATE ROLE orbit_app LOGIN PASSWORD :'runtimepw';
CREATE ROLE orbit_desktop_admin LOGIN PASSWORD :'desktoppw';
CREATE DATABASE orbit_qa;
SQL
psql <<'SQL'
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE orbit_qa TO orbit_app;
GRANT USAGE ON SCHEMA public TO orbit_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO orbit_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO orbit_app;
SQL
export SPRING_PROFILES_ACTIVE=production SPRING_FLYWAY_ENABLED=false GYM_BIND_ADDRESS=127.0.0.1
export GYM_DB_USER=orbit_app GYM_DB_URL="jdbc:postgresql://127.0.0.1:$pgport/orbit_qa"
export GYM_PUBLIC_HOST=public.orbit.example.test GYM_OPERATOR_HOST=ops.orbit.example.test GYM_OPERATOR_DISABLED=false
export GYM_TEST_URL="http://127.0.0.1:$appport" GYM_TRUSTED_PROXY_IP=127.0.0.1
export GYM_DEMO=false GYM_MEMBER_DEMO_SMS=false GYM_REGISTRATION=false GYM_RENEWALS_SCHEDULER=false GYM_PAYMENT_ALLOW_SIMULATION=false
export GYM_PLATFORM_ADMIN_USERNAME=orbit_qa_operator
fresh_operator() {
  export GYM_PLATFORM_ADMIN_PASSWORD=$(random)
  export GYM_PLATFORM_ADMIN_TOTP_SECRET=$(python3 -c 'import secrets,base64; print(base64.b32encode(secrets.token_bytes(20)).decode())')
}
migrate() {
  FLYWAY_URL="$GYM_DB_URL" FLYWAY_USER="$PGUSER" FLYWAY_PASSWORD="$migrator_password" \
    java -Dloader.main=com.gym.gym_system.DatabaseMigrate -cp "$1" org.springframework.boot.loader.launch.PropertiesLauncher
  psql -c 'REVOKE ALL ON public.flyway_schema_history FROM orbit_app;'
  [[ $(PGUSER=orbit_app PGPASSWORD="$GYM_DB_PASSWORD" psql -At -c "SELECT has_schema_privilege(current_user,'public','CREATE') OR has_table_privilege(current_user,'public.flyway_schema_history','UPDATE');") == f ]]
}
launch() {
  local jar=$1 log=$2 web_dist=${3:-${QA_WEB_DIST:-}}
  # Use the built Angular distribution when explicitly provided; otherwise the jar must package it.
  local args=(--server.address=127.0.0.1 "--server.port=$appport")
  if [[ -n "$web_dist" ]]; then args+=("--spring.web.resources.static-locations=file:$(realpath "$web_dist")/"); fi
  java -jar "$jar" "${args[@]}" > "$work/$log" 2>&1 &
  app=$!
  for _ in $(seq 1 60); do
    if ! kill -0 "$app" 2>/dev/null; then return 1; fi
    if curl --noproxy '*' -fsS --max-time 2 -H "Host: $GYM_PUBLIC_HOST" "$GYM_TEST_URL/" >/dev/null 2>&1; then return 0; fi
    sleep 1
  done
  return 1
}
stop_app() { kill "$app"; wait "$app" || true; app=; }
launch_operator() {
  local jar=$1
  GYM_DB_USER=orbit_desktop_admin GYM_DB_PASSWORD="$QA_DESKTOP_PASSWORD" GYM_OPERATOR_DISABLED=false \
    java -jar "$jar" --server.address=127.0.0.1 "--server.port=$opsport" > "$work/operator.log" 2>&1 &
  operator_app=$!
  export GYM_TEST_OPS_URL="http://127.0.0.1:$opsport"
  for _ in $(seq 1 60); do
    if ! kill -0 "$operator_app" 2>/dev/null; then return 1; fi
    if curl --noproxy '*' -fsS --max-time 2 -H "Host: $GYM_OPERATOR_HOST" "$GYM_TEST_OPS_URL/api/platform/operator-entry" >/dev/null 2>&1; then return 0; fi
    sleep 1
  done
  return 1
}
backup_restore() {
  local expected
  # Use an ephemeral test recipient. In production the decryption key must
  # be stored separately from the encrypted backup, not in a release artifact.
  openssl req -x509 -newkey rsa:3072 -keyout backup-test.key -out backup-test.crt \
    -sha256 -days 1 -noenc -subj /CN=nadi-isolated-qa >/dev/null 2>&1
  "$PG_CLIENT_BIN/pg_dump" --format=custom --no-owner --no-acl \
    | openssl cms -encrypt -aes-256-gcm -binary -outform DER -recip backup-test.crt -out orbit-qa.dump.cms
  [[ -s orbit-qa.dump.cms ]]
  # Verify authenticated decryption before feeding the archive to restoring SQL.
  openssl cms -decrypt -inform DER -binary -in orbit-qa.dump.cms -recip backup-test.crt \
    -inkey backup-test.key -out /dev/null
  psql -d postgres -c 'CREATE DATABASE orbit_qa_restore;'
  openssl cms -decrypt -inform DER -binary -in orbit-qa.dump.cms -recip backup-test.crt -inkey backup-test.key \
    | "$PG_CLIENT_BIN/pg_restore" --no-owner --no-acl --single-transaction --exit-on-error -d orbit_qa_restore
  expected=$(psql -At -F',' -c 'SELECT (SELECT count(*) FROM gyms),(SELECT count(*) FROM members),(SELECT count(*) FROM memberships),(SELECT count(*) FROM payments),(SELECT count(*) FROM check_ins),(SELECT count(*) FROM flyway_schema_history WHERE success);')
  [[ "$expected" == "$(psql -d orbit_qa_restore -At -F',' -c 'SELECT (SELECT count(*) FROM gyms),(SELECT count(*) FROM members),(SELECT count(*) FROM memberships),(SELECT count(*) FROM payments),(SELECT count(*) FROM check_ins),(SELECT count(*) FROM flyway_schema_history WHERE success);')" ]]
  psql -d orbit_qa_restore <<'SQL'
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE orbit_qa_restore TO orbit_app;
GRANT USAGE ON SCHEMA public TO orbit_app;
SELECT format('GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.%I TO orbit_app', tablename)
  FROM pg_catalog.pg_tables WHERE schemaname = 'public'
  AND tablename NOT IN ('flyway_schema_history','attendance_codes','gym_member_audit','platform_gym_audit')
\gexec
SELECT format('GRANT USAGE, SELECT ON SEQUENCE public.%I TO orbit_app', sequencename)
  FROM pg_catalog.pg_sequences WHERE schemaname = 'public'
  AND sequencename NOT IN ('attendance_codes_id_seq','gym_member_audit_id_seq','platform_gym_audit_id_seq')
\gexec
SQL
  if [[ $mode == upgrade ]]; then
    psql -d orbit_qa_restore -f "$tests/../deploy/member-checkin/public-runtime-grants.sql"
  fi
  printf 'PASS: encrypted database dump, restored to a separate database, six persisted row counts reconciled.\n'
}
fresh_operator
export GYM_MEMBER_PASSWORD_ENABLED=false
migrate "$baseline"
launch "$baseline" baseline.log "${QA_BASELINE_WEB_DIST:-${QA_WEB_DIST:-}}"
python3 "$tests/smoke_production.py"
stop_app

if [[ $mode == upgrade ]]; then
  # Existing data in orbit_qa survives the V5 → candidate upgrade.
  before=$(psql -At -c "SELECT gym_id || ':' || name FROM members WHERE name='Final QA Import';")
  [[ -n "$before" ]]
  # Match the existing hosted public/desktop roles without granting default rights
  # to any new tables. The release grant files are the only candidate escalation.
  psql <<'SQL'
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE SELECT, INSERT, UPDATE, DELETE ON TABLES FROM orbit_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE USAGE, SELECT ON SEQUENCES FROM orbit_app;
GRANT CONNECT ON DATABASE orbit_qa TO orbit_desktop_admin;
GRANT USAGE ON SCHEMA public TO orbit_desktop_admin;
GRANT SELECT, INSERT ON public.gyms, public.staff_accounts TO orbit_desktop_admin;
GRANT UPDATE (name) ON public.gyms TO orbit_desktop_admin;
GRANT SELECT, INSERT, UPDATE ON public.saas_plans, public.saas_subscriptions, public.saas_charges TO orbit_desktop_admin;
GRANT USAGE ON SEQUENCE public.gyms_id_seq, public.staff_accounts_id_seq, public.saas_plans_id_seq, public.saas_charges_id_seq TO orbit_desktop_admin;
GRANT SELECT, UPDATE (last_step) ON public.orbit_operator_totp TO orbit_desktop_admin;
SQL
  fresh_operator
  export GYM_MEMBER_PASSWORD_ENABLED=true GYM_OPERATOR_DISABLED=true
  migrate "$candidate"
  psql -f "$tests/../deploy/member-checkin/public-runtime-grants.sql"
  psql -f "$tests/../deploy/member-checkin/desktop-operator-grants.sql"
  printf 'PASS: exact release SQL applied over independent hosted-profile roles.\n'
  [[ "$before" == "$(psql -At -c "SELECT gym_id || ':' || name FROM members WHERE name='Final QA Import';")" ]]
  # Hosted schema advances before the new app and stays forward on rollback.
  # Confirm the unchanged public binary still boots against the additive upgrade.
  launch "$baseline" rollback-compatibility.log "${QA_BASELINE_WEB_DIST:-${QA_WEB_DIST:-}}"
  python3 "$tests/smoke_release.py" --restored-baseline-fixture
  stop_app
  printf 'PASS: previous public binary boots and serves its V5 fixture against V7 schema.\n'
  launch "$candidate" candidate.log
  launch_operator "$candidate"
  header() {
    curl --noproxy '*' -fsS -D - -o /dev/null -H "Host: $1" "$2$3"       | tr -d '\r' | grep -i '^permissions-policy:'
  }
  [[ $(header "$GYM_PUBLIC_HOST" "$GYM_TEST_URL" /) == *'camera=(self)'* ]]
  [[ $(header "$GYM_PUBLIC_HOST" "$GYM_TEST_URL" /api/auth/csrf) == *'camera=()'* ]]
  [[ $(header "$GYM_OPERATOR_HOST" "$GYM_TEST_OPS_URL" /api/platform/operator-entry) == *'camera=()'* ]]
  curl --noproxy '*' -fsS -H "Host: $GYM_PUBLIC_HOST" "$GYM_TEST_URL/healthz" >/dev/null
  curl --noproxy '*' -fsS -H "Host: healthcheck.railway.app" "$GYM_TEST_URL/healthz" >/dev/null
  [[ "$(curl --noproxy '*' -sS -o /dev/null -w '%{http_code}' -H "Host: healthcheck.railway.app" "$GYM_TEST_URL/")" == 404 ]]
  [[ "$(curl --noproxy '*' -sS -o /dev/null -w '%{http_code}' -H "Host: invalid.orbit.example.test" "$GYM_TEST_URL/healthz")" == 404 ]]
  printf 'PASS: camera permitted only for same-origin public application HTML; public API and operator routes deny camera.\n'
  if [[ -n ${QA_CADDY:-} ]]; then
    edge_port=$(freeport)
    export XDG_DATA_HOME="$work/ca" XDG_CONFIG_HOME="$work/caddy-config"
    cat > "$work/Caddyfile" <<EDGE
{
  admin off
  skip_install_trust
  auto_https disable_redirects
  default_bind 127.0.0.1
}
https://localhost:$edge_port {
  tls internal
  reverse_proxy 127.0.0.1:$appport {
    header_up Host $GYM_PUBLIC_HOST
  }
}
EDGE
    "$QA_CADDY" run --config "$work/Caddyfile" --adapter caddyfile >"$work/edge.log" 2>&1 &
    edge_app=$!
    for _ in $(seq 1 20); do
      if ! kill -0 "$edge_app" 2>/dev/null; then exit 1; fi
      if curl --noproxy '*' -fsSk --resolve "localhost:$edge_port:127.0.0.1" "https://localhost:$edge_port/" >/dev/null 2>&1; then break; fi
      sleep 1
    done
    curl --noproxy '*' -fsSk --resolve "localhost:$edge_port:127.0.0.1" "https://localhost:$edge_port/" >/dev/null
    export QA_BROWSER_FIXTURE="$work/browser-fixture.json" QA_BROWSER_URL="https://localhost:$edge_port"
    printf 'Synthetic HTTPS browser fixture after checks: %s\n' "$QA_BROWSER_FIXTURE"
  fi
  # The operator's production replay watermark is database-wide. Even a
  # fresh synthetic secret cannot legitimately reuse the previous time slot.
  prior_step=$(psql -At -c 'SELECT last_step FROM public.orbit_operator_totp WHERE id=1;')
  if [[ $prior_step =~ ^[0-9]+$ ]]; then
    now=$(date +%s)
    wait_secs=$(( (prior_step + 1) * 30 - now + 1 ))
    if (( wait_secs > 0 )); then
      (( wait_secs <= 31 ))
      sleep "$wait_secs"
    fi
  fi
  python3 "$tests/smoke_release.py"
  [[ "$(psql -At -c "SELECT count(*) FROM public.platform_gym_audit a JOIN public.gyms g ON g.id=a.gym_id WHERE g.slug='qa-left' AND a.action IN ('CREATE','EDIT','ARCHIVE','UNARCHIVE');")" == 4 ]]
  [[ "$(psql -At -c "SELECT count(*) FROM public.gym_member_audit a JOIN public.gyms g ON g.id=a.gym_id WHERE g.slug='qa-left' AND a.action IN ('ARCHIVE','RESTORE','RECOVERY_ISSUED');")" == 3 ]]
  [[ "$(PGUSER=orbit_app PGPASSWORD="$GYM_DB_PASSWORD" psql -At -c "SELECT has_table_privilege(current_user,'public.gym_member_audit','SELECT') OR has_table_privilege(current_user,'public.gym_member_audit','UPDATE');")" == f ]]
  [[ "$(PGUSER=orbit_desktop_admin PGPASSWORD="$QA_DESKTOP_PASSWORD" psql -At -c "SELECT has_table_privilege(current_user,'public.platform_gym_audit','SELECT') OR has_table_privilege(current_user,'public.members','SELECT');")" == f ]]
  printf 'PASS: append-only audit rows written without granting runtime SELECT or UPDATE rights on them.\n'
  if [[ -n ${QA_BROWSER_COMMAND:-} ]]; then
    [[ -x "$QA_BROWSER_COMMAND" && -f ${QA_BROWSER_FIXTURE:-/dev/null} ]]
    "$QA_BROWSER_COMMAND" "$QA_BROWSER_FIXTURE"
  fi
  hold=${QA_BROWSER_HOLD_SECONDS:-0}
  if [[ -n ${QA_BROWSER_FIXTURE:-} && $hold =~ ^[0-9]{1,3}$ && $hold -le 300 ]]; then sleep "$hold"; fi
  if [[ -n $edge_app ]]; then kill "$edge_app"; wait "$edge_app" || true; edge_app=; fi
  stop_app
  kill "$operator_app"; wait "$operator_app" || true; operator_app=
fi
backup_restore
if [[ $mode == baseline ]]; then restored_jar=$baseline; restored_web=${QA_BASELINE_WEB_DIST:-${QA_WEB_DIST:-}}; else restored_jar=$candidate; restored_web=${QA_WEB_DIST:-}; fi
export GYM_DB_URL="jdbc:postgresql://127.0.0.1:$pgport/orbit_qa_restore"
launch "$restored_jar" restored.log "$restored_web"
python3 "$tests/smoke_release.py" --restored-baseline-fixture
stop_app
printf 'PASS: %s isolated release stage complete; no production access.\n' "$mode"
