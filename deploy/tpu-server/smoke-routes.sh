#!/usr/bin/env bash
# РџСЂРѕРІРµСЂРєР° РјР°СЂС€СЂСѓС‚РѕРІ Caddy СЃС‚РµРЅРґР° РўРџРЈ Р±РµР· Docker: РїРѕРґРЅРёРјР°РµС‚ РЅР°СЃС‚РѕСЏС‰РёР№ РєРѕРЅС„РёРі РёР· deploy/tpu-server/Caddyfile
# Рё Р·Р°РіР»СѓС€РєРё РЅР° РјРµСЃС‚Рµ С€Р»СЋР·Р° (8081), РїРѕСЂС‚Р° РєРѕРЅСЃРѕР»Рё (18090) Рё assistant (8082), Р·Р°С‚РµРј РїСЂРѕРіРѕРЅСЏРµС‚ РјР°СЂС€СЂСѓС‚С‹
# РёР· СЃРїРµС†РёС„РёРєР°С†РёРё (SPA, API РєРѕРЅСЃРѕР»Рё, РїСѓР±Р»РёС‡РЅС‹Рµ РїСѓС‚Рё, РѕС‚РєР°Р·С‹, РѕРіСЂР°РЅРёС‡РµРЅРёРµ РїРѕ СЃРµС‚СЏРј).
#   bash deploy/tpu-server/smoke-routes.sh --caddy /usr/bin/caddy --console-dir console/dist/console/browser
# РџРµС‡Р°С‚Р°РµС‚ В«ok: <РїСЂРѕРІРµСЂРєР°>В» РїРѕ РєР°Р¶РґРѕР№ СЃС‚СЂРѕРєРµ; РїСЂРё Р»СЋР±РѕРј СЂР°СЃС…РѕР¶РґРµРЅРёРё вЂ” В«FAILВ» Рё РєРѕРґ 1.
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
        *) echo "smoke-routes: РЅРµРёР·РІРµСЃС‚РЅС‹Р№ Р°СЂРіСѓРјРµРЅС‚ $1" >&2; exit 2 ;;
    esac
done

[ -n "$CONSOLE_DIR" ] && [ -d "$CONSOLE_DIR" ] || { echo "smoke-routes: --console-dir вЂ” РєР°С‚Р°Р»РѕРі СЃР±РѕСЂРєРё Angular" >&2; exit 2; }
command -v "$CADDY" >/dev/null || { echo "smoke-routes: РЅРµС‚ caddy ($CADDY)" >&2; exit 2; }
command -v "$PYTHON" >/dev/null || { echo "smoke-routes: РЅРµС‚ $PYTHON" >&2; exit 2; }

WORK="$(mktemp -d)"
FAILS=0
PIDS=()
cleanup() {
    for pid in "${PIDS[@]:-}"; do [ -n "$pid" ] && kill "$pid" 2>/dev/null || true; done
    wait 2>/dev/null || true
    rm -rf "$WORK"
}
trap cleanup EXIT

# Р—Р°РіР»СѓС€РєР° СЃРµСЂРІРёСЃР°: Р»СЋР±РѕР№ РїСѓС‚СЊ вЂ” 200 Рё С‚РµР»Рѕ В«proxied:<РїРѕСЂС‚>В», С‡С‚РѕР±С‹ РѕС‚Р»РёС‡РёС‚СЊ РїСЂРѕРєСЃРёСЂРѕРІР°РЅРёРµ РѕС‚ РѕС‚РІРµС‚Р° Caddy
cat > "$WORK/backend.py" <<'PY'
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port = int(sys.argv[1])
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def _reply(self):
        # РўРµР»Рѕ РїРѕРєР°Р·С‹РІР°РµС‚ РїРѕСЂС‚ Р·Р°РіР»СѓС€РєРё Рё РїСЂРёС€РµРґС€РёР№ X-Forwarded-For: РЅР° РїРѕСЂС‚Сѓ РєРѕРЅСЃРѕР»Рё РµРіРѕ Р±С‹С‚СЊ РЅРµ РґРѕР»Р¶РЅРѕ
        xff = self.headers.get("X-Forwarded-For", "-")
        # РўРµР»Рѕ Р·Р°РїСЂРѕСЃР° РІС‹С‡РёС‚С‹РІР°РµС‚СЃСЏ: РёРЅР°С‡Рµ СЃР»РµРґСѓСЋС‰РёР№ Р·Р°РїСЂРѕСЃ РЅР° С‚РѕРј Р¶Рµ СЃРѕРµРґРёРЅРµРЅРёРё Р»РѕРјР°РµС‚СЃСЏ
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
    # Caddy Р·Р°РєСЂС‹РІР°РµС‚ СЃРѕРµРґРёРЅРµРЅРёСЏ РїСЂРё РѕСЃС‚Р°РЅРѕРІРєРµ вЂ” С€СѓРјРЅС‹Рµ С‚СЂР°СЃСЃРёСЂРѕРІРєРё РЅРµ РЅСѓР¶РЅС‹
    def handle_error(self, request, client_address):
        pass

