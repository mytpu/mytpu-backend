#!/usr/bin/env bash
# Проверка маршрутов Caddy стенда ТПУ без Docker: поднимает настоящий конфиг из deploy/tpu-server/Caddyfile
# и заглушки на месте шлюза (8081), порта консоли (18090) и assistant (8082), затем прогоняет маршруты
# из спецификации (SPA, API консоли, публичные пути, отказы, ограничение по сетям).
#   bash deploy/tpu-server/smoke-routes.sh --caddy /usr/bin/caddy --console-dir console/dist/console/browser
# Печатает «ok: <проверка>» по каждой строке; при любом расхождении — «FAIL» и код 1.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
CADDY="${CADDY:-caddy}"
PYTHON="${PYTHON:-python3}"
CONSOLE_DIR=""
ENV_FILE="$HERE/server.env.example"
TEMPLATE="$HERE/Caddyfile"
PORT=18443

while [ $# -gt 0 ]; do
    case "$1" in
        --caddy) CADDY="$2"; shift 2 ;;
        --python) PYTHON="$2"; shift 2 ;;
        --console-dir) CONSOLE_DIR="$2"; shift 2 ;;
        --env) ENV_FILE="$2"; shift 2 ;;
        --template) TEMPLATE="$2"; shift 2 ;;
        --port) PORT="$2"; shift 2 ;;
        *) echo "smoke-routes: неизвестный аргумент $1" >&2; exit 2 ;;
    esac
done

[ -n "$CONSOLE_DIR" ] && [ -d "$CONSOLE_DIR" ] || { echo "smoke-routes: --console-dir — каталог сборки Angular" >&2; exit 2; }
command -v "$CADDY" >/dev/null || { echo "smoke-routes: нет caddy ($CADDY)" >&2; exit 2; }
command -v "$PYTHON" >/dev/null || { echo "smoke-routes: нет $PYTHON" >&2; exit 2; }

WORK="$(mktemp -d)"
FAILS=0
PIDS=()
cleanup() {
    for pid in "${PIDS[@]:-}"; do [ -n "$pid" ] && kill "$pid" 2>/dev/null || true; done
    wait 2>/dev/null || true
    rm -rf "$WORK"
}
trap cleanup EXIT

# Заглушка сервиса: любой путь — 200 и тело «proxied:<порт>», чтобы отличить проксирование от ответа Caddy
cat > "$WORK/backend.py" <<'PY'
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port = int(sys.argv[1])
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def _reply(self):
        # Тело показывает порт заглушки и пришедший X-Forwarded-For: на порту консоли его быть не должно
        xff = self.headers.get("X-Forwarded-For", "-")
        # Тело запроса вычитывается: иначе следующий запрос на том же соединении ломается
        length = int(self.headers.get("Content-Length") or 0)
        if length:
            self.rfile.read(length)
        body = ("proxied:%d xff=%s" % (port, xff)).encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)
    do_GET = do_POST = do_HEAD = _reply
    def log_message(self, *args):
        pass

class Server(ThreadingHTTPServer):
    # Caddy закрывает соединения при остановке — шумные трассировки не нужны
    def handle_error(self, request, client_address):
        pass

Server(("127.0.0.1", port), Handler).serve_forever()
PY

for port in 8081 8082 18090; do
    "$PYTHON" "$WORK/backend.py" "$port" & PIDS+=("$!")
done

status() { # status <url> [curl-args...] → код ответа
    local url="$1" code; shift
    code="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 5 "$@" "$url" 2>/dev/null)" || true
    printf '%s' "${code:-000}"
}
body() { # body <url> [curl-args...]
    local url="$1"; shift
    curl -sS --max-time 5 "$@" "$url" 2>/dev/null || true
}
header() { # header <url> <имя-заголовка> [curl-args...]
    local url="$1" name="$2"; shift 2
    curl -sS -o /dev/null -D - --max-time 5 "$@" "$url" 2>/dev/null | tr -d '\r' | awk -v n="$name" 'tolower($0) ~ "^" tolower(n) ":" {sub(/^[^:]+:[ ]*/, ""); print; exit}'
}
expect() { # expect <описание> <ожидаемое> <фактическое>
    if [ "$2" = "$3" ]; then
        echo "ok: $1"
    else
        echo "FAIL: $1 — ожидалось «$2», получено «$3»" >&2
        FAILS=$((FAILS + 1))
    fi
}
expect_any() { # expect_any <описание> <варианты через |> <фактическое>
    case "|$2|" in
        *"|$3|"*) echo "ok: $1" ;;
        *) echo "FAIL: $1 — ожидалось одно из «$2», получено «$3»" >&2; FAILS=$((FAILS + 1)) ;;
    esac
}
expect_contains() {
    case "$3" in
        *"$2"*) echo "ok: $1" ;;
        *) echo "FAIL: $1 — в ответе нет «$2» (получено «$3»)" >&2; FAILS=$((FAILS + 1)) ;;
    esac
}
expect_not_contains() {
    case "$3" in
        *"$2"*) echo "FAIL: $1 — в ответе есть запрещённое «$2»" >&2; FAILS=$((FAILS + 1)) ;;
        *) echo "ok: $1" ;;
    esac
}

