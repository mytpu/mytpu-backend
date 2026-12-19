#!/bin/bash
# Проверка контейнера для Spring-образов. Gateway/rag/assistant отдают /actuator/health по HTTP;
# identity и шлюз с TLS слушают HTTPS — для них проверяем, что порт принимает соединения.
set -u

port="${HEALTHCHECK_PORT:-${IDENTITY_PORT:-8080}}"
exec 3<>/dev/tcp/127.0.0.1/"$port" || exit 1

if [ "${SERVER_SSL_ENABLED:-false}" = "true" ]; then
    exit 0
fi

printf 'GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
grep -q '"status":"UP"' <&3
