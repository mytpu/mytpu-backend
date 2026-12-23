# Стенд «Мой ТПУ» на сервере ТПУ и HTTPS-консоль

Сервер сам получает проверенные сборки из GitHub и обновляет стенд. На компьютере владельца Docker не нужен:
образы собирает GitHub Actions (проверки → образы по digest → смоук → релиз), сервер только скачивает готовое
по исходящему HTTPS.

```
GitHub Actions (main)                      Сервер ТПУ (сеть ТПУ)
  проверки, образы gateway/rag/assistant  →  mytpu-update.timer (раз в 15 мин)
  trivy, смоук контейнеров и маршрутов       mytpu-update.sh: релиз → образы по digest → compose up
  GitHub Release: манифест + compose +       → проверки здоровья → переключение статики и маршрутов
  Caddyfile + console.tar.gz                 → проверка маршрутов, иначе откат комплекта
```

- Образы: `ghcr.io/mytpu/mytpu-backend/{gateway,rag,assistant}` — по digest из манифеста, платформы `amd64` и `arm64`.
- Статика консоли: `console.tar.gz` с SHA-256 в манифесте — обновляется и откатывается вместе с API.
- Конфиг маршрутов: `Caddyfile` из того же релиза, проверяется `caddy validate` до установки.
- Параметры площадки (`/etc/mytpu/server.env`) и секреты (`/etc/mytpu/secrets/`) в релиз не входят.

## Что нужно от площадки

1. **Исходящий HTTPS** с сервера: `api.github.com`, `objects.githubusercontent.com`, `ghcr.io` (+ `pkg-containers.githubusercontent.com`).
   Входящие SSH/SCP для обновления не нужны — SSH остаётся административным доступом из сети ТПУ.
2. **`uname -m`** на сервере: образы собраны для `x86_64` и `aarch64`, выполнять ничего не нужно, но подтвердить архитектуру.
3. **Где завершается HTTPS** для `mytpu.red.tpu.ru`:
   - `MYTPU_TLS=upstream` — HTTPS завершает входной прокси ТПУ, Caddy слушает `127.0.0.1:8443`;
   - `MYTPU_TLS=caddy-cert` — Caddy сам отдаёт сертификат (`MYTPU_TLS_CERT`/`MYTPU_TLS_KEY`, чтение для `caddy`);
   - `MYTPU_TLS=letsencrypt` — домен указывает на этот сервер, открыты 80/443.
   В режиме `upstream` клиентский адрес до Caddy не доходит: **ограничение по сетям делает входной прокси**, а Caddy
   закрывает консоль от всех, кроме адреса прокси. Доверие к `X-Forwarded-For` на порту консоли не расширяется.
4. **Сети администраторов** — диапазоны, которым открыты `/console/` и `/admin/api/*` (в `CONSOLE_ALLOWED_NETWORKS`).
   Пока параметр пуст, оба маршрута отвечают 404 — безопасное начальное состояние.

## Первичная установка (один раз, от root)

```bash
# 1. Копия репозитория на сервере (для установки нужны deploy/ и deploy/dev-secrets.sh)
git clone https://github.com/mytpu/mytpu-backend.git ~/mytpu && cd ~/mytpu
git checkout main

# 2. Зависимости проверяются и устанавливаются только на сервере: docker + compose v2, curl, python3, tar,
#    flock, sha256sum, caddy, systemd. Установщик сам проверит их наличие
sudo bash deploy/tpu-server/install.sh --check     # показать план, ничего не меняя
sudo bash deploy/tpu-server/install.sh             # скрипты, каталоги, секреты, unit-файлы, import в Caddy

# 3. Параметры площадки: HTTPS-режим, сети консоли, адрес ml-server, пути к модели и базе стран
sudo nano /etc/mytpu/server.env                    # права 0600, владелец root

# 4. Учётные данные — в закрытом каталоге (0700). Контейнер читает свой файл с режимом 0644.
sudo sh -c 'printf "%s" "<ключ ml-server>" > /etc/mytpu/secrets/ml_api_key'
# если репозиторий и пакеты закрыты: файл только для root, токен только на чтение
sudo install -m 0600 /dev/null /etc/mytpu/secrets/github_token
sudoedit /etc/mytpu/secrets/github_token
# GHCR_USER — имя владельца токена, в /etc/mytpu/server.env

# 5. Данные, которые в релиз не входят: модель векторов e5 (ONNX) и база стран DB-IP
sudo mkdir -p /var/lib/mytpu/models/e5-small-en-ru-int8 /var/lib/mytpu/geo
sudo cp -a <каталог-модели>/. /var/lib/mytpu/models/e5-small-en-ru-int8/
sudo cp dbip-country-lite.mmdb /var/lib/mytpu/geo/

# 6. Первый запуск обновления: скачать релиз и поднять стенд
sudo systemctl start mytpu-update.service
journalctl -u mytpu-update.service -f
```

