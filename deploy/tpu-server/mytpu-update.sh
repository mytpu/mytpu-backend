#!/usr/bin/env bash
# Обновление стенда «Мой ТПУ» на сервере ТПУ. Сервер только скачивает готовое (исходящий HTTPS):
# релиз GitHub (манифест, compose, конфиг маршрутов, статика консоли) и образы из GHCR по digest.
# Ставится install.sh в /usr/local/bin; запускается таймером systemd и вручную:
#   systemctl start mytpu-update.service      # обновить до выбранного канала
#   mytpu-update.sh --check                   # что в канале и что активно, без изменений
#   mytpu-update.sh --tag v20261125-742d583 # конкретная версия
#   mytpu-update.sh --rollback                # вернуть предыдущий активный комплект
#   mytpu-update.sh --config                  # обновить только конфиг маршрутов Caddy
#   mytpu-update.sh --apply-settings          # применить TLS/Identity на активном теге с откатом
# Один запуск = один комплект версий: загрузка → проверки → переключение → проверка маршрутов.
# Ошибка на любом шаге возвращает предыдущий комплект: образы, статику и конфигурацию маршрутов.
set -euo pipefail

CONFIG_DIR="${MYTPU_CONFIG_DIR:-/etc/mytpu}"
SERVER_ENV="$CONFIG_DIR/server.env"
SECRETS_DIR="$CONFIG_DIR/secrets"
LIB_DIR="${MYTPU_LIB_DIR:-/usr/local/lib/mytpu}"
DATA_DIR="${MYTPU_DATA_DIR:-/var/lib/mytpu}"
STATE_DIR="$DATA_DIR/state"
RELEASES_DIR="$DATA_DIR/releases"
CONSOLE_DIR="${MYTPU_CONSOLE_ROOT:-$DATA_DIR/console}"
WEB_DIR="${MYTPU_WEB_ROOT:-$DATA_DIR/web}"
CACHE_DIR="${MYTPU_CACHE_DIR:-/var/cache/mytpu}"
CADDY_FILE="${MYTPU_CADDY_FILE:-/etc/caddy/mytpu.caddy}"
MAIN_CADDY="${MYTPU_MAIN_CADDYFILE:-/etc/caddy/Caddyfile}"
LOCK_FILE="${MYTPU_LOCK_FILE:-/run/lock/mytpu-update.lock}"
CADDY_RELOAD="${MYTPU_CADDY_RELOAD:-systemctl reload caddy}"
KEEP_RELEASES=3
BACKUP_SCRIPT="${MYTPU_BACKUP_SCRIPT:-/usr/local/bin/mytpu-backup.sh}"
BACKUP_LOCK="${MYTPU_BACKUP_LOCK:-/run/lock/mytpu-backup.lock}"
MONITOR_DIR="${MYTPU_MONITOR_DIR:-/var/lib/mytpu-monitor}"
PENDING="$STATE_DIR/deployment-pending"
RECOVERY="$STATE_DIR/recovery-required"
PENDING_OWNED=0
CD_MAINTENANCE=0

# Активный compose и его параметры — по постоянным путям: команды администратора не зависят от версии
COMPOSE_FILE="$STATE_DIR/compose.yml"
ACTIVE_ENV="$STATE_DIR/compose.env"
COMPOSE_ENV="$ACTIVE_ENV"
RENDERED=""
CHECK_MAIN=""
CADDY_CHANGED=0
CADDY_EXISTED=0
ATTEMPT=""

MODE=update
ARG_TAG=""
SWITCHED=0
PREV_TAG=""
PREV_DIR=""
LOGGED_IN=0

# shellcheck source=/dev/null
. "$LIB_DIR/checks.sh"
# shellcheck source=/dev/null
. "$LIB_DIR/release.sh"

die() { log "ОШИБКА: $*"; exit 1; }

usage() {
    sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'
}

# Состояние: активная версия, прошлая версия и compose активного релиза — обычными файлами, без символических ссылок
active_tag() {
    if [ -f "$STATE_DIR/current-version" ]; then
        tr -d '\r\n' < "$STATE_DIR/current-version"
    fi
    return 0
}