Server(("127.0.0.1", port), Handler).serve_forever()
PY

for port in 8081 8082 18090; do
    "$PYTHON" "$WORK/backend.py" "$port" & PIDS+=("$!")
done

status() { # status <url> [curl-args...] в†’ РєРѕРґ РѕС‚РІРµС‚Р°
    local url="$1" code; shift
    code="$(curl -sS -o /dev/null -w '%{http_code}' --max-time 5 "$@" "$url" 2>/dev/null)" || true
    printf '%s' "${code:-000}"
}
body() { # body <url> [curl-args...]
    local url="$1"; shift
    curl -sS --max-time 5 "$@" "$url" 2>/dev/null || true
}
header() { # header <url> <РёРјСЏ-Р·Р°РіРѕР»РѕРІРєР°> [curl-args...]
    local url="$1" name="$2"; shift 2
    curl -sS -o /dev/null -D - --max-time 5 "$@" "$url" 2>/dev/null | tr -d '\r' | awk -v n="$name" 'tolower($0) ~ "^" tolower(n) ":" {sub(/^[^:]+:[ ]*/, ""); print; exit}'
}
expect() { # expect <РѕРїРёСЃР°РЅРёРµ> <РѕР¶РёРґР°РµРјРѕРµ> <С„Р°РєС‚РёС‡РµСЃРєРѕРµ>
    if [ "$2" = "$3" ]; then
        echo "ok: $1"
    else
        echo "FAIL: $1 вЂ” РѕР¶РёРґР°Р»РѕСЃСЊ В«$2В», РїРѕР»СѓС‡РµРЅРѕ В«$3В»" >&2
        FAILS=$((FAILS + 1))
    fi
}
expect_any() { # expect_any <РѕРїРёСЃР°РЅРёРµ> <РІР°СЂРёР°РЅС‚С‹ С‡РµСЂРµР· |> <С„Р°РєС‚РёС‡РµСЃРєРѕРµ>
    case "|$2|" in
        *"|$3|"*) echo "ok: $1" ;;
        *) echo "FAIL: $1 вЂ” РѕР¶РёРґР°Р»РѕСЃСЊ РѕРґРЅРѕ РёР· В«$2В», РїРѕР»СѓС‡РµРЅРѕ В«$3В»" >&2; FAILS=$((FAILS + 1)) ;;
    esac
}
expect_contains() {
    case "$3" in
        *"$2"*) echo "ok: $1" ;;
        *) echo "FAIL: $1 вЂ” РІ РѕС‚РІРµС‚Рµ РЅРµС‚ В«$2В» (РїРѕР»СѓС‡РµРЅРѕ В«$3В»)" >&2; FAILS=$((FAILS + 1)) ;;
    esac
}

start_caddy() { # start_caddy <РєРѕРЅС„РёРі> в†’ pid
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
    echo "smoke-routes: Caddy РЅРµ РїРѕРґРЅСЏР»СЃСЏ: $(cat "$WORK/caddy.err")" >&2
    return 1
}