После первого запуска:

```bash
curl -sS https://mytpu.red.tpu.ru/actuator/health                       # {"status":"UP"}
curl -sS -o /dev/null -w '%{http_code}\n' https://mytpu.red.tpu.ru/mcp  # 401 без ключа
curl -sS -o /dev/null -w '%{http_code}\n' https://mytpu.red.tpu.ru/internal/tools  # 404
```

Открыть консоль администраторам:

```bash
sudoedit /etc/mytpu/server.env                # CONSOLE_ALLOWED_NETWORKS по правилам выбранного TLS-режима
sudo /usr/local/bin/mytpu-update.sh --config    # пересобрать маршруты без обновления версии
sudo docker compose --env-file /var/lib/mytpu/state/compose.env -f /var/lib/mytpu/state/compose.yml \
  run --rm --no-deps -T gateway --spring.profiles.active=issue-key --owner=console-admin --roles=console.admin
```

Дальше в браузере `https://mytpu.red.tpu.ru/console/`: вход ключом `console.admin` (изменения) или `console.viewer`
(только чтение). Прямой переход на вложенную страницу и F5 работают, HTTP перенаправляется на HTTPS.
Ключ выдаётся один раз в сеансе администратора. После проверки стенда включите таймер командой
`sudo systemctl enable --now mytpu-update.timer`.

## Обновление

Workflow выпускает релизы только из защищённой ветки `main`. Перед первым запуском убедитесь, что в GitHub для неё действует правило защиты ветки или ruleset.

Таймер проверяет канал раз в 15 минут после загрузки сервера (`OnBootSec=5min`) и обновляет стенд, если в канале
появился новый релиз. Один запуск — один комплект версий.

```bash
sudo systemctl start mytpu-update.service        # обновить сейчас
/usr/local/bin/mytpu-update.sh --check           # что в канале и что активно (ничего не меняет)
sudo /usr/local/bin/mytpu-update.sh --tag v20261125-742d583   # конкретная версия
sudo systemctl stop mytpu-update.timer           # пауза обновлений (systemctl start — включить)
journalctl -u mytpu-update.service -n 200        # журнал: что скачано, проверено и переключено
```

Порядок одного запуска: загрузка файлов релиза → `sha256sum -c` → сверка манифеста (digest всех трёх образов, хеш
статики) → `docker compose config` → загрузка образов по digest → `compose up` → здоровье postgres, rag, gateway,
assistant → переключение статики, compose и маршрутов → проверка маршрутов. Ошибка на любом шаге возвращает
предыдущий комплект: образы, статику и конфигурацию маршрутов. Повтор уже активной версии пропускается,
параллельный запуск блокируется (`flock`).

## Откат

```bash
sudo /usr/local/bin/mytpu-update.sh --rollback   # предыдущий активный комплект: образы, статика, маршруты
```

Откат образов **не** откатывает данные. Если релиз меняет схему БД несовместимо с предыдущим, откат образов
недопустим — нужна отдельная процедура миграции; такие релизы помечаются в описании релиза.

## Прокси, адрес клиента и лимиты тела