assistant_auth_configured() {
    grep -q '[^[:space:]]' "$SECRETS_DIR/assistant_client_key" 2>/dev/null \
        || [[ "$1" == https://* && "$2" == true && "$3" == https://identity:8084 ]]
}

compose_auth_configured() {
    assistant_auth_configured "$(deploy_value DEPLOY_ASSISTANT_SESSION_ORIGIN)" \
        "$(deploy_value DEPLOY_IDENTITY)" "$(deploy_value DEPLOY_ASSISTANT_IDENTITY_URL)"
}

compose_up() {
    local services=(postgres rag gateway assistant)
    if deploy_enabled DEPLOY_IDENTITY; then
        [ -n "$(deploy_value IDENTITY_IMAGE)" ] \
            || die "DEPLOY_IDENTITY включён, но IDENTITY_IMAGE не задан: обновите комплект релиза"
        services+=(identity)
    elif [ -n "$(deploy_value IDENTITY_IMAGE)" ]; then
        compose --profile identity stop identity || return 1
    fi
    compose up -d --remove-orphans "$@" "${services[@]}"
}

# Ссылки на образы релиза кладутся в один файл вместе с параметрами сервера: одна --env-file на все команды
write_compose_env() { # write_compose_env <каталог релиза>
    local rel="$1" tmp="$COMPOSE_ENV.tmp"
    local tls=false identity=false gateway_url=http://gateway-core:8080 identity_url="" trust_options=""
    local ca_dir="$DATA_DIR/gateway-ca" web_root="${MYTPU_WEB_ROOT:-$DATA_DIR/web}" chat_origin=""
    if [ "${2:-}" != legacy ] && [ "${MYTPU_IDENTITY_ENABLED:-false}" = true ] \
        && [ -z "${IMG_IDENTITY:-}" ]; then
        die "MYTPU_IDENTITY_ENABLED=true, но в релизе нет образа identity (IDENTITY_IMAGE): обновите комплект релиза"
    fi
    if [ -n "${IMG_IDENTITY:-}" ] && [ "${2:-}" != legacy ]; then
        tls="${MYTPU_GATEWAY_TLS_ENABLED:-false}"
        identity="${MYTPU_IDENTITY_ENABLED:-false}"
        [[ "$tls" =~ ^(true|false)$ && "$identity" =~ ^(true|false)$ ]] || die "флаги TLS и identity принимают true или false"
        if [ "$tls" = true ]; then
            local file
            for file in "$CONFIG_DIR/gateway-tls/fullchain.pem" "$CONFIG_DIR/gateway-tls/privkey.pem" \
                "$ca_dir/ca.pem" "$ca_dir/truststore.jks"; do
                [ -s "$file" ] || die "нет файла для TLS: $file"
            done
            gateway_url=https://gateway-core:8080
            trust_options="-Djavax.net.ssl.trustStore=/run/gateway-ca/truststore.jks -Djavax.net.ssl.trustStorePassword=changeit"
        fi
        if [ "$identity" = true ]; then
            [ "$tls" = true ] || die "identity требует TLS шлюза"
            [ -s "$web_root/index.html" ] || die "для веб-входа нужна готовая сборка в $web_root"
            [ -n "${TPU_OAUTH_CLIENT_ID:-}" ] && [ -n "${IDENTITY_APPLICATION_ID:-}" ] \
                && [ -n "${IDENTITY_MOBILE_RETURN:-}" ] || die "не заполнены параметры приложения identity"
            for file in identity-tls/fullchain.pem identity-tls/privkey.pem secrets/tpu_oauth_client_secret; do
                [ -s "$CONFIG_DIR/$file" ] || die "нет файла для identity: $CONFIG_DIR/$file"
            done
        fi
        case "${MYTPU_CHAT_SESSION_ENABLED:-false}" in
            true)
                [ "$identity" = true ] || die "сессии чата требуют identity"
                identity_url=https://identity:8084
                chat_origin="https://$MYTPU_HOST" ;;
            false) ;;
            *) die "MYTPU_CHAT_SESSION_ENABLED принимает true или false" ;;
        esac
    fi
    if ! assistant_auth_configured "$chat_origin" "$identity" "$identity_url"; then
        die "для публичного чата нужен непустой assistant_client_key или сессии identity"
    fi
    {
        echo "# Сгенерировано mytpu-update.sh $(date -u +%FT%TZ) для релиза $(basename "$rel"). Правки перезаписываются."
        cat "$SERVER_ENV"
        printf 'GATEWAY_IMAGE=%s\nRAG_IMAGE=%s\nASSISTANT_IMAGE=%s\nIDENTITY_IMAGE=%s\n' \
            "$IMG_GATEWAY" "$IMG_RAG" "$IMG_ASSISTANT" "${IMG_IDENTITY:-}"
        printf 'DEPLOY_GATEWAY_TLS=%s\nDEPLOY_IDENTITY=%s\nDEPLOY_CA_DIR="%s"\nDEPLOY_WEB_ROOT="%s"\n' \
            "$tls" "$identity" "$ca_dir" "$web_root"
        printf 'DEPLOY_ASSISTANT_GATEWAY_URL=%s\nDEPLOY_ASSISTANT_IDENTITY_URL=%s\nDEPLOY_ASSISTANT_SESSION_ORIGIN=%s\n' \
            "$gateway_url" "$identity_url" "$chat_origin"
        printf 'DEPLOY_TRUSTSTORE_OPTIONS="%s"\n' "$trust_options"
    } > "$tmp"
    chmod 600 "$tmp"
    mv -f "$tmp" "$COMPOSE_ENV"
}