stop_caddy() { # stop_caddy <pid>
    kill "$1" 2>/dev/null || true
    for _ in $(seq 1 25); do
        if [ "$(status "http://127.0.0.1:$PORT/actuator/health")" = "000" ]; then return 0; fi
        sleep 0.2
    done
}

render() { # render <networks> <С„Р°Р№Р»> вЂ” РїРµС‡Р°С‚Р°РµС‚ РїСѓС‚СЊ Рє РєРѕРЅС„РёРіСѓ, РіРѕС‚РѕРІРѕРјСѓ Рє Р·Р°РїСѓСЃРєСѓ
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
    # РљР°Рє РЅР° СЃРµСЂРІРµСЂРµ: С„Р°Р№Р» РјР°СЂС€СЂСѓС‚РѕРІ РїРѕРґРєР»СЋС‡Р°РµС‚СЃСЏ Рє РѕСЃРЅРѕРІРЅРѕРјСѓ РєРѕРЅС„РёРіСѓ. admin off вЂ” С‡С‚РѕР±С‹ РїСЂРѕРіРѕРЅС‹ РЅРµ СЃРїРѕСЂРёР»Рё
    # Р·Р° Р°РґРјРёРЅРёСЃС‚СЂР°С‚РёРІРЅС‹Р№ РїРѕСЂС‚ Caddy Рё РЅРµ РјРµС€Р°Р»Рё РґСЂСѓРі РґСЂСѓРіСѓ
    printf '{\n\tadmin off\n}\nimport %s\n' "$(basename "$out")" > "$out.run"
    "$CADDY" validate --config "$out.run" --adapter caddyfile 2>&1 | grep -q 'Valid configuration' \
        || { echo "smoke-routes: caddy validate РЅРµ РїСЂРёРЅСЏР» $out" >&2; return 1; }
    printf '%s\n' "$out.run"
}

render_identity() { # render_identity <С„Р°Р№Р»> вЂ” РєРѕРЅС„РёРі СЃ РІРєР»СЋС‡С‘РЅРЅС‹РјРё РІРµР±-СЃС‚СЂР°РЅРёС†Р°РјРё Рё identity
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
    # Caddy РїРѕРґ Windows РЅРµ РїРѕРЅРёРјР°РµС‚ MSYS-РїСѓС‚Рё /tmp; РІ CI (Linux) cygpath РѕС‚СЃСѓС‚СЃС‚РІСѓРµС‚ Рё РєРѕРЅС„РёРі РЅРµ РјРµРЅСЏРµС‚СЃСЏ.
    if command -v cygpath >/dev/null 2>&1; then
        sed -i "s#${WORK}/ca/ca\\.pem#$(cygpath -m "$WORK/ca")/ca.pem#g; \
            s#${WORK}/web#$(cygpath -m "$WORK/web")#g" "$out"
    fi
    printf '{\n\tadmin off\n}\nimport %s\n' "$(basename "$out")" > "$out.run"
    if ! "$CADDY" validate --config "$out.run" --adapter caddyfile > "$WORK/validate.log" 2>&1 \
        || ! grep -q 'Valid configuration' "$WORK/validate.log"; then
        echo "smoke-routes: caddy validate РЅРµ РїСЂРёРЅСЏР» $out" >&2
        cat "$WORK/validate.log" >&2
        return 1
    fi
    printf '%s\n' "$out.run"
}

asset="$(cd "$CONSOLE_DIR" && ls | grep -E -- '-[A-Za-z0-9]{6,}\.js$' | head -1 || true)"

echo "== РњР°СЂС€СЂСѓС‚С‹: РєРѕРЅСЃРѕР»СЊ РѕС‚РєСЂС‹С‚Р° СЂР°Р·СЂРµС€С‘РЅРЅРѕР№ СЃРµС‚Рё"
open_run="$(render "127.0.0.1/32" "$WORK/open.caddy")" || exit 1
pid="$(start_caddy "$open_run")"; PIDS+=("$pid")
B="http://127.0.0.1:$PORT"

expect "GET /console/ вЂ” 200" "200" "$(status "$B/console/")"
expect_contains "GET /console/ вЂ” base href" '<base href="/console/' "$(body "$B/console/")"
expect_contains "GET /console/ вЂ” CSP" "default-src 'self'" "$(header "$B/console/" Content-Security-Policy)"
expect_contains "GET /console/ вЂ” X-Frame-Options" 'DENY' "$(header "$B/console/" X-Frame-Options)"
expect_contains "GET /console/ вЂ” Referrer-Policy" 'strict-origin-when-cross-origin' "$(header "$B/console/" Referrer-Policy)"
expect "GET /console/keys вЂ” РІР»РѕР¶РµРЅРЅР°СЏ СЃС‚СЂР°РЅРёС†Р° 200" "200" "$(status "$B/console/keys")"
expect_contains "GET /console/keys вЂ” РѕС‚РґР°РЅР° SPA" 'app-root' "$(body "$B/console/keys")"
expect "GET /console вЂ” СЂРµРґРёСЂРµРєС‚ 308" "308" "$(status "$B/console")"
expect_contains "GET /console вЂ” Location /console/" '/console/' "$(header "$B/console" Location)"
expect "GET /console/index.html вЂ” 200" "200" "$(status "$B/console/index.html")"
expect_contains "GET /console/index.html вЂ” no-cache" 'no-cache' "$(header "$B/console/index.html" Cache-Control)"
if [ -n "$asset" ]; then
    expect "GET /console/$asset вЂ” 200" "200" "$(status "$B/console/$asset")"
    expect_contains "GET /console/$asset вЂ” immutable" 'immutable' "$(header "$B/console/$asset" Cache-Control)"
else
    echo "FAIL: РІ СЃР±РѕСЂРєРµ РЅРµС‚ С„Р°Р№Р»Р° СЃ С…РµС€РµРј РІ РёРјРµРЅРё вЂ” РїСЂРѕРІРµСЂРєР° РєСЌС€Р° РЅРµ РІС‹РїРѕР»РЅРµРЅР°" >&2
    FAILS=$((FAILS + 1))
fi
expect_contains "GET /admin/api/keys вЂ” С‡РµСЂРµР· РїРѕСЂС‚ РєРѕРЅСЃРѕР»Рё" "proxied:18090" "$(body "$B/admin/api/keys")"
expect_contains "POST /admin/api/files вЂ” С‡РµСЂРµР· РїРѕСЂС‚ РєРѕРЅСЃРѕР»Рё" "proxied:18090" "$(curl -sS --max-time 5 -X POST -H 'Content-Type: application/octet-stream' --data-binary 'x' "$B/admin/api/files" 2>/dev/null || true)"
expect_contains "GET /mcp вЂ” MCP-С€Р»СЋР·" "proxied:8081" "$(body "$B/mcp")"
expect_contains "GET /actuator/health вЂ” С€Р»СЋР·" "proxied:8081" "$(body "$B/actuator/health")"
expect_contains "GET /api/ai/chat/stream вЂ” assistant" "proxied:8082" "$(body "$B/api/ai/chat/stream")"
expect "GET /internal/tools вЂ” 404" "404" "$(status "$B/internal/tools")"
expect "GET /admin вЂ” 404 (РЅРµС‚ API Р±РµР· /api)" "404" "$(status "$B/admin")"
expect "GET / вЂ” 404" "404" "$(status "$B/")"
expect_any "GET /console/..%2f..%2fetc/passwd вЂ” РѕС‚РєР°Р· (400 РёР»Рё 404)" "400|404" "$(status "$B/console/..%2f..%2fetc/passwd")"
expect "GET /mcp/..;/admin/api/keys вЂ” 400" "400" "$(status --path-as-is "$B/mcp/..;/admin/api/keys")"

# Р—Р°РіРѕР»РѕРІРєРё Р°РґСЂРµСЃР°: РЅР° РїРѕСЂС‚ РєРѕРЅСЃРѕР»Рё Р°РґСЂРµСЃ РєР»РёРµРЅС‚Р° РЅРµ РїРµСЂРµРґР°С‘С‚СЃСЏ, РїСѓР±Р»РёС‡РЅС‹Рј РјР°СЂС€СЂСѓС‚Р°Рј вЂ” РїРµСЂРµРґР°С‘С‚СЃСЏ
# (РІ СЂРµР¶РёРјРµ upstream РµРіРѕ РїСЂРёСЃС‹Р»Р°РµС‚ РІС…РѕРґРЅРѕР№ РїСЂРѕРєСЃРё, РїРѕСЌС‚РѕРјСѓ Caddy РїСЂРѕСЃС‚Рѕ СЃРѕС…СЂР°РЅСЏРµС‚ РїРѕР»СѓС‡РµРЅРЅРѕРµ Р·РЅР°С‡РµРЅРёРµ)
expect_contains "РїРѕСЂС‚ РєРѕРЅСЃРѕР»Рё РЅРµ РїРѕР»СѓС‡Р°РµС‚ X-Forwarded-For" "xff=-" "$(body "$B/admin/api/keys")"
expect_contains "Р°РґСЂРµСЃ РєР»РёРµРЅС‚Р° РѕС‚ РІС…РѕРґРЅРѕРіРѕ РїСЂРѕРєСЃРё СЃРѕС…СЂР°РЅСЏРµС‚СЃСЏ" "xff=10.9.8.7" \
    "$(body "$B/mcp" -H 'X-Forwarded-For: 10.9.8.7')"

# Р›РёРјРёС‚С‹ С‚РµР»Р°: РєРѕРЅСЃРѕР»СЊ РїСЂРёРЅРёРјР°РµС‚ РґРѕРєСѓРјРµРЅС‚ РґРѕ 20 РњР‘, РїСѓР±Р»РёС‡РЅС‹Рµ API вЂ” РЅРµ Р±РѕР»СЊС€Рµ 2 РњР‘
dd if=/dev/zero of="$WORK/three" bs=1M count=3 2>/dev/null || dd if=/dev/zero of="$WORK/three" bs=1048576 count=3 2>/dev/null
dd if=/dev/zero of="$WORK/large" bs=1M count=25 2>/dev/null || dd if=/dev/zero of="$WORK/large" bs=1048576 count=25 2>/dev/null
expect_contains "Р·Р°РіСЂСѓР·РєР° 3 РњР‘ С‡РµСЂРµР· РєРѕРЅСЃРѕР»СЊ РїСЂРѕС…РѕРґРёС‚" "proxied:18090" \
    "$(curl -sS --max-time 15 -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/three" "$B/admin/api/rag/files" 2>/dev/null || true)"
