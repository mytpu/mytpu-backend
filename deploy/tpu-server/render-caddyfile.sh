#!/usr/bin/env bash
# Готовит конфиг Caddy для стенда ТПУ из шаблона deploy/tpu-server/Caddyfile и параметров сервера.
#   bash render-caddyfile.sh /etc/mytpu/server.env deploy/tpu-server/Caddyfile > /tmp/mytpu.caddy
# Печатает готовый конфиг в stdout; ошибки — в stderr и код 2 (вызывающий не ставит такой файл).
# Незаполненный CONSOLE_ALLOWED_NETWORKS закрывает консоль (безопасное начальное состояние), а не открывает её.
set -euo pipefail

ENV_FILE="${1:?первый аргумент — файл параметров сервера (server.env)}"
TEMPLATE="${2:?второй аргумент — шаблон Caddyfile}"

die() { echo "render-caddyfile: $*" >&2; exit 2; }

[ -r "$ENV_FILE" ] || die "нет файла параметров $ENV_FILE"
[ -r "$TEMPLATE" ] || die "нет шаблона $TEMPLATE"

set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a

HOST="${MYTPU_HOST:?MYTPU_HOST не задан в $ENV_FILE}"
console_root="${MYTPU_CONSOLE_ROOT:-/var/lib/mytpu/console}"
tls_mode="${MYTPU_TLS:-upstream}"

case "$tls_mode" in
    # HTTPS завершается на входном прокси ТПУ: Caddy слушает только loopback. Клиентский адрес приходит
    # в X-Forwarded-For от прокси (иначе лимиты и страна ключа считаются по адресу прокси)
    upstream)
        listen="${MYTPU_LISTEN:-127.0.0.1:8443}"
        [[ "$listen" =~ ^127\.0\.0\.1:[0-9]+$ ]] || die "MYTPU_LISTEN должен быть 127.0.0.1:<порт>"
        site="http://:${listen##*:}"
        tls_line=""
        # Явный bind: без него Caddy слушает все интерфейсы, хотя в адресе указан loopback
        site_options=$'\tbind 127.0.0.1'
        xff_line=$'\t\t\theader_up X-Forwarded-For {http.request.header.X-Forwarded-For}'
        ;;
    # Сертификат ТПУ: файлы кладёт администратор (пути — MYTPU_TLS_CERT и MYTPU_TLS_KEY)
    caddy-cert)
        cert="${MYTPU_TLS_CERT:?MYTPU_TLS_CERT не задан (режим caddy-cert)}"
        key="${MYTPU_TLS_KEY:?MYTPU_TLS_KEY не задан (режим caddy-cert)}"
        [ -r "$cert" ] || die "нет файла сертификата $cert"
        [ -r "$key" ] || die "нет файла ключа $key"
        site="https://$HOST"
        tls_line=$'\ttls '"$cert $key"
        site_options=""
        # Клиент подключается напрямую: адрес берётся из соединения, подставленный заголовок не проходит
        xff_line=$'\t\t\theader_up X-Forwarded-For {remote_host}'
        ;;
    # Домен резолвится в этот сервер и открыты 80/443 — Caddy сам берёт сертификат Let's Encrypt
    letsencrypt)
        site="$HOST"
        tls_line=""
        site_options=""
        xff_line=$'\t\t\theader_up X-Forwarded-For {remote_host}'
        ;;
    *)
        die "MYTPU_TLS=$tls_mode — ожидается upstream, caddy-cert или letsencrypt"
        ;;
esac