- `upstream`: Caddy слушает **только `127.0.0.1`** (`bind 127.0.0.1`), поэтому до него доходит лишь входной
  прокси на том же хосте. Он передаёт исходный `Host`, заменяет входной `X-Forwarded-For` проверенным адресом
  клиента, делает HTTP → HTTPS и ограничивает доступ к `/console`, `/console/**`, `/admin/api` и `/admin/api/**`.
  После проверки этого ограничения из двух сетей укажите `CONSOLE_ALLOWED_NETWORKS="127.0.0.1/32"`.
  До проверки оставьте список пустым. Caddy передаёт проверенный адрес шлюзу и assistant.
- `caddy-cert` и `letsencrypt`: клиент подключается напрямую, и Caddy сам подставляет адрес соединения
  (`header_up X-Forwarded-For {remote_host}`) — подделанный заголовок клиента до шлюза не доходит.
  Сетевое ограничение консоли здесь применяет сам Caddy (`CONSOLE_ALLOWED_NETWORKS`).
- На порт консоли `18090` заголовки адреса **не передаются** (`header_up -X-Forwarded-For`): шлюз проверяет
  адрес соединения, а не заголовок.
- Тело запроса: `/admin/api/**` — до 24 МБ (документ rag до 20 МБ проходит), `/mcp` и `/api/ai/*` — 2 МБ.
  Ограничение задаётся в каждом маршруте: общий лимит на сайте отменил бы загрузку через консоль.

## Установка рядом с работающим Caddy

`install.sh` не перезаписывает `/etc/caddy/Caddyfile`: он дописывает одну строку `import mytpu.caddy`
(повторная установка её не дублирует), сохраняет чужие сайты, импорты и глобальные настройки и проверяет
**итоговый** конфиг целиком через `caddy validate`. Если проверка или `systemctl reload caddy` не прошли,
прежние файлы возвращаются и Caddy перечитывает их — стенд не остаётся с нерабочим Caddy.

Права: `/etc/mytpu` и `/etc/mytpu/secrets` — `700`, файлы секретов — `600` у root. Демон Docker читает их сам и
монтирует в контейнеры, где их видят пользователи сервисов (postgres и UID `10001`). Токен GitHub
(`secrets/github_token`) в контейнеры не монтируется. Проверки: `test/install-scenarios.sh` и смоук в CI.

## Учётные данные для закрытого репозитория

- `secrets/github_token` — fine-grained PAT только на чтение: `Contents: read` (файлы релиза через API
  `release assets`, `Accept: application/octet-stream`) и `Packages: read` (образы GHCR). Файл `0600`, владелец root.
- `GHCR_USER` в `server.env` — владелец токена; без него `docker login` не выполняется и закрытые образы не скачаются.
- Публикация в CI идёт только из `main`: ручной запуск с другой ветки прогоняет проверки, но ничего не публикует.
- Первый ключ консоли выдаётся на сервере после первого обновления (ключ показывается один раз):

```bash
sudo docker compose -f /var/lib/mytpu/state/compose.yml --env-file /var/lib/mytpu/state/compose.env \
     exec -T gateway java -cp /app/app.jar -Dloader.main=org.mytpu.gateway.access.IssueKeyCli \
     org.springframework.boot.loader.launch.PropertiesLauncher --roles=console.admin
```

Если CLI в образе недоступен, выдайте ключ через консоль после входа первым административным ключом,
полученным при установке стенда на ПК (`deploy/test-server/README.md`).

## Откат и его порядок

`mytpu-update.sh --rollback` возвращает предыдущий **комплект**: compose, статику консоли, скрипт инициализации БД,
образы по digest из манифеста и конфиг маршрутов. Версия записывается только после проверки здоровья
postgres, rag, gateway, assistant и маршрутов — при сбое активной остаётся прежняя версия. Активный и предыдущий
комплекты не удаляются при чистке старых релизов (хранятся последние три плюс они).

## Что где лежит