start_caddy() { # start_caddy <конфиг> → pid
    "$CADDY" run --config "$1" --adapter caddyfile >/dev/null 2>"$WORK/caddy.err" &
    local pid=$!
    PIDS+=("$pid")
    for _ in $(seq 1 50); do
        if [ "$(status "http://127.0.0.1:$PORT/actuator/health")" != "000" ]; then
            echo "$pid"
            return 0
        fi
        sleep 0.2
    done
    echo "smoke-routes: Caddy не поднялся: $(cat "$WORK/caddy.err")" >&2
    return 1
}

stop_caddy() { # stop_caddy <pid>
    kill "$1" 2>/dev/null || true
    for _ in $(seq 1 25); do
        if [ "$(status "http://127.0.0.1:$PORT/actuator/health")" = "000" ]; then return 0; fi
        sleep 0.2
    done
}

render() { # render <networks> <файл> — печатает путь к конфигу, готовому к запуску
    local nets="$1" out="$2"
    {
        # shellcheck disable=SC1090
        set -a; . "$ENV_FILE"; set +a
        printf 'MYTPU_HOST=%s\n' "${MYTPU_HOST:-mytpu.red.tpu.ru}"
        printf 'MYTPU_TLS=upstream\n'
        printf 'MYTPU_LISTEN=127.0.0.1:%s\n' "$PORT"
        printf 'MYTPU_CONSOLE_ROOT=%s\n' "$CONSOLE_DIR"
        printf 'CONSOLE_ALLOWED_NETWORKS="%s"\n' "$nets"
    } > "$WORK/render.env"
    bash "$HERE/render-caddyfile.sh" "$WORK/render.env" "$TEMPLATE" > "$out"
    # Как на сервере: файл маршрутов подключается к основному конфигу. admin off — чтобы прогоны не спорили
    # за административный порт Caddy и не мешали друг другу
    printf '{\n\tadmin off\n}\nimport %s\n' "$(basename "$out")" > "$out.run"
    "$CADDY" validate --config "$out.run" --adapter caddyfile 2>&1 | grep -q 'Valid configuration' \
        || { echo "smoke-routes: caddy validate не принял $out" >&2; return 1; }
    printf '%s\n' "$out.run"
}

render_identity() { # render_identity <файл> — конфиг с включёнными веб-страницами и identity
    local out="$1"
    mkdir -p "$WORK/web/assets"
    printf '<!doctype html><title>web</title>' > "$WORK/web/index.html"
    printf 'console.log(1)' > "$WORK/web/assets/app.js"
    mkdir -p "$WORK/ca"
    : > "$WORK/ca/ca.pem"
    {
        # shellcheck disable=SC1090
        set -a; . "$ENV_FILE"; set +a
        printf 'MYTPU_HOST=%s\n' "${MYTPU_HOST:-mytpu.red.tpu.ru}"
        printf 'MYTPU_TLS=upstream\n'
        printf 'MYTPU_LISTEN=127.0.0.1:%s\n' "$PORT"
        printf 'MYTPU_CONSOLE_ROOT=%s\n' "$CONSOLE_DIR"
        printf 'CONSOLE_ALLOWED_NETWORKS="127.0.0.1/32"\n'
    } > "$WORK/identity.render.env"
    bash "$HERE/render-caddyfile.sh" "$WORK/identity.render.env" "$TEMPLATE" \
        true true "$WORK/ca" "$WORK/web" > "$out"
    # Caddy под Windows не понимает MSYS-пути /tmp; в CI (Linux) cygpath отсутствует и конфиг не меняется.
    if command -v cygpath >/dev/null 2>&1; then
        sed -i "s#${WORK}/ca/ca\\.pem#$(cygpath -m "$WORK/ca")/ca.pem#g; \
            s#${WORK}/web#$(cygpath -m "$WORK/web")#g" "$out"
    fi
    printf '{\n\tadmin off\n}\nimport %s\n' "$(basename "$out")" > "$out.run"
    if ! "$CADDY" validate --config "$out.run" --adapter caddyfile > "$WORK/validate.log" 2>&1 \
        || ! grep -q 'Valid configuration' "$WORK/validate.log"; then
        echo "smoke-routes: caddy validate не принял $out" >&2
        cat "$WORK/validate.log" >&2
        return 1
    fi
    printf '%s\n' "$out.run"
}

asset="$(cd "$CONSOLE_DIR" && ls | grep -E -- '-[A-Za-z0-9]{6,}\.js$' | head -1 || true)"

echo "== Маршруты: консоль открыта разрешённой сети"
open_run="$(render "127.0.0.1/32" "$WORK/open.caddy")" || exit 1
pid="$(start_caddy "$open_run")"; PIDS+=("$pid")
B="http://127.0.0.1:$PORT"

expect "GET /console/ — 200" "200" "$(status "$B/console/")"
expect_contains "GET /console/ — base href" '<base href="/console/' "$(body "$B/console/")"
# CSP консоли script-src 'self' блокирует inline-загрузчик critical CSS (Beasties): без его отключения
# styles-*.css остаётся media=print и тёмные токены темы не применяются
expect_not_contains "GET /console/ — нет inline-загрузчика critical CSS" 'data-beasties-media' "$(body "$B/console/")"
expect_contains "GET /console/ — CSP" "default-src 'self'" "$(header "$B/console/" Content-Security-Policy)"
expect_contains "GET /console/ — X-Frame-Options" 'DENY' "$(header "$B/console/" X-Frame-Options)"
expect_contains "GET /console/ — Referrer-Policy" 'strict-origin-when-cross-origin' "$(header "$B/console/" Referrer-Policy)"
expect "GET /console/keys — вложенная страница 200" "200" "$(status "$B/console/keys")"
expect_contains "GET /console/keys — отдана SPA" 'app-root' "$(body "$B/console/keys")"
expect "GET /console — редирект 308" "308" "$(status "$B/console")"
expect_contains "GET /console — Location /console/" '/console/' "$(header "$B/console" Location)"
expect "GET /console/index.html — 200" "200" "$(status "$B/console/index.html")"
expect_contains "GET /console/index.html — no-cache" 'no-cache' "$(header "$B/console/index.html" Cache-Control)"
if [ -n "$asset" ]; then
    expect "GET /console/$asset — 200" "200" "$(status "$B/console/$asset")"
    expect_contains "GET /console/$asset — immutable" 'immutable' "$(header "$B/console/$asset" Cache-Control)"
else
    echo "FAIL: в сборке нет файла с хешем в имени — проверка кэша не выполнена" >&2
    FAILS=$((FAILS + 1))
fi
expect_contains "GET /admin/api/keys — через порт консоли" "proxied:18090" "$(body "$B/admin/api/keys")"
expect_contains "POST /admin/api/files — через порт консоли" "proxied:18090" "$(curl -sS --max-time 5 -X POST -H 'Content-Type: application/octet-stream' --data-binary 'x' "$B/admin/api/files" 2>/dev/null || true)"
expect_contains "GET /mcp — MCP-шлюз" "proxied:8081" "$(body "$B/mcp")"
expect_contains "GET /actuator/health — шлюз" "proxied:8081" "$(body "$B/actuator/health")"
expect_contains "GET /api/ai/chat/stream — assistant" "proxied:8082" "$(body "$B/api/ai/chat/stream")"
expect "GET /internal/tools — 404" "404" "$(status "$B/internal/tools")"
expect "GET /admin — 404 (нет API без /api)" "404" "$(status "$B/admin")"
expect "GET / — 404" "404" "$(status "$B/")"
expect_any "GET /console/..%2f..%2fetc/passwd — отказ (400 или 404)" "400|404" "$(status "$B/console/..%2f..%2fetc/passwd")"
expect "GET /mcp/..;/admin/api/keys — 400" "400" "$(status --path-as-is "$B/mcp/..;/admin/api/keys")"

# Заголовки адреса: на порт консоли адрес клиента не передаётся, публичным маршрутам — передаётся
# (в режиме upstream его присылает входной прокси, поэтому Caddy просто сохраняет полученное значение)
expect_contains "порт консоли не получает X-Forwarded-For" "xff=-" "$(body "$B/admin/api/keys")"
expect_contains "адрес клиента от входного прокси сохраняется" "xff=10.9.8.7" \
    "$(body "$B/mcp" -H 'X-Forwarded-For: 10.9.8.7')"

# Лимиты тела: консоль принимает документ до 20 МБ, публичные API — не больше 2 МБ
dd if=/dev/zero of="$WORK/three" bs=1M count=3 2>/dev/null || dd if=/dev/zero of="$WORK/three" bs=1048576 count=3 2>/dev/null
dd if=/dev/zero of="$WORK/large" bs=1M count=25 2>/dev/null || dd if=/dev/zero of="$WORK/large" bs=1048576 count=25 2>/dev/null
expect_contains "загрузка 3 МБ через консоль проходит" "proxied:18090" \
    "$(curl -sS --max-time 15 -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/three" "$B/admin/api/rag/files" 2>/dev/null || true)"
# Caddy отвечает 413 и закрывает соединение: curl может не успеть прочитать ответ, поэтому «не принято»
expect_any "загрузка 25 МБ через консоль отклонена" "413|000" \
    "$(status -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/large" "$B/admin/api/rag/files")"