gateway_tls="${3:-false}"
identity_enabled="${4:-false}"
gateway_upstream="127.0.0.1:8081"
gateway_transport=""
identity_section=""
if [ "$gateway_tls" = true ]; then
    ca_file="${5:-/var/lib/mytpu/gateway-ca}/ca.pem"
    [[ "$ca_file" =~ ^/[A-Za-z0-9_./-]+$ && -r "$ca_file" ]] || die "недоступен CA для внутренних HTTPS-соединений"
    gateway_upstream="https://127.0.0.1:8081"
    gateway_transport=$(cat <<EOF
            transport http {
                tls_server_name gateway-core
                tls_trust_pool file "$ca_file"
            }
EOF
)
fi
if [ "$identity_enabled" = true ]; then
    [ "$gateway_tls" = true ] || die "identity требует TLS шлюза"
    web_root="${6:-}"
    [[ "$web_root" =~ ^/[A-Za-z0-9_./-]+$ && -r "$web_root/index.html" ]] || die "для identity нужна сборка веб-клиента"
    identity_section=$(cat <<EOF
    # Вход клиентов. Служебная проверка сессии и мок не публикуются.
    @identity_public path /api/auth/start /api/auth/callback /api/auth/me /api/auth/logout /api/auth/mobile/start /api/auth/mobile/exchange /api/auth/mobile/logout
    handle @identity_public {
        header {
            Referrer-Policy no-referrer
            Cache-Control no-store
        }
        request_body {
            max_size 4KB
        }
        reverse_proxy https://127.0.0.1:8084 {
            transport http {
                tls_server_name identity
                tls_trust_pool file "$ca_file"
            }
        }
    }

    @web_pages path / /assistant /schedule /academics /map /services /profile /auth/return
    handle @web_pages {
        root * "$web_root"
        rewrite * /index.html
        header Content-Security-Policy "default-src 'self'; script-src 'self' 'wasm-unsafe-eval' 'unsafe-eval' https://crm-office.tpu.ru; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com https://crm-office.tpu.ru; font-src 'self' https://fonts.gstatic.com data: https://crm-office.tpu.ru; img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru; connect-src 'self' https://crm-office.tpu.ru; frame-src https://crm-office.tpu.ru; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'; form-action 'self' https://crm-office.tpu.ru; object-src 'none'"
        header Cache-Control "no-cache"
        file_server
    }

    @web_files path /assets/* /models/* /draco/* /favicon.svg /.well-known/assetlinks.json
    handle @web_files {
        root * "$web_root"
        header Content-Security-Policy "default-src 'self'; script-src 'self' 'wasm-unsafe-eval' 'unsafe-eval' https://crm-office.tpu.ru; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com https://crm-office.tpu.ru; font-src 'self' https://fonts.gstatic.com data: https://crm-office.tpu.ru; img-src 'self' data: blob: https://staff.tpu.ru https://crm-office.tpu.ru; connect-src 'self' https://crm-office.tpu.ru; frame-src https://crm-office.tpu.ru; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'; form-action 'self' https://crm-office.tpu.ru; object-src 'none'"
        @web_assets path /assets/*
        header @web_assets Cache-Control "public, max-age=31536000, immutable"
        @web_static path /models/* /draco/* /favicon.svg
        header @web_static Cache-Control "public, max-age=86400"
        file_server
    }
EOF
)
fi

# Сети, которым открыта консоль. Пусто — консоль и её API закрыты ответом 404.
networks="${CONSOLE_ALLOWED_NETWORKS:-}"
if [ -n "$networks" ]; then
    for net in $networks; do
        case "$net" in
            *[!0-9A-Fa-f:./]*) die "CONSOLE_ALLOWED_NETWORKS: '$net' — не адрес и не сеть (CIDR)" ;;
        esac
    done
    console_section=$(cat <<EOF
	# Консоль: только сети администраторов ТПУ; ключ и роли проверяет шлюз на порту консоли
	@console_closed {
		path /console /console/* /admin/api /admin/api/*
		not remote_ip $networks
	}
	handle @console_closed {
		respond 404
	}

	# Без завершающего слеша Angular берёт неверный baseHref (/console/). Звёздочка — matcher «любой»:
	# без неё Caddy принимает первый аргумент redir за matcher и редирект не срабатывает
	handle /console {
		redir * /console/ 308
	}

	handle /console/* {
		root * "$console_root"
		uri strip_prefix /console
		header Content-Security-Policy "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'"
		try_files {path} /index.html
		file_server
		header ?Cache-Control "private, no-cache"
		@immutable path_regexp (?i)-[a-z0-9]{6,}\.(?:js|css|woff2?|ttf|svg|png|ico)\$
		header @immutable Cache-Control "private, max-age=31536000, immutable"
	}

	# API консоли — на порт консоли шлюза. Заголовки клиента о его адресе туда не передаются:
	# на порту консоли шлюз смотрит только адрес соединения. Лимит тела — по загрузке файла в rag (20 МБ)
	handle /admin/api/* {
		request_body {
			max_size 24MB
		}
		reverse_proxy 127.0.0.1:18090 {
			header_up -X-Forwarded-For
			header_up -X-Real-IP
		}
	}
EOF
)
else
    console_section=$(cat <<'EOF'
	# Консоль закрыта: CONSOLE_ALLOWED_NETWORKS не задан. Безопасное начальное состояние —
	# открывать только по инструкции deploy/tpu-server/README.md после согласования сетей
	@console_off path /console /console/*
	handle @console_off {
		respond 404
	}
	handle /admin/api/* {
		respond 404
	}
EOF
)
fi

section_file="$(mktemp)"
identity_file="$(mktemp)"
trap 'rm -f "$section_file" "$identity_file"' EXIT
printf '%s\n' "$console_section" > "$section_file"
printf '%s\n' "$identity_section" > "$identity_file"

out="$(awk -v site="$site" -v tls_line="$tls_line" -v root="$console_root" -v section="$section_file" \
    -v site_options="$site_options" -v xff_line="$xff_line" \
    -v gateway_upstream="$gateway_upstream" -v gateway_transport="$gateway_transport" -v identity="$identity_file" '
    /^[[:space:]]*# MYTPU_IDENTITY_SECTION$/ { while ((getline line < identity) > 0) print line; close(identity); next }
    /^[[:space:]]*# MYTPU_GATEWAY_TRANSPORT$/ { if (gateway_transport != "") print gateway_transport; next }
    /^\{\{CONSOLE_SECTION\}\}/ { while ((getline line < section) > 0) print line; close(section); next }
    /^\{\{TLS_LINE\}\}/       { if (tls_line != "") print tls_line; next }
    /^\{\{SITE_OPTIONS\}\}/   { if (site_options != "") print site_options; next }
    /^\{\{XFF_LINE\}\}/       { if (xff_line != "") print xff_line; next }
    {
        sub(/reverse_proxy 127\.0\.0\.1:8081 \{/, "reverse_proxy " gateway_upstream " {")
        gsub(/\{\{SITE_ADDRESS\}\}/, site)
        gsub(/\{\{CONSOLE_ROOT\}\}/, root)
        print
    }
' "$TEMPLATE")" || die "не удалось разобрать шаблон $TEMPLATE"

# Незаполненная подстановка означает шаблон новее установленного скрипта: такой файл не ставим
if printf '%s\n' "$out" | grep -q '{{'; then
    die "в шаблоне осталась незаполненная подстановка: $(printf '%s\n' "$out" | grep -m1 '{{')"
fi

# Простая проверка структуры до caddy validate (её делает вызывающий на сервере и CI)
open="$(printf '%s\n' "$out" | tr -cd '{' | wc -c)"
close="$(printf '%s\n' "$out" | tr -cd '}' | wc -c)"
[ "$open" -eq "$close" ] || die "не совпадает число скобок: { = $open, } = $close"

printf '%s\n' "$out"