| Путь | Что |
|---|---|
| `/etc/mytpu/server.env` | параметры площадки (0600 root) — секретов в нём нет |
| `/etc/mytpu/secrets/` | ключи и пароли файлами (0600 root), в git и образы не попадают |
| `/etc/mytpu/postgres-init/` | создание БД и пользователей на пустом томе |
| `/etc/caddy/mytpu.caddy` | конфиг маршрутов, подключён в `/etc/caddy/Caddyfile` строкой `import mytpu.caddy` |
| `/var/lib/mytpu/releases/<версия>/` | комплекты релизов (последние три) |
| `/var/lib/mytpu/state/` | активная версия, прошлая версия, активный `compose.yml` и `compose.env` |
| `/var/lib/mytpu/console/` | статика консоли, которую раздаёт Caddy |
| `/var/lib/mytpu/{models,geo,dataset}` | модель векторов, база стран, корпус для ingest |
| `/var/lib/mytpu` (тома) | `mytpu-pgdata`, `mytpu-rag-files` — имена постоянные, переживают переустановку |

```bash
sudo docker compose -f /var/lib/mytpu/state/compose.yml --env-file /var/lib/mytpu/state/compose.env ps
sudo docker compose -f /var/lib/mytpu/state/compose.yml --env-file /var/lib/mytpu/state/compose.env logs -f gateway
sudo docker compose -f /var/lib/mytpu/state/compose.yml --env-file /var/lib/mytpu/state/compose.env \
     --profile ingest run --rm rag-ingest     # разовый ingest тем же образом rag, что и поиск
```

## Проверки и ограничения

- В CI (`.github/workflows/release-tpu.yml`): `mvn verify`, сборка консоли, trivy, смоук готовых контейнеров на
  настоящем compose, `caddy validate` и проверка маршрутов (`deploy/tpu-server/smoke-routes.sh`,
  `smoke-stack.sh`), затем манифест и GitHub Release. Публикация начинается только после всех проверок.
- Локально без Docker: `bash deploy/tpu-server/test/update-scenarios.sh` (первый запуск, повтор, гонка, обрыв
  загрузки, ошибка здоровья, манифест без digest, откат) и `bash deploy/tpu-server/smoke-routes.sh` при наличии Caddy.
- **На сервере подтвердить:** DNS и TLS `mytpu.red.tpu.ru`, доступ с разрешённой и внешней сети, вход
  `console.admin`/`console.viewer` и отказ на запись для viewer, digest запущенных образов
  (`docker inspect --format '{{index .Config.Image}}'`), пробное обновление с откатом.
- Первый запуск создаёт БД и пользователей сервисов на пустом томе. Если данные уже есть (прежний стенд), до первого
  запуска укажите его тома: `MYTPU_PGDATA_VOLUME` и `MYTPU_RAG_FILES_VOLUME` в `/etc/mytpu/server.env`
  (`docker volume ls` покажет имена). Имя проекта compose — `MYTPU_PROJECT` (по умолчанию `mytpu`).
- Версия PostgreSQL закреплена (`POSTGRES_IMAGE`), обновлением она не меняется: миграция БД — отдельная процедура.
- rag поднимается только с моделью векторов; без каталога `RAG_MODEL_HOST_DIR` контейнер перезапускается, обновление
  откатывается по проверке здоровья.

## Подготовка TLS, входа ТПУ и чата

Новый релиз включает образ `identity` по digest. По умолчанию флаги TLS и Identity выключены. Новый тег применяет текущие параметры; на уже активном теге используйте `--apply-settings`. Обычный запуск с тем же тегом контейнеры не пересоздаёт. `--config` пересобирает только маршруты Caddy в уже применённом режиме контейнеров.

