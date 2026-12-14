#!/usr/bin/env bash
# Канал релизов GitHub для стенда ТПУ: выбор версии, загрузка артефактов, проверка SHA256SUMS и манифеста,
# подготовка каталога релиза. Подключается из mytpu-update.sh (source release.sh). Меняет только каталог
# загрузки и каталог релиза; контейнеры и Caddy не трогает.
# Окружение: MYTPU_REPO, MYTPU_CHANNEL, SECRETS_DIR, CACHE_DIR, RELEASES_DIR.

# API-запрос с токеном из файла: токен не попадает в аргументы процесса (curl --config /dev/fd)
github_curl() { # github_curl <url> <файл-назначение>
    local url="$1" out="$2" token_file="$SECRETS_DIR/github_token"
    if [ -s "$token_file" ]; then
        curl -fsS --max-time 120 --config <(printf 'header = "Authorization: Bearer %s"\n' "$(tr -d '\r\n' < "$token_file")") \
            -H 'Accept: application/vnd.github+json' -H 'X-GitHub-Api-Version: 2022-11-28' -o "$out" "$url"
    else
        curl -fsS --max-time 120 -H 'Accept: application/vnd.github+json' -H 'X-GitHub-Api-Version: 2022-11-28' -o "$out" "$url"
    fi
}

# Имя и адрес файлов релиза: строки «имя<TAB>url». Для приватного репозитория нужен API release assets:
# browser_download_url уходит редиректом на хранилище, где заголовок авторизации уже не действует
release_assets() { # release_assets <api.json>
    # tr -d '\r': на Windows python печатает CRLF, и адрес переставал совпадать с файлом контрольных сумм
    python3 - "$1" <<'PY' | tr -d '\r'
import json, sys
release = json.load(open(sys.argv[1], encoding="utf-8"))
for asset in release.get("assets", []):
    url = asset.get("url") or asset.get("browser_download_url", "")
    print("%s\t%s" % (asset["name"], url))
PY
}

json_field() { # json_field <файл> <путь через точку>
    python3 - "$1" "$2" <<'PY' | tr -d '\r'
import json, sys
value = json.load(open(sys.argv[1], encoding="utf-8"))
for part in sys.argv[2].split("."):
    value = value[int(part)] if isinstance(value, list) else value[part]
print(value)
PY
}

verify_digest_ref() { # verify_digest_ref <имя> <ссылка на образ>
    local name="$1" ref="$2"
    case "$ref" in
        *"@sha256:"*) ;;
        *) echo "release: $name — ссылка без digest: $ref" >&2; return 1 ;;
    esac
    printf '%s' "$ref" | grep -Eq '@sha256:[0-9a-f]{64}$' \
        || { echo "release: $name — неверный digest: $ref" >&2; return 1; }
}

# Выбранная версия: последний релиз канала или явный тег из MYTPU_CHANNEL/аргумента
resolve_release_tag() { # resolve_release_tag [тег] → печатает тег, оставляет $CACHE_DIR/api.json
    local want="${1:-${MYTPU_CHANNEL:-latest}}" url
    case "$want" in
        latest|"") url="https://api.github.com/repos/$MYTPU_REPO/releases/latest" ;;
        *) url="https://api.github.com/repos/$MYTPU_REPO/releases/tags/$want" ;;
    esac
    github_curl "$url" "$CACHE_DIR/api.json" || {
        echo "release: GitHub недоступен или релиз не найден ($url) — текущая версия продолжает работать" >&2
        return 1
    }
    json_field "$CACHE_DIR/api.json" tag_name
}

# Загрузка всех файлов релиза в каталог с проверкой SHA256SUMS
download_release() { # download_release <каталог>
    local dir="$1" name url token_file="$SECRETS_DIR/github_token"
    mkdir -p "$dir"
    release_assets "$CACHE_DIR/api.json" > "$dir/.assets" || return 1
    while IFS="$(printf '\t')" read -r name url; do
        [ -n "$name" ] || continue
        # Один и тот же файл качается из API release assets: Accept: application/octet-stream — тело файла
        if [ -s "$token_file" ]; then
            curl -fsSL --max-time 600 \
                --config <(printf 'header = "Authorization: Bearer %s"\n' "$(tr -d '\r\n' < "$token_file")") \
                -H 'Accept: application/octet-stream' -H 'X-GitHub-Api-Version: 2022-11-28' \
                -o "$dir/$name" "$url" || { echo "release: не скачан $name" >&2; return 1; }
        else
            curl -fsSL --max-time 600 -H 'Accept: application/octet-stream' -H 'X-GitHub-Api-Version: 2022-11-28' \
                -o "$dir/$name" "$url" || { echo "release: не скачан $name" >&2; return 1; }
        fi
    done < "$dir/.assets"
    rm -f "$dir/.assets"
    for name in release.json SHA256SUMS compose.yml Caddyfile console.tar.gz 01-databases.sh; do
        [ -s "$dir/$name" ] || { echo "release: в релизе нет файла $name" >&2; return 1; }
    done
    ( cd "$dir" && sha256sum --quiet -c SHA256SUMS ) || {
        echo "release: контрольные суммы не совпали — релиз неполный или подменён" >&2
        return 1
    }
}