# Caddy РѕС‚РІРµС‡Р°РµС‚ 413 Рё Р·Р°РєСЂС‹РІР°РµС‚ СЃРѕРµРґРёРЅРµРЅРёРµ: curl РјРѕР¶РµС‚ РЅРµ СѓСЃРїРµС‚СЊ РїСЂРѕС‡РёС‚Р°С‚СЊ РѕС‚РІРµС‚, РїРѕСЌС‚РѕРјСѓ В«РЅРµ РїСЂРёРЅСЏС‚РѕВ»
expect_any "Р·Р°РіСЂСѓР·РєР° 25 РњР‘ С‡РµСЂРµР· РєРѕРЅСЃРѕР»СЊ РѕС‚РєР»РѕРЅРµРЅР°" "413|000" \
    "$(status -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/large" "$B/admin/api/rag/files")"
expect_any "РїСѓР±Р»РёС‡РЅС‹Р№ API 3 РњР‘ РѕС‚РєР»РѕРЅС‘РЅ" "413|000" \
    "$(status -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$WORK/three" "$B/api/ai/chat")"

# Р РµР¶РёРј upstream: СЃР»СѓС€Р°РµС‚СЃСЏ С‚РѕР»СЊРєРѕ loopback, РёРЅР°С‡Рµ РїРѕСЂС‚ РґРѕСЃС‚СѓРїРµРЅ РЅР° РІСЃРµС… РёРЅС‚РµСЂС„РµР№СЃР°С…
"$CADDY" adapt --config "$open_run" --adapter caddyfile 2>/dev/null > "$WORK/adapted.json"
listen="$(python3 - "$WORK/adapted.json" <<'PY'
import json, sys
cfg = json.load(open(sys.argv[1], encoding="utf-8"))
server = list(cfg["apps"]["http"]["servers"].values())[0]
print(server["listen"][0])
PY
)"
expect "СЃРјРѕС‚СЂРёС‚ С‚РѕР»СЊРєРѕ РЅР° loopback" "127.0.0.1:$PORT" "$listen"
stop_caddy "$pid"