1. Для `MYTPU_GATEWAY_TLS_ENABLED=true` поместите PEM-цепочку и закрытый ключ сервера с SAN `gateway-core` в `/etc/mytpu/gateway-tls/fullchain.pem` и `privkey.pem`. В `/var/lib/mytpu/gateway-ca/` положите `ca.pem` для Caddy и проверок и `truststore.jks` для assistant. Хранилище содержит публичные сертификаты. Соберите его на основе доверенных JDK корней и добавьте внутренний CA. Для этого хранилища используется стандартный пароль целостности `changeit`.
2. Для `MYTPU_IDENTITY_ENABLED=true` нужны TLS шлюза, отдельная PEM-пара с SAN `identity` в `/etc/mytpu/identity-tls/`, зарегистрированный `TPU_OAUTH_CLIENT_ID`, `IDENTITY_APPLICATION_ID` и HTTPS-ссылка `IDENTITY_MOBILE_RETURN`. OAuth-секрет положите в `/etc/mytpu/secrets/tpu_oauth_client_secret`. Контейнеры читают свои закрытые ключи и секреты под UID 10001, например при владельце 10001 и режиме 0400. Caddy требуется доступ только к публичному CA и статике.
3. Подготовьте существующую веб-сборку в `MYTPU_WEB_ROOT` и зарегистрируйте callback `https://<MYTPU_HOST>/api/auth/callback` в ТПУ. Caddy отдаёт корневую страницу и перечисленные маршруты SPA. Для Android на домене возврата должна работать ассоциация приложения. При размещении на этом же домене Caddy отдаёт `/.well-known/assetlinks.json` из веб-сборки.
4. Когда клиенты готовы использовать сессии чата, задайте `MYTPU_CHAT_SESSION_ENABLED=true`. Веб отправляет свою cookie с разрешённого HTTPS origin, Android передаёт Bearer. Помощник проверяет сессию через `identity` до вызова модели. На ВМ задайте рабочие `ML_BASE_URL` и `ML_CHAT_MODEL`, а ключ модели положите в `secrets/ml_api_key`. Для поиска помощник использует действующий `assistant_gateway_key` по HTTPS. Для выпуска или отката с выключенным режимом сессий нужен непустой `secrets/assistant_client_key`. Сохраните этот ключ, пока возможен откат на выпуск, который использовал авторизацию клиента.
5. Сначала проверьте TLS, `/mcp`, health, маршруты входа и статический клиент. Затем проверьте реальный вход с двух учёток, Android App Links и вопрос к модели с вызовом инструмента. При ручном откате обновлятор использует сохранённое окружение предыдущего комплекта. Держите сертификаты, конфигурацию доверия и каталог веб-сборки, которые нужны предыдущему релизу, пока возможен откат.

Для вкладки «Замер» → «Ассистент» контейнер `assistant` получает `ASSISTANT_DB_URL` и секреты `assistant_db_password` и `assistant_admin_key` (compose передаёт их сам). Шлюз проксирует `/admin/api/assistant/**` в `/admin/**` ассистента; без `assistant_admin_key` API замера отвечает 503, а чат продолжает работать. Таблица `assistant_eval_questions` создаётся миграцией при первом обращении, вопросы импортируются кнопкой в консоли (до 100 вопросов из образа).

### Действующий сервер: обновление скриптов и применение внутренних TLS/Identity

1. На ВМ остановите только таймер `mytpu-update.timer`, дождитесь завершения уже запущенного `mytpu-update.service` (не прерывайте деплой). Убедитесь, что никто не запускает ручное обновление. Сохраните копии текущего обновлятора, библиотеки, `server.env`, Caddy и файлов состояния. Для работающего сервера замените только `/usr/local/bin/mytpu-update.sh` (0755) и три скрипта `checks.sh`, `release.sh`, `render-caddyfile.sh` в `/usr/local/lib/mytpu/` (0644) из одного проверенного коммита, владельцем root. Не запускайте установку с нуля и не меняйте текущий сайт, unit/drop-in, секреты и тома.
2. Перед переключением активного стека обязателен рабочий `/usr/local/bin/mytpu-backup.sh`: он должен вернуть ненулевой код при сбое копирования. Обновлятор ждёт бэкап не более 5 минут, затем удерживает `/run/lock/mytpu-backup.lock` до завершения операции. Если копия не сделана или lock занят дольше 120 секунд, стек не меняется. При первой установке бэкап пропускается. Для мониторинга используется только автоматический `/var/lib/mytpu-monitor/maintenance-cd.json` с истечением через час; ручной maintenance не затрагивается.
3. Подготовьте TLS-файлы, веб-сборку и OAuth-параметры, не удаляя прежние сертификаты, CA, ключ чата или каталог веба. Обновите `server.env`, выполните `sudo /usr/local/bin/mytpu-update.sh --apply-settings`. Команда сверяет digest активного набора, проверяет сертификаты через OpenSSL и валидирует Compose и Caddy до переключения. Для запуска используется только уже локально доступный комплект образов, в том числе Identity. После health и проверок маршрутов сохраняется новое окружение. Тег и предыдущий релиз не меняются. Повтор с теми же настройками не пересоздаёт контейнеры.
4. При сбое команда возвращает прежние Caddy и Compose и проверяет восстановление. Это не восстановление БД или произвольно отредактированных смонтированных файлов. Не меняйте содержимое действующих TLS/academic-файлов одновременно с переключением; сохраните их отдельно. Для ручной отмены настроек того же тега верните предыдущий `server.env` и повторите `--apply-settings`. Команда `--rollback` предназначена для перехода на предыдущий тег.
5. Если остались `state/deployment-pending` или `state/recovery-required`, не включайте таймер и не удаляйте маркеры вслепую. Проверьте журнал, путь `attempt` из маркера, сохранённый `compose.env`, Caddy и здоровье стека. Снимки доступны только root; не публикуйте их. После ручного восстановления и проверки снимите маркеры, проверьте `--check` и верните таймер в прежнее состояние.