# Активный compose — по постоянному пути: администратору не нужен номер версии в команде
install_compose() { install -m 0644 "$1/compose.yml" "$STATE_DIR/compose.yml"; }

# Инициализация БД нужна только на пустом томе; обновляется вместе с релизом
install_postgres_init() { install -m 0644 "$1/postgres/init/01-databases.sh" "$CONFIG_DIR/postgres-init/01-databases.sh"; }

# Статика консоли переключается вместе с образами: каталог заменяется целиком, старый остаётся для отката
switch_static() { # switch_static <каталог релиза>
    local rel="$1" new="$DATA_DIR/.console.new" old="$DATA_DIR/.console.old"
    rm -rf "$new" "$old" || return 1
    cp -a "$rel/console" "$new" || return 1
    if [ -d "$CONSOLE_DIR" ]; then mv -T "$CONSOLE_DIR" "$old" || return 1; fi
    if ! mv -T "$new" "$CONSOLE_DIR"; then
        [ ! -d "$old" ] || mv -T "$old" "$CONSOLE_DIR" || log "ОТКАТ: не вернулся каталог консоли"
        return 1
    fi
    rm -rf "$old" || return 1
    # Статику читает пользователь caddy, а не root
    chmod -R a+rX "$CONSOLE_DIR"
}

switch_web() { # switch_web <каталог релиза>
    local rel="$1" new="$DATA_DIR/.web.new" old="$DATA_DIR/.web.old"
    [ -s "$rel/web/index.html" ] || return 0
    rm -rf "$new" "$old" || return 1
    cp -a "$rel/web" "$new" || return 1
    if [ -d "$WEB_DIR" ]; then mv -T "$WEB_DIR" "$old" || return 1; fi
    if ! mv -T "$new" "$WEB_DIR"; then
        [ ! -d "$old" ] || mv -T "$old" "$WEB_DIR" || log "ОТКАТ: не вернулся каталог веба"
        return 1
    fi
    rm -rf "$old" || return 1
    chmod -R a+rX "$WEB_DIR"
}

pull_images() {
    local token_file="$SECRETS_DIR/github_token" ref
    if [ -s "$token_file" ] && [ -n "${GHCR_USER:-}" ]; then
        # Пароль читает docker из stdin: в аргументах и истории процесса его нет
        tr -d '\r\n' < "$token_file" | docker login "${GHCR_REGISTRY:-ghcr.io}" -u "$GHCR_USER" --password-stdin >/dev/null || return 1
        LOGGED_IN=1
    fi
    for ref in "$IMG_GATEWAY" "$IMG_RAG" "$IMG_ASSISTANT" "${IMG_IDENTITY:-}"; do
        [ -n "$ref" ] || continue
        log "загрузка образа $ref"
        docker pull "$ref" >/dev/null || return 1
    done
}

prepare_caddyfile() {
    local template="$1" validation
    local import_pattern='^[[:space:]]*import[[:space:]]+mytpu\.caddy([[:space:]]+#.*|[[:space:]]*)$'
    grep -Eq "$import_pattern" "$MAIN_CADDY" || die "в $MAIN_CADDY нет импорта mytpu.caddy — запустите install.sh"
    # Соседний файл сохраняет базовый путь остальных относительных импортов.
    RENDERED="$(mktemp "$(dirname "$MAIN_CADDY")/.mytpu-site.XXXXXX")"
    CHECK_MAIN="$(mktemp "$(dirname "$MAIN_CADDY")/.mytpu-main.XXXXXX")"
    bash "$LIB_DIR/render-caddyfile.sh" "$SERVER_ENV" "$template" \
        "$(deploy_value DEPLOY_GATEWAY_TLS)" "$(deploy_value DEPLOY_IDENTITY)" \
        "$(deploy_value DEPLOY_CA_DIR)" "$(deploy_value DEPLOY_WEB_ROOT)" > "$RENDERED" \
        || die "не удалось собрать конфиг маршрутов из шаблона"
    sed -E "s/$import_pattern/import $(basename "$RENDERED")/" "$MAIN_CADDY" > "$CHECK_MAIN"
    if ! validation="$(caddy validate --config "$CHECK_MAIN" --adapter caddyfile 2>&1)"; then
        die "Caddy не принял итоговый конфиг: $validation"
    fi
}