# Сверка манифеста: версия совпадает с тегом, у всех образов digest, статика сходится с SHA256SUMS
verify_release_manifest() { # verify_release_manifest <тег> <каталог> → IMG_GATEWAY/IMG_RAG/IMG_ASSISTANT
    local tag="$1" dir="$2" version console_sum
    version="$(json_field "$dir/release.json" version)"
    [ "$version" = "$tag" ] || { echo "release: манифест версии $version не совпадает с тегом $tag" >&2; return 1; }

    IMG_GATEWAY="$(json_field "$dir/release.json" images.gateway)"
    IMG_RAG="$(json_field "$dir/release.json" images.rag)"
    IMG_ASSISTANT="$(json_field "$dir/release.json" images.assistant)"
    IMG_IDENTITY="$(json_field "$dir/release.json" images.identity 2>/dev/null || true)"
    if [ -n "$IMG_IDENTITY" ]; then
        verify_digest_ref identity "$IMG_IDENTITY" || return 1
    fi
    verify_digest_ref gateway "$IMG_GATEWAY" || return 1
    verify_digest_ref rag "$IMG_RAG" || return 1
    verify_digest_ref assistant "$IMG_ASSISTANT" || return 1

    console_sum="$(json_field "$dir/release.json" console.sha256)"
    # Формат SHA256SUMS: «хеш  файл» в Linux и «хеш *файл» в Git Bash — принимаем оба
    local sums_console web_sum sums_web
    sums_console="$(awk '$2 ~ /console\.tar\.gz$/ { print $1 }' "$dir/SHA256SUMS")"
    [ -n "$sums_console" ] || { echo "release: в SHA256SUMS нет console.tar.gz" >&2; return 1; }
    [ "$sums_console" = "$console_sum" ] \
        || { echo "release: хеш статики в манифесте не совпадает с SHA256SUMS" >&2; return 1; }
    web_sum="$(json_field "$dir/release.json" web.sha256 2>/dev/null || true)"
    if [ -n "$web_sum" ]; then
        [ -s "$dir/web.tar.gz" ] || { echo "release: в релизе нет файла web.tar.gz" >&2; return 1; }
        sums_web="$(awk '$2 ~ /web\.tar\.gz$/ { print $1 }' "$dir/SHA256SUMS")"
        [ "$sums_web" = "$web_sum" ] \
            || { echo "release: хеш веба в манифесте не совпадает с SHA256SUMS" >&2; return 1; }
    fi
    export IMG_GATEWAY IMG_RAG IMG_ASSISTANT IMG_IDENTITY
}

# Каталог релиза: compose, шаблон Caddy, init БД и распакованная статика консоли
stage_release() ( # stage_release <тег> <каталог загрузки> → печатает путь каталога релиза
    local tag="$1" src="$2" dst="$RELEASES_DIR/$1" staged
    if [ -d "$dst" ]; then
        cmp -s "$src/SHA256SUMS" "$dst/SHA256SUMS" \
            || { echo "release: файлы опубликованной версии $tag изменились" >&2; return 1; }
        printf '%s\n' "$dst"
        return 0
    fi
    staged="$(mktemp -d "$RELEASES_DIR/.staged.XXXXXX")" || return 1
    trap 'rm -rf "$staged"' EXIT
    mkdir -p "$staged/postgres/init" "$staged/console" || return 1
    cp "$src"/{compose.yml,Caddyfile,release.json,SHA256SUMS} "$staged/" || return 1
    cp "$src/01-databases.sh" "$staged/postgres/init/01-databases.sh" || return 1
    tar -xzf "$src/console.tar.gz" -C "$staged/console" || { echo "release: не распаковалась статика консоли" >&2; return 1; }
    [ -s "$staged/console/index.html" ] || { echo "release: в архиве статики нет index.html" >&2; return 1; }
    grep -q 'base href="/console/"' "$staged/console/index.html" \
        || { echo "release: сборка консоли без baseHref /console/ — проверьте angular.json и CI" >&2; return 1; }
    if [ -s "$src/web.tar.gz" ]; then
        mkdir -p "$staged/web" || return 1
        tar -xzf "$src/web.tar.gz" -C "$staged/web" || { echo "release: не распаковалась статика веба" >&2; return 1; }
        [ -s "$staged/web/index.html" ] || { echo "release: в архиве веба нет index.html" >&2; return 1; }
    fi
    # Статику читает пользователь caddy (не root)
    chmod -R a+rX "$staged" || return 1
    mv "$staged" "$dst" || return 1
    printf '%s\n' "$dst"
)