Профили `academic-mock` и `schedule-demo` применяются на локальном стенде. Служебные TLS-маршруты на ВМ не включают учебные GET до получения контракта ТПУ. [Единая спецификация](../../specs/personal-integrations/spec.md)

## Учебный API ТПУ

Профиль `academic-live` обслуживает только `GET /app/academic/{resource}`. Для ввода нужны работающий вход ТПУ, проверенный `student_id` текущего пользователя, ответы трёх методов, проверенный алгоритм `sig` и тестовые учётки. Поля указываются JSON Pointer по подтверждённым примерам. Веб должен понимать `source: "tpu"`. До проверки этих условий оставьте локальные каталоги конфигурации пустыми.

1. В `/etc/mytpu/academic-gateway/application.properties` задайте `spring.profiles.active=academic-live`, `GATEWAY_IDENTITY_URL=https://identity:8084` и `MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID` с ID отдельного серверного ключа `academic.read`. Добавьте `spring.config.import=optional:configtree:/run/secrets/,configtree:/run/academic-gateway/credentials/`.
2. В `academic-gateway/credentials/` поместите файлы `academic_identity_key`, `tpu_academic_api_key`, `tpu_academic_signing_key` и `tpu_academic_contract`. В `academic-identity/credentials/` поместите только копию `academic_identity_key`. В `academic-identity/application.properties` задайте `identity.academic-credentials-enabled=true` и `spring.config.import=optional:configtree:/run/secrets/,configtree:/run/academic-identity/credentials/`. Доступ к файлам требуется только владельцу и UID контейнера 10001. Для `academic_identity_key` используйте отдельные 32 случайных байта в Base64URL без дополнения.
3. Предоставьте JVM шлюза цепочку доверия к `identity` через существующий `DEPLOY_TRUSTSTORE_OPTIONS`. Проверьте TLS, выход из контейнера к `api.tpu.ru` и соответствие `IDENTITY_APPLICATION_ID` выданному ключу. Политика ключа должна разрешать только подтверждённый сетевой адрес приложения.
4. Пересоздайте `gateway` и `identity` после заполнения смонтированных конфигов. Обновлятор пропускает уже активный тег. Используйте активные `compose.yml` и `compose.env` в `/var/lib/mytpu/state` с `docker compose --profile identity up -d --no-deps --force-recreate gateway identity`.
5. После проверки закрытого маршрута установите `academic.Caddyfile.example` как `/etc/mytpu/academic-routes/academic.caddy`. Передайте Caddy `MYTPU_ACADEMIC_CLIENT_KEY` штатным механизмом секретов площадки и проверьте итоговый конфиг. Включайте маршрут с заполненным ключом. Убедитесь, что шлюз принимает ключ системы, выпущенный только для подтверждённого адреса прокси. На входном прокси ограничьте частоту этих GET по адресу клиента. Запустите сквозную проверку двумя тестовыми студентами в вебе и Android.