install_caddyfile() {
    if [ -f "$CADDY_FILE" ] && cmp -s "$RENDERED" "$CADDY_FILE"; then
        log "конфиг маршрутов не изменился"
        return 0
    fi
    if [ -f "$CADDY_FILE" ]; then
        cp -p "$CADDY_FILE" "$ATTEMPT/caddyfile.previous"
        CADDY_EXISTED=1
    fi
    CADDY_CHANGED=1
    install -m 0644 "$RENDERED" "$CADDY_FILE"
    $CADDY_RELOAD || die "Caddy не перечитал конфиг"
    log "конфиг маршрутов обновлён, Caddy перечитан"
}

restore_caddyfile() {
    [ "$CADDY_CHANGED" = 1 ] || return 0
    if [ "$CADDY_EXISTED" = 1 ]; then
        install -m 0644 "$ATTEMPT/caddyfile.previous" "$CADDY_FILE" || return 1
    else
        rm -f "$CADDY_FILE" || return 1
    fi
    $CADDY_RELOAD || { log "ОТКАТ: Caddy не перечитал прежний конфиг"; return 1; }
}

wait_healthy() { # wait_healthy <сервис> <функция проверки> <попыток>
    local name="$1" check="$2" tries="$3"
    log "ожидание готовности $name (до $((tries * 2)) с)"
    wait_until "$tries" 2 "$check" || die "$name не стал healthy за $((tries * 2)) с"
    log "$name готов"
}

save_active_state() {
    local file
    mkdir "$ATTEMPT/active"
    for file in compose.yml compose.env current-version previous previous.env; do
        if [ -f "$STATE_DIR/$file" ]; then cp -p "$STATE_DIR/$file" "$ATTEMPT/active/$file"; fi
    done
}

restore_active_state() {
    local file
    for file in compose.yml compose.env current-version previous previous.env; do
        if [ -f "$ATTEMPT/active/$file" ]; then
            cp -p "$ATTEMPT/active/$file" "$STATE_DIR/$file" || return 1
        else
            rm -f "$STATE_DIR/$file" || return 1
        fi
    done
}

check_restored_routes() {
    # Не исполняем compose.env как shell: читаем только параметры прежнего маршрута.
    local value
    value="$(deploy_value MYTPU_HOST)"; local MYTPU_HOST="${value:-$MYTPU_HOST}"
    value="$(deploy_value MYTPU_TLS)"; local MYTPU_TLS="${value:-upstream}"
    value="$(deploy_value MYTPU_LISTEN)"; local MYTPU_LISTEN="${value:-127.0.0.1:8443}"
    local CONSOLE_ALLOWED_NETWORKS; CONSOLE_ALLOWED_NETWORKS="$(deploy_value CONSOLE_ALLOWED_NETWORKS)"
    check_routes
}

rollback() {
    [ "$SWITCHED" = 1 ] || return 0
    log "ОТКАТ: возвращаю ${PREV_TAG:-предыдущий комплект}"
    if [ -n "$PREV_DIR" ] && [ -d "$PREV_DIR" ] && [ -f "$PREV_DIR/compose.yml" ]; then
        if ! ( COMPOSE_ENV="$ATTEMPT/active/compose.env"; compose_auth_configured ); then
            compose stop assistant || log "ОТКАТ: не удалось остановить ассистент"
            log "ОТКАТ: предыдущий комплект без авторизации чата — нужен администратор"
            return 1
        fi
        restore_active_state || return 1
        COMPOSE_FILE="$STATE_DIR/compose.yml"
        if [ "$MODE" != settings ]; then
            install_postgres_init "$PREV_DIR" || return 1
            switch_static "$PREV_DIR" || return 1
            switch_web "$PREV_DIR" || return 1
        fi
        COMPOSE_ENV="$ACTIVE_ENV"
        if compose_up --no-build --pull never; then
            wait_until 30 2 postgres_health && wait_until 90 2 rag_health \
                && wait_until 45 2 gateway_health && wait_until 45 2 assistant_health \
                && wait_until 45 2 identity_health && check_restored_routes \
                && log "ОТКАТ: ${PREV_TAG} поднят" \
                || { log "ОТКАТ: ${PREV_TAG} запущен, но здоровье не подтверждено"; return 1; }
        else
            log "ОТКАТ: не удалось поднять ${PREV_TAG}"
            return 1
        fi
    elif [ -z "$PREV_TAG" ]; then
        local services=(postgres rag gateway assistant)
        if deploy_enabled DEPLOY_IDENTITY; then services+=(identity); fi
        compose stop "${services[@]}" || { log "ОТКАТ: не удалось остановить первый релиз"; return 1; }
        restore_active_state || return 1
    else
        log "ОТКАТ: каталог предыдущего комплекта недоступен"
        return 1
    fi
}