echo "== РњР°СЂС€СЂСѓС‚С‹: РІРµР±-СЃС‚СЂР°РЅРёС†С‹ Рё СЃС‚Р°С‚РёРєР° СЃ РІРєР»СЋС‡С‘РЅРЅС‹Рј identity"
identity_run="$(render_identity "$WORK/identity.caddy")" || exit 1
pid="$(start_caddy "$identity_run")"; PIDS+=("$pid")
expect "GET / вЂ” 200" "200" "$(status "$B/")"
expect_contains "GET / вЂ” CSP" "default-src 'self'" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / вЂ” X-Frame-Options" 'DENY' "$(header "$B/" X-Frame-Options)"
expect_contains "GET / вЂ” Referrer-Policy" 'strict-origin-when-cross-origin' "$(header "$B/" Referrer-Policy)"
expect "GET /assets/app.js вЂ” 200" "200" "$(status "$B/assets/app.js")"
expect_contains "GET /assets/app.js вЂ” CSP" "script-src 'self'" "$(header "$B/assets/app.js" Content-Security-Policy)"
expect_contains "GET / вЂ” CSP img-src СЂР°Р·СЂРµС€Р°РµС‚ С„РѕС‚Рѕ РўРџРЈ" "img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / вЂ” CSP СЂР°Р·СЂРµС€Р°РµС‚ blob-worker Draco" "worker-src 'self' blob:;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / вЂ” CSP img-src СЂР°Р·СЂРµС€Р°РµС‚ С…РѕСЃС‚ С„РѕСЂРјС‹ Bitrix24" "img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
expect_contains "GET / вЂ” CSP script-src СЂР°Р·СЂРµС€Р°РµС‚ С…РѕСЃС‚ С„РѕСЂРјС‹ Bitrix24" "script-src 'self' https://crm-office.tpu.ru;" "$(header "$B/" Content-Security-Policy)"
stop_caddy "$pid"