Схема настроек `tpu_academic_contract`. Значения ниже обозначают селекторы из **тестовой** фикстуры, их заменяют селекторами API ТПУ. Селектор `items` может быть пустой строкой для массива в корне. Необязательный селектор `schedule.listItems` (по умолчанию `/data`) задаёт массив запасного `/client/rasp/event/list`. Поля расписания `start` и `end` содержат местную дату и время по Томску. В `attendance.statusValues` можно задать явное соответствие значениям `present` и `absent`. Для аттестации профиль должен давать `studentId` и номер `semester`, а для расписания — подтверждённый для пользователя фильтр `scheduleRequest`. Селекторы расписания `building`, `teacher` и `kind` необязательны: без них поля пустые. В селекторе `teacher` звёздочка `*` перебирает массив, а значения склеиваются через «, ». Секция `absences` необязательна: без неё ресурс `absences` возвращает пустой список, старые контракты валидны. Метод ТПУ `absence` даёт агрегаты по предмету (без дат и статусов), поэтому `absences` — отдельный ресурс, а старый `attendance` продолжает работать по своей схеме. У `grades` и `absences` необязательное поле `kind` (вид дисциплины: «Зачёт», «Дифференцированный зачёт», «Экзамен»). В режиме `tpu_checkpoints` селектор `grades.fields.kind` можно не задавать — по умолчанию берётся `/subject/position` от селектора `subject` (из `/subject/name` получается `/subject/position`); в ответ из API попадает только текстовое значение, пустое или числовое игнорируется. В живом ответе `journals` (18.12.2026) `position` оказался числом (8, 12, 15, …) — это позиция дисциплины в плане, а не вид контроля. Поэтому вид контроля берётся из публичного учебного плана: необязательный селектор `profile.planId` (по умолчанию `/data/studies/0/gruppa/plan_id` из `info-study`) даёт `plan_id`; шлюз загружает `https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/<plan_id>` и кэширует виды контроля по `plan_id` на 10 дней. Публичный план отвечает около 4 с, поэтому он загружается отдельным таймаутом `mytpu.gateway.academic.plan-timeout-ms` (по умолчанию 8000 мс) и параллельно с ведомостью; неудачная загрузка запоминается на 5 минут и не задерживает каждый запрос оценок. Для `grades` сопоставление идёт по имени дисциплины и номеру семестра из `journals` (`subject.semester`, селектор `grades.fields.semester` необязателен и по умолчанию выводится из `subject`), для `absences` — по имени и текущему семестру из `info-study`. `attestEkz` даёт «Экзамен», `attestZach` со звёздочкой — «Дифференцированный зачёт», без звёздочки — «Зачёт»; при нескольких видах в одном семестре приоритет у экзамена. Текстовое значение из API (`grades.fields.kind`) важнее плана; если план недоступен, `grades`/`absences` отдаются без `kind`. В режиме `fields` селектор `grades.fields.kind` тоже необязателен.

Запрос `GET /app/academic/schedule` (и `GET /api/ai/academic/schedule` через Caddy) принимает необязательный `?date=YYYY-MM-DD`: понедельник выбранной недели. Любая дата нормализуется к понедельнику; без `date` запрашивается текущая неделя. Для `/rasp/event` шлюз передаёт только `date_start` и `date_end`; для `/client/rasp/event/list` — ещё `request` и `sig` (нужен `profile.scheduleRequest`). Другие query-параметры и `date` на остальных ресурсах отклоняются с 400 `invalid_arguments`. Если при заданном `date` `/rasp/event` вернул только события других недель или пусто, шлюз один раз запрашивает `/client/rasp/event/list` с `request`/`sig` и берёт массив по `schedule.listItems` (по умолчанию `/data`). Фильтр `request` берётся из `profile.scheduleRequest`, а если селектор не задан — из названия группы текущей записи обучения в `info-study` (селектор `profile.groupTitle`, по умолчанию `/data/studies/0/gruppa/title`), а если и его нет — из `gruppa[].title` событий `/rasp/event` (в `/auth/user` группы нет). Без событий выбранной недели и без запасного ответа остаётся исходный ответ `/rasp/event`. Поведение на живом токене нужно проверить на стенде.