expect_any "публичный API 3 МБ отклонён" "413|000" \
    "$(status -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/three" "$B/api/ai/chat")"

# Режим upstream: слушается только loopback, иначе порт доступен на всех интерфейсах
"$CADDY" adapt --config "$open_run" --adapter caddyfile 2>/dev/null > "$WORK/adapted.json"
listen="$(python3 - "$WORK/adapted.json" <<'PY'
import json, sys
cfg = json.load(open(sys.argv[1], encoding="utf-8"))
server = list(cfg["apps"]["http"]["servers"].values())[0]
print(server["listen"][0])
PY
)"
expect "смотрит только на loopback" "127.0.0.1:$PORT" "$listen"
stop_caddy "$pid"

echo "== Маршруты: веб-страницы и статика с включённым identity"
identity_run="$(render_identity "$WORK/identity.caddy")" || exit 1
pid="$(start_caddy "$identity_run")"; PIDS+=("$pid")
expect "GET / — 200" "200" "$(status "$B/")"
expect_contains "GET / — CSP" "default-src 'self'" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — X-Frame-Options" 'DENY' "$(header "$B/" X-Frame-Options)"
expect_contains "GET / — Referrer-Policy" 'strict-origin-when-cross-origin' "$(header "$B/" Referrer-Policy)"
expect "GET /assets/app.js — 200" "200" "$(status "$B/assets/app.js")"
expect_contains "GET /assets/app.js — CSP" "script-src 'self'" "$(header "$B/assets/app.js" Content-Security-Policy)"
expect_contains "GET / — CSP img-src разрешает фото ТПУ" "img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — CSP разрешает blob-worker Draco" "worker-src 'self' blob:;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — CSP img-src разрешает хост формы Bitrix24" "img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — CSP script-src разрешает WASM, eval формы Bitrix24 и её хост" "script-src 'self' 'wasm-unsafe-eval' 'unsafe-eval' https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — CSP frame-src разрешает iframe формы Bitrix24" "frame-src https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / — CSP form-action разрешает отправку формы Bitrix24" "form-action 'self' https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
stop_caddy "$pid"