write_marker() { # атомарная запись, никто не выставляет маркеры вне блокировки обновлятора
    local dst="$1" tmp; shift
    tmp="$(mktemp "$STATE_DIR/.marker.XXXXXX")" || return 1
    if ! printf '%s\n' "time=$(date -u +%FT%TZ)" "$@" > "$tmp" || ! mv -fT "$tmp" "$dst"; then
        rm -f "$tmp"
        return 1
    fi
}

clear_pending() {
    [ "$PENDING_OWNED" = 1 ] || return 0
    rm -f "$PENDING" || return 1
    PENDING_OWNED=0
}

cd_maintenance_start() {
    local now tmp
    now="$(date +%s)"
    [ -d "$MONITOR_DIR" ] || install -d -m 0700 "$MONITOR_DIR" || die "Maintenance: нет каталога"
    tmp="$(mktemp "$MONITOR_DIR/.maintenance-cd.XXXXXX")" || die "Maintenance: нет временного файла"
    if ! printf '{"start":%s,"until":%s}\n' "$now" "$((now + 3600))" > "$tmp" \
        || ! mv -fT "$tmp" "$MONITOR_DIR/maintenance-cd.json"; then
        rm -f "$tmp"
        die "Maintenance: не удалось включить"
    fi
    CD_MAINTENANCE=1
    log "MAINTENANCE: automatic CD mode enabled"
}

cd_maintenance_stop() {
    [ "$CD_MAINTENANCE" = 1 ] || return 0
    if rm -f "$MONITOR_DIR/maintenance-cd.json"; then
        log "MAINTENANCE: automatic CD mode disabled"
    else
        log "MAINTENANCE: cleanup failed; expiration remains active"
    fi
}

pre_deploy_backup() {
    [ -n "$PREV_TAG" ] || return 0
    # Скрипт бэкапа держит этот же lock сам; брать его до вызова нельзя.
    log "PRE-DEPLOY: резервное копирование PostgreSQL"
    [ -x "$BACKUP_SCRIPT" ] || die "PRE-DEPLOY: нет исполняемого скрипта бэкапа $BACKUP_SCRIPT"
    timeout --kill-after=10s 300s "$BACKUP_SCRIPT" || die "PRE-DEPLOY: ошибка бэкапа — переключение отменено"
    exec 8>>"$BACKUP_LOCK" || die "PRE-DEPLOY: недоступна блокировка бэкапа"
    flock -w 120 8 || die "PRE-DEPLOY: резервирование занято — переключение отменено"
    log "PRE-DEPLOY: бэкап выполнен, блокировка получена"
}

begin_switch() {
    if [ -n "$PREV_TAG" ]; then
        [ -n "$PREV_DIR" ] && [ -s "$COMPOSE_FILE" ] && [ -s "$ACTIVE_ENV" ] \
            && [ -s "$STATE_DIR/compose.yml" ] || die "неполный активный комплект — автоматический откат невозможен"
    fi
    save_active_state
    pre_deploy_backup
    write_marker "$PENDING" "previous=$PREV_TAG" "target=$1" "mode=$MODE" "attempt=$ATTEMPT" \
        || die "CD: невозможно создать маркер переключения"
    PENDING_OWNED=1
    cd_maintenance_start
    SWITCHED=1
}

finish_switch() {
    clear_pending || die "CD: невозможно очистить маркер переключения"
    SWITCHED=0
}

on_exit() {
    local rc=$? failed=0
    trap - EXIT
    trap '' TERM INT
    set +e
    if [ "$rc" -ne 0 ]; then
        ( restore_caddyfile ) || failed=1
        ( rollback ) || failed=1
        # Возможно безопасно повторить после подтверждённого восстановления, но не после неполного.
        if [ "$failed" = 0 ]; then clear_pending || failed=1; fi
        if [ "$failed" = 1 ]; then
            log "CRITICAL: автоматическое восстановление не подтверждено; диагностика: $ATTEMPT"
            write_marker "$RECOVERY" "release=$PREV_TAG" "attempt=$ATTEMPT" \
                || log "CRITICAL: не удалось записать аварийный маркер"
        fi
    fi
    cd_maintenance_stop
    if [ "$failed" = 0 ]; then
        [ -z "$RENDERED" ] || rm -f "$RENDERED"
        [ -z "$CHECK_MAIN" ] || rm -f "$CHECK_MAIN"
        [ -z "$ATTEMPT" ] || rm -rf "$ATTEMPT"
    fi
    if [ "$LOGGED_IN" = 1 ]; then docker logout "${GHCR_REGISTRY:-ghcr.io}" >/dev/null 2>&1 || true; fi
    exit "$rc"
}
trap on_exit EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