Записи обучения. Массив `data.studies` из `info-study` разбирается целиком: у студента с несколькими группами (например, ОП23И, ОП23Ф, 8К32) сохраняются все записи с их `id`, `gruppa.id`, `gruppa.title`, `plan_id` и `study.current.semester`. Необязательный селектор `profile.studies` (по умолчанию выводится из `profile.studentId`: `/data/studies/0/id` → `/data/studies`) задаёт массив, а селекторы полей записи — суффиксы после `/0` у `profile.studentId`, `profile.semester`, `profile.groupId`, `profile.groupTitle`, `profile.planId` (для формы ТПУ: `/id`, `/study/current/semester`, `/gruppa/id`, `/gruppa/title`, `/gruppa/plan_id`). Текущая запись — с максимальным `study.current.semester`; она используется по умолчанию для `grades`, `absences`, `attendance`, расписания и `discipline`. Если массив пуст или селекторы не выводятся, остаётся прежняя одна запись из `profile.studentId`/`profile.semester` — старые контракты валидны. `GET /app/academic/studies` возвращает `{source, items}` с `{studyId, groupTitle, semester, current}` (ровно один `current`). `GET /app/academic/disciplines` и `GET /app/academic/discipline` принимают необязательный `?studyId=<studies[].id>`: он обязан совпадать с записью пользователя из его `info-study`, иначе `400 invalid_arguments`; без параметра берётся текущая запись. Остальные ресурсы query-параметров не принимают.

```json
{
  "profile": {"ownerId": "/owner", "studentId": "/student", "semester": "/semester", "scheduleRequest": "/group"},
  "grades": {"items": "/data", "fields": {"subject": "/name", "score": "/points", "maxScore": "/limit", "kind": "/position"}},
  "attendance": {"items": "/data", "fields": {"date": "/day", "subject": "/name", "status": "/flag"}, "statusValues": {"P": "present", "A": "absent"}},
  "absences": {"items": "/data", "fields": {"subject": "/name", "absence": "/absence", "absenceAll": "/absence_all"}},
  "schedule": {"items": "/data", "fields": {"start": "/begin", "end": "/finish", "subject": "/name", "room": "/room",
                                              "building": "/building", "teacher": "/teacher", "kind": "/kind"}}
}
```

Для живого расписания ТПУ `/rasp/event` поля контракта выглядят так (селекторы сняты с ответа 16.12.2026; `place` бывает `null`, `lichnost` и `tip` могут отсутствовать):

```json
{
  "schedule": {
    "path": "/rasp/event", "optionalRoom": true, "items": "/event",
    "fields": {"start": "/start", "end": "/end", "subject": "/disciplina/0/full_name", "room": "/place/nomer",
               "building": "/place/korpus", "teacher": "/lichnost/*/title", "kind": "/tip/full_name"}
  }
}
```

На стенде добавьте эти три селектора в `/etc/mytpu/academic-gateway/credentials/tpu_academic_contract` и пересоздайте `gateway`. Без них корпус, преподаватель и вид занятия останутся пустыми.

### API авторизации (необязательно)

Сервис `auth` (`auth_user`) — профиль вошедшего через ТПУ пользователя (`GET /v2/auth/user`). Включается без правки
compose: в `/etc/mytpu/academic-gateway/application.properties` добавьте `tpu_auth_api_key=<apikey приложения>` и
`tpu_credentials_key=<43 символа Base64URL>`, в `/etc/mytpu/academic-identity/application.properties` —
`identity.tpu-credentials-enabled=true`, а тот же `tpu_credentials_key` положите файлом в
`/etc/mytpu/academic-identity/credentials/tpu_credentials_key` (каталог уже импортируется через
`configtree:/run/academic-identity/credentials/`, права 0400, владелец 10001). Пересоздайте `gateway` и `identity`.
Без ключей сервис виден в консоли как «нужен ключ». Вызов `auth_user` требует пользователя в контексте вызова:
с мастер-ключом без сессии ТПУ шлюз отвечает `personal.user_required`.