echo "== Маршруты: внешняя сеть (10.0.0.0/8) не входит в разрешённые"
deny_run="$(render "10.0.0.0/8" "$WORK/deny.caddy")" || exit 1
pid="$(start_caddy "$deny_run")"; PIDS+=("$pid")
expect "GET /console/ — 404 чужой сети" "404" "$(status "$B/console/")"
expect "GET /admin/api/keys — 404 чужой сети" "404" "$(status "$B/admin/api/keys")"
expect_contains "GET /mcp — публичный путь не затронут" "proxied:8081" "$(body "$B/mcp")"
stop_caddy "$pid"

echo "== Маршруты: консоль закрыта (CONSOLE_ALLOWED_NETWORKS пуст)"
closed_run="$(render "" "$WORK/closed.caddy")" || exit 1
pid="$(start_caddy "$closed_run")"; PIDS+=("$pid")
expect "GET /console/ — 404 закрытой консоли" "404" "$(status "$B/console/")"
expect "GET /admin/api/keys — 404 закрытой консоли" "404" "$(status "$B/admin/api/keys")"
expect_contains "GET /api/ai/chat/stream — публичный путь не затронут" "proxied:8082" "$(body "$B/api/ai/chat/stream")"
stop_caddy "$pid"

if [ "$FAILS" -ne 0 ]; then
    echo "smoke-routes: провалено проверок — $FAILS" >&2
    exit 1
fi
echo "smoke-routes: все маршруты в порядке"
