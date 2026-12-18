#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/../run"
command -v java >/dev/null 2>&1 || { echo 'Java 21 is required.' >&2; exit 1; }
[ -f gymdesk.jar ] || { echo 'Extract the complete NadiOrbit-Windows archive first.' >&2; exit 1; }
export SERVER_PORT="${SERVER_PORT:-8082}"
printf 'Open http://127.0.0.1:%s after the app starts. Keep this process running.\n' "$SERVER_PORT"
exec java -jar gymdesk.jar --server.address=127.0.0.1 "--server.port=$SERVER_PORT" --spring.web.resources.static-locations=file:./web/ --spring.config.additional-location=optional:file:./installation.properties