prune_releases() {
    local old active prev
    active="$(active_tag)"
    prev="$(cat "$STATE_DIR/previous" 2>/dev/null || true)"
    # Активный и предыдущий комплекты не удаляются: иначе ручной откат некуда делать
    # shellcheck disable=SC2012
    ls -1dt "$RELEASES_DIR"/*/ 2>/dev/null | tail -n +$((KEEP_RELEASES + 1)) | while read -r old; do
        case "$(basename "$old")" in
            "$active"|"$prev") continue ;;
        esac
        log "удаляю старый релиз $(basename "$old")"
        rm -rf "$old"
    done
    docker image prune -f >/dev/null 2>&1 || true
}

remember_previous() {
    # Только для восстановления при сбое: файл previous здесь не трогаем, иначе неудачная попытка
    # отката потеряет указатель на настоящий предыдущий комплект
    PREV_TAG="$(active_tag)"
    PREV_DIR=""
    if [ -n "$PREV_TAG" ] && [ -d "$RELEASES_DIR/$PREV_TAG" ]; then PREV_DIR="$RELEASES_DIR/$PREV_TAG"; fi
}

write_previous() {
    if [ -n "$PREV_TAG" ]; then
        printf '%s\n' "$PREV_TAG" > "$STATE_DIR/previous"
        if [ -f "$ATTEMPT/active/compose.env" ]; then
            install -m 0600 "$ATTEMPT/active/compose.env" "$STATE_DIR/previous.env"
        else
            rm -f "$STATE_DIR/previous.env"
        fi
    fi
}

apply_release() { # apply_release <тег>
    local tag="$1" dir="$CACHE_DIR/$1" rel
    # Тег приходит из сети: он же становится именем каталога, поэтому формат проверяется
    [[ "$tag" =~ ^v[0-9]{8}-[0-9a-f]{7}$ ]] \
        || die "неожиданный тег релиза: '$tag' (ожидается v<ГГГГММДД>-<sha>)"
    rm -rf "$dir"
    log "загрузка релиза $tag из github.com/$MYTPU_REPO"
    download_release "$dir" || die "загрузка прервана — текущий релиз продолжает работать"
    verify_release_manifest "$tag" "$dir" || die "манифест релиза не сходится — переключение не начато"
    rel="$(stage_release "$tag" "$dir")" || die "релиз $tag не подготовлен — переключение не начато"
    log "релиз $tag подготовлен: $rel"
    # Проверки и запуск — по compose целевого релиза: на чистой установке активного compose ещё нет
    COMPOSE_FILE="$rel/compose.yml"
    COMPOSE_ENV="$ATTEMPT/compose.env"
    [ -f "$COMPOSE_FILE" ] || die "в релизе $tag нет compose.yml — переключение не начато"
    write_compose_env "$rel"
    compose config --quiet || die "Compose не принял конфигурацию релиза — переключение не начато"
    pull_images || die "образы не загружены — текущий релиз продолжает работать"
    prepare_caddyfile "$rel/Caddyfile"
    remember_previous
    begin_switch "$tag"
    # Скрипт инициализации БД должен лежать на месте до первого старта postgres на новом томе
    install_postgres_init "$rel"
    log "запуск контейнеров релиза $tag"
    compose_up || die "контейнеры релиза $tag не запустились"
    wait_stack

    log "переключение статики и конфига маршрутов"
    switch_static "$rel" || die "не удалось установить статику консоли"
    switch_web "$rel" || die "не удалось установить статику веба"
    install_caddyfile

    log "версия $tag переключена, проверка маршрутов"
    check_routes || die "маршруты после переключения не в порядке"
    install_compose "$rel"
    install -m 0600 "$COMPOSE_ENV" "$ACTIVE_ENV"
    printf '%s\n' "$tag" > "$STATE_DIR/current-version"
    write_previous
    finish_switch
    log "активна версия $tag"
    prune_releases
}

# Применение параметров без скачивания релиза, изменения digest или потери истории отката.
# Проверяем активный и подготовленный комплект до первой операции над живым стеком.
apply_active_settings() {
    remember_previous
    local tag="$PREV_TAG" rel="$PREV_DIR" file sum
    [[ "$tag" =~ ^v[0-9]{8}-[0-9a-f]{7}$ ]] && [ -n "$rel" ] || die "нет активного релиза"
    verify_release_manifest "$tag" "$rel" || die "манифест активного релиза не сходится"
    for file in compose.yml Caddyfile release.json; do
        sum="$(awk -v file="$file" '$2 == file || $2 == "*"file { print $1 }' "$rel/SHA256SUMS")"
        [[ "$sum" =~ ^[0-9a-f]{64}$ ]] && printf '%s  %s\n' "$sum" "$rel/$file" | sha256sum --quiet -c - \
            || die "контрольная сумма активного $file не сходится"
    done
    cmp -s "$COMPOSE_FILE" "$rel/compose.yml" || die "активный compose отличается от комплекта релиза"
    active_images_match || die "активные образы не совпадают с манифестом"
    compose_auth_configured || die "прежний комплект не готов к безопасному откату: сохраните ключ чата"
    [ -n "${IMG_IDENTITY:-}" ] || die "активный релиз не поддерживает TLS/Identity"

    COMPOSE_ENV="$ATTEMPT/compose.env"
    write_compose_env "$rel"
    # Не превращаем применение внутренних настроек в перенос проекта, БД или Docker-сетей.
    local key
    for key in MYTPU_PROJECT MYTPU_PGDATA_VOLUME MYTPU_RAG_FILES_VOLUME POSTGRES_IMAGE \
        MYTPU_CONFIG_DIR EDGE_SUBNET CORE_SUBNET DATA_SUBNET; do
        [ "$(deploy_value "$key")" = "$(COMPOSE_ENV="$ACTIVE_ENV"; deploy_value "$key")" ] \
            || die "нельзя менять $key через --apply-settings"
    done
    if deploy_enabled DEPLOY_GATEWAY_TLS; then validate_internal_cert gateway-tls gateway-core; fi
    if deploy_enabled DEPLOY_IDENTITY; then validate_internal_cert identity-tls identity; fi
    compose config --quiet || die "Compose не принял новые настройки"
    prepare_caddyfile "$rel/Caddyfile"
    if cmp -s <(tail -n +2 "$COMPOSE_ENV") <(tail -n +2 "$ACTIVE_ENV") && cmp -s "$RENDERED" "$CADDY_FILE"; then
        log "настройки уже применены — контейнеры не пересоздаются"
        return 0
    fi
    begin_switch "$tag"
    compose_up --no-build --pull never || die "контейнеры не приняли настройки"
    wait_stack
    install_caddyfile
    check_routes || die "маршруты после применения настроек не в порядке"
    install -m 0600 "$COMPOSE_ENV" "$ACTIVE_ENV"
    finish_switch
    log "настройки применены, активная версия $tag не изменена"
}

active_images_match() {
    [ "$(deploy_value GATEWAY_IMAGE)" = "$IMG_GATEWAY" ] \
        && [ "$(deploy_value RAG_IMAGE)" = "$IMG_RAG" ] \
        && [ "$(deploy_value ASSISTANT_IMAGE)" = "$IMG_ASSISTANT" ] \
        && [ "$(deploy_value IDENTITY_IMAGE)" = "${IMG_IDENTITY:-}" ]
}

validate_internal_cert() {
    local dir="$CONFIG_DIR/$1" name="$2" cert="$CONFIG_DIR/$1/fullchain.pem" cert_key private_key
    openssl verify -purpose sslserver -verify_hostname "$name" \
        -CAfile "$(deploy_value DEPLOY_CA_DIR)/ca.pem" -untrusted "$cert" "$cert" >/dev/null \
        || die "недействительная TLS-цепочка или имя $name"
    openssl x509 -in "$cert" -ext subjectAltName -noout | tr ', ' '\n\n' | grep -Fxq "DNS:$name" \
        || die "в сертификате отсутствует SAN DNS:$name"
    cert_key="$(openssl x509 -in "$cert" -pubkey -noout)" || die "не удалось прочитать сертификат $name"
    private_key="$(openssl pkey -in "$dir/privkey.pem" -passin pass: -pubout)" \
        || die "не удалось прочитать TLS-ключ $name"
    [ "$cert_key" = "$private_key" ] || die "TLS-ключ не соответствует сертификату $name"
}

wait_stack() {
    wait_healthy postgres postgres_health 30
    wait_healthy rag rag_health 90
    wait_healthy gateway gateway_health 45
    wait_healthy assistant assistant_health 45
    if deploy_enabled DEPLOY_IDENTITY; then wait_healthy identity identity_health 45; fi
}

manual_rollback() {
    local prev; prev="$(cat "$STATE_DIR/previous" 2>/dev/null || true)"
    [ -n "$prev" ] && [ -d "$RELEASES_DIR/$prev" ] || die "предыдущего релиза нет"
    [ -f "$RELEASES_DIR/$prev/compose.yml" ] || die "в релизе $prev нет compose.yml"
    log "ручной откат на $prev"
    remember_previous
    verify_release_manifest "$prev" "$RELEASES_DIR/$prev" || die "манифест $prev не сходится"
    COMPOSE_FILE="$RELEASES_DIR/$prev/compose.yml"
    COMPOSE_ENV="$ATTEMPT/compose.env"
    if [ -f "$STATE_DIR/previous.env" ]; then
        install -m 0600 "$STATE_DIR/previous.env" "$COMPOSE_ENV"
        active_images_match || die "параметры предыдущего запуска не совпадают с манифестом отката"
    else
        write_compose_env "$RELEASES_DIR/$prev" legacy
    fi
    compose_auth_configured || die "в комплекте для отката не настроена авторизация чата"
    compose config --quiet || die "Compose не принял конфигурацию отката"
    prepare_caddyfile "$RELEASES_DIR/$prev/Caddyfile"
    begin_switch "$prev"
    install_postgres_init "$RELEASES_DIR/$prev"
    switch_static "$RELEASES_DIR/$prev" || die "не удалось вернуть статику консоли"
    switch_web "$RELEASES_DIR/$prev" || die "не удалось вернуть статику веба"
    install_caddyfile
    # Версия записывается только после здоровья и маршрутов: иначе состояние соврёт о том, что запущено
    compose_up || die "откат на $prev не поднялся — нужен администратор"
    wait_stack
    check_routes || die "после отката на $prev маршруты не в порядке — нужен администратор"
    install_compose "$RELEASES_DIR/$prev"
    install -m 0600 "$COMPOSE_ENV" "$ACTIVE_ENV"
    printf '%s\n' "$prev" > "$STATE_DIR/current-version"
    write_previous
    finish_switch
    log "активна версия $prev (откат вручную)"
}

main() {
    while [ $# -gt 0 ]; do
        case "$1" in
            --check) MODE=check; shift ;;
            --tag) ARG_TAG="${2:?--tag требует значение}"; shift 2 ;;
            --rollback) MODE=rollback; shift ;;
            --config) MODE=config; shift ;;
            --apply-settings) MODE=settings; shift ;;
            -h|--help) usage; exit 0 ;;
            *) echo "mytpu-update: неизвестный аргумент $1" >&2; usage >&2; exit 2 ;;
        esac
    done

    [ "$(id -u)" -eq 0 ] || die "запускать от root (systemd-таймер или sudo)"
    [ -r "$SERVER_ENV" ] || die "нет $SERVER_ENV (install.sh, раздел «Первичная установка»)"
    mkdir -p "$STATE_DIR" "$RELEASES_DIR" "$CACHE_DIR" "$CONFIG_DIR/postgres-init" \
        "$CONFIG_DIR/gateway-tls" "$CONFIG_DIR/identity-tls" "$DATA_DIR/gateway-ca"
    exec 9>"$LOCK_FILE" || die "нет доступа к $LOCK_FILE"
    # Второй запуск (таймер и ручной) не идёт параллельно и ничего не портит
    "${MYTPU_LOCK_CMD:-flock}" -n 9 || { log "обновление уже идёт — этот запуск пропущен"; exit 0; }

    set -a
    # shellcheck disable=SC1090
    . "$SERVER_ENV"
    set +a
    [ -n "${MYTPU_HOST:-}" ] || die "MYTPU_HOST не задан в $SERVER_ENV"

    if [ "$MODE" != check ]; then
        [ ! -e "$RECOVERY" ] && [ ! -L "$RECOVERY" ] || die "Аварийное восстановление не подтверждено — требуется администратор"
        [ ! -e "$PENDING" ] && [ ! -L "$PENDING" ] || die "CD заблокирован: предыдущее переключение требует проверки администратора"
    fi

    case "$MODE" in
        settings)
            [ -z "$ARG_TAG" ] || die "--apply-settings работает только с активным тегом"
            ATTEMPT="$(mktemp -d "$STATE_DIR/.update.XXXXXX")"
            apply_active_settings
            return 0 ;;
        rollback)
            ATTEMPT="$(mktemp -d "$STATE_DIR/.update.XXXXXX")"
            manual_rollback
            return 0 ;;
        config)
            ATTEMPT="$(mktemp -d "$STATE_DIR/.update.XXXXXX")"
            # Изменились сети консоли, режим TLS или пути: маршруты пересобираются из активного релиза
            local active_release; active_release="$(active_tag)"
            [ -n "$active_release" ] && [ -d "$RELEASES_DIR/$active_release" ] || die "нет активного релиза"
            prepare_caddyfile "$RELEASES_DIR/$active_release/Caddyfile"
            install_caddyfile
            if ! check_routes; then
                die "маршруты после пересборки конфига не в порядке — прежний конфиг возвращён"
            fi
            log "конфиг маршрутов пересобран из релиза $active_release"
            return 0 ;;
    esac

    local tag active
    tag="$(resolve_release_tag "$ARG_TAG")" || die "канал релизов недоступен"
    active="$(active_tag)"
    if [ "$MODE" = check ]; then
        log "канал: $tag; активна: ${active:-нет}"
        return 0
    fi
    if [ "$tag" = "$active" ]; then
        log "версия $tag уже активна — обновление пропущено"
        return 0
    fi
    ATTEMPT="$(mktemp -d "$STATE_DIR/.update.XXXXXX")"
    apply_release "$tag"
}

main "$@"