echo "== РњР°СЂС€СЂСѓС‚С‹: РІРЅРµС€РЅСЏСЏ СЃРµС‚СЊ (10.0.0.0/8) РЅРµ РІС…РѕРґРёС‚ РІ СЂР°Р·СЂРµС€С‘РЅРЅС‹Рµ"
deny_run="$(render "10.0.0.0/8" "$WORK/deny.caddy")" || exit 1
pid="$(start_caddy "$deny_run")"; PIDS+=("$pid")
expect "GET /console/ вЂ” 404 С‡СѓР¶РѕР№ СЃРµС‚Рё" "404" "$(status "$B/console/")"
expect "GET /admin/api/keys вЂ” 404 С‡СѓР¶РѕР№ СЃРµС‚Рё" "404" "$(status "$B/admin/api/keys")"
expect_contains "GET /mcp вЂ” РїСѓР±Р»РёС‡РЅС‹Р№ РїСѓС‚СЊ РЅРµ Р·Р°С‚СЂРѕРЅСѓС‚" "proxied:8081" "$(body "$B/mcp")"
stop_caddy "$pid"

echo "== РњР°СЂС€СЂСѓС‚С‹: РєРѕРЅСЃРѕР»СЊ Р·Р°РєСЂС‹С‚Р° (CONSOLE_ALLOWED_NETWORKS РїСѓСЃС‚)"
closed_run="$(render "" "$WORK/closed.caddy")" || exit 1
pid="$(start_caddy "$closed_run")"; PIDS+=("$pid")
expect "GET /console/ вЂ” 404 Р·Р°РєСЂС‹С‚РѕР№ РєРѕРЅСЃРѕР»Рё" "404" "$(status "$B/console/")"
expect "GET /admin/api/keys вЂ” 404 Р·Р°РєСЂС‹С‚РѕР№ РєРѕРЅСЃРѕР»Рё" "404" "$(status "$B/admin/api/keys")"
expect_contains "GET /api/ai/chat/stream вЂ” РїСѓР±Р»РёС‡РЅС‹Р№ РїСѓС‚СЊ РЅРµ Р·Р°С‚СЂРѕРЅСѓС‚" "proxied:8082" "$(body "$B/api/ai/chat/stream")"
stop_caddy "$pid"

if [ "$FAILS" -ne 0 ]; then
    echo "smoke-routes: РїСЂРѕРІР°Р»РµРЅРѕ РїСЂРѕРІРµСЂРѕРє вЂ” $FAILS" >&2
    exit 1
fi
echo "smoke-routes: РІСЃРµ РјР°СЂС€СЂСѓС‚С‹ РІ РїРѕСЂСЏРґРєРµ"
