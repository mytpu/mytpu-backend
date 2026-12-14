# Локальный показ входа через ТПУ

В профиле `mock` сервис `identity` показывает страницу с вымышленной учётной записью. Стенд и OAuth ТПУ для этого запуска не нужны.

## Запуск полного локального показа

Один раз соберите JAR на JDK 25 (`mvn -pl services/gateway,services/identity,services/assistant -am package -DskipTests`) и выполните `npm ci` в репозитории веба. Запустите Docker, затем из репозитория бэкенда:

```powershell
py deploy/local-demo/launch.py start --frontend D:/projects/mytpu-frontend --state-dir D:/Codex-tmp/mytpu-local-demo
```

Скрипт ведёт отдельный локальный PostgreSQL и поднимает `identity/mock`, TLS-шлюз, assistant и Vite. Веб открывается на `http://localhost:5173`. По умолчанию чат использует заглушку, расписание идёт через assistant. Чтобы использовать настроенную модель, заранее задайте `ML_API_KEY` и добавьте `--model`. Готовность JVM и маршрутов не подтверждает доступ к живой модели.

Для вопросов с `docs_search` в режиме модели нужен отдельно запущенный RAG. Его адрес и ключ задаются шлюзу через действующие настройки `RAG_URL` и `rag_internal_key`. Синтетические ответы заглушки обозначены режимом запуска и не требуют RAG.

Остановите через Ctrl+C либо `py deploy/local-demo/launch.py stop --state-dir D:/Codex-tmp/mytpu-local-demo`. Ключи, сертификат и том данных сохраняются для следующего запуска. Лаунчер обновляет ключи и сертификат при запуске за сутки до истечения их 30-дневного срока и сохраняет том данных. Выберите закрытый каталог вне Git. Шлюз и БД слушают loopback.

Для сквозной проверки запущенного стенда в режиме заглушки выполните `py deploy/local-demo/smoke.py`. Сценарий проходит вход веба и обмен PKCE для Android по HTTP-контракту, проверяет оценки двух синтетических учётных записей, чат и отзыв обеих сессий.

1. В репозитории бэкенда соберите сервис на JDK 25 командой `mvn -pl services/identity -am package`. Запустите `java -jar services/identity/target/identity-1.0-SNAPSHOT.jar --spring.profiles.active=mock`. Сервис слушает `127.0.0.1:8084`.
2. В репозитории веб-клиента запустите `npm ci`. В одном терминале выполните `npm run stub`, во втором задайте `ASSISTANT_URL=http://127.0.0.1:8787` и выполните `npm run dev -- --host 127.0.0.1`. В PowerShell настройка задаётся командой `$env:ASSISTANT_URL='http://127.0.0.1:8787'`.
3. Откройте `http://localhost:5173`, нажмите «Войти через ТПУ» и на тестовой странице выберите «Войти тестовым студентом». Проверьте профиль, вопрос помощнику и выход. Ответы помощника на этом запуске выдаёт локальная заглушка.
4. Для Android соберите отладочный APK из каталога `mytpu-mobile/MyTpu` командой `gradlew :app:assembleDebug` (SDK 37.1). После подключения устройства или эмулятора выполните `adb reverse tcp:5173 tcp:5173` и установите APK. Отладочная сборка открывает `localhost:5173` и принимает возврат `mytpu-demo://auth/return`.

## Демо с реальным шлюзом

1. Соберите бэкенд командой `bash .claude/verify.sh`. Запустите `identity` с профилем `mock`, как выше. Для варианта с Docker выполните `bash deploy/dev-secrets.sh`, подготовьте базу стран по [инструкции dev-стенда](README.md) и запустите `docker compose -f deploy/compose.dev.yml up -d --build gateway`. С localhost шлюз доступен на порту `8081`.
2. Если локальный `assistant_gateway_key` уже даёт доступ к `rasp.read`, используйте его. Для первой настройки выдайте короткоживущий ключ `chat.service` со scope `rasp.read`. В Docker привяжите его к адресу моста, с которого gateway видит assistant на хосте. Команды ниже заполняют локальный файл, исключённый из Git. При запуске gateway напрямую используйте тот же профиль `issue-key` и сеть `127.0.0.1/32`.

   ```bash
   edge=$(docker network inspect mytpu-dev_edge -f '{{(index .IPAM.Config 0).Gateway}}')
   (umask 077; set -o pipefail
    docker compose -f deploy/compose.dev.yml run --rm --no-deps -T gateway \
      --spring.profiles.active=issue-key --owner=assistant-local --kind=server \
      --roles=chat.service --scopes=rasp.read --days=1 --networks="${edge}/32" |
      sed -n '/^mtpu_/p' > deploy/secrets/assistant_gateway_key)
   ```

   Передайте его помощнику через `ASSISTANT_GATEWAY_KEY` или задайте `SECRETS_DIR=deploy/secrets/`.
3. Запустите `java -jar services/assistant/target/assistant-1.0-SNAPSHOT.jar --server.address=127.0.0.1` с настройками `PORT=8082`, `GATEWAY_URL=http://127.0.0.1:8081` и `ASSISTANT_IDENTITY_URL=http://127.0.0.1:8084`. Подключите свой локальный ml-server либо для сценария с прямым вызовом расписания задайте `ML_BASE_URL=http://127.0.0.1:1/v1`, `ML_CHAT_MODEL=local-direct-only` и фиктивный `ML_API_KEY`. В этом сценарии модель не вызывается.
4. Запустите Vite с `ASSISTANT_URL=http://127.0.0.1:8082` и `ASSISTANT_SESSION_AUTH=true`. Настройки работают вместе: отдельный маршрут `identity` проверяет сессию, а `assistant` использует полученный идентификатор владельца. Клиентский ключ помощника при необходимости добавляется только на сервере.
5. Войдите первой тестовой учёткой, спросите «Расписание 8К31», затем «А завтра?». Уточнение использует группу из предыдущего запроса. Вторая тестовая учётка может создать свой диалог. Чужой и неизвестный идентификаторы получают одинаковый `404 conversation_not_found`.

### Поиск расписания

1. После тестового входа откройте «Расписание» в меню веба или на экране профиля Android. Для отладочной сборки Android используйте `adb reverse` из шага 4 первого раздела.
2. Введите `8К31`, `Стрижак`, затем `403`. В списке должны появиться соответственно группа, преподаватель и аудитория. Кнопка открытия ведёт на `https://rasp.tpu.ru`.
3. Введите заведомо отсутствующее название и проверьте сообщение «Ничего не найдено». В новом сеансе браузера до входа маршрут `POST /api/ai/schedule/search` с телом `{"query":"8К31"}` отвечает `401 session_required`. Если отключить `identity`, поиск отвечает `503 identity_unavailable` и предлагает повторить запрос.

Поиск использует живое публичное расписание через `rasp_find`. На входе у поиска свой лимит частоты и одновременных запросов, со значениями из настроек помощника. URL источника выдаёт шлюз. Для поиска достаточно запустить `identity` в режиме `mock`, шлюз и `assistant` с настроенным `ASSISTANT_IDENTITY_URL`. Вариант с `npm run stub` предназначен для проверки входа и примера чата.

### Календарь демонстрационной группы

1. Используйте настройки из раздела «Демо с реальным шлюзом». Для gateway и assistant активируйте профиль `schedule-demo` и настройте TLS по разделу ниже. Identity по-прежнему запускается с профилем `mock`.
2. После входа откройте «Расписание» → «Открыть демо-расписание». В календаре группы `ДЕМО-01` нажмите понедельник, затем вторник. В понедельник показаны две тестовые пары, во вторник — «Пар нет». Кнопка «Неделя» показывает семь дат. Проверьте переход на соседнюю неделю и «Сегодня».
3. Закройте календарь, найдите `8К31` и откройте ссылку на сайте ТПУ. Поиск получает живые ссылки через `rasp_find`. Календарь получает синтетические занятия через `rasp_day` и `rasp_week` и показывает подпись «Демонстрационные данные».
4. Обычный запуск публикует поиск. Для календаря активируйте `schedule-demo` в обоих сервисах и настройте HTTPS шлюза по инструкции ниже. Для помощника задайте `GATEWAY_URL=https://localhost:8081` и используйте доверенное хранилище сертификатов.

## Подключение реального стенда

- В API ТПУ настройте зарегистрированное приложение и доверенные адреса. Публичный origin сайта и callback должен совпадать. Передайте этот HTTPS origin в `IDENTITY_WEB_ORIGIN` и `IDENTITY_CALLBACK_ORIGIN`. Для серверного обмена потребуются `TPU_OAUTH_CLIENT_ID` и `TPU_OAUTH_CLIENT_SECRET`.
- Опубликуйте `/api/auth/*` через прокси на `identity`. Для чата в режиме с владельцами задайте `ASSISTANT_IDENTITY_URL` и передавайте доверенному помощнику только cookie `__Host-mytpu_session` или мобильный `Authorization: Bearer`. Защищённый прокси сам выставляет `X-Assistant-Require-Session: 1`. Помощник проверяет сессию через `/api/auth/session`, где возвращается только идентификатор. Параметры запросов входа и возврата исключите из журналов прокси. Vite-прокси предназначен для локального запуска.
- Для Android задайте в Gradle `mytpu.webOrigin` (HTTPS origin с завершающим слешем) и `mytpu.appLinkHost`. Опубликуйте `/.well-known/assetlinks.json` для идентификатора и сертификата подписи APK на этом хосте. Задайте `IDENTITY_MOBILE_RETURN` как HTTPS-адрес `/auth/return` на том же хосте. Проверьте открытие ссылки установленным APK.
- Локальная версия `identity` рассчитана на один экземпляр. Сессии и токены находятся в памяти сервера, перезапуск завершает сессии. Перед запуском нескольких экземпляров нужен общий защищённый источник сессий.

## HTTPS для демо-шлюза

Профили `academic-mock` и `schedule-demo` требуют TLS на самом шлюзе. Запустите шлюз на `localhost:8081` с сертификатом для `localhost` и `127.0.0.1`, подписанным доверенным центром или выпущенным для локального стенда. HTTP-участок от прокси до шлюза не подходит. Перенаправление с HTTP тоже не используется.

Для одноразовой локальной настройки на Windows создайте или используйте защищённый каталог на диске D: и задайте `DEMO_TLS_PASSWORD` для закрытого ключа. Пример для JDK 25 в PowerShell:

```powershell
keytool -genkeypair -alias demo-gateway -keyalg RSA -keysize 2048 -validity 30 -dname "CN=localhost" -ext "SAN=DNS:localhost,IP:127.0.0.1" -storetype PKCS12 -keystore D:/Codex-tmp/demo-gateway.p12 -storepass:env DEMO_TLS_PASSWORD
keytool -exportcert -alias demo-gateway -rfc -keystore D:/Codex-tmp/demo-gateway.p12 -storepass:env DEMO_TLS_PASSWORD -file D:/Codex-tmp/demo-gateway.crt
Copy-Item -LiteralPath "$env:JAVA_HOME/lib/security/cacerts" -Destination D:/Codex-tmp/demo-trust.jks
keytool -importcert -noprompt -alias demo-gateway -storetype JKS -keystore D:/Codex-tmp/demo-trust.jks -storepass changeit -file D:/Codex-tmp/demo-gateway.crt
$env:SERVER_SSL_KEY_STORE_PASSWORD = $env:DEMO_TLS_PASSWORD
java -jar services/gateway/target/gateway-1.0-SNAPSHOT.jar --spring.profiles.active=academic-mock --server.address=127.0.0.1 --server.port=8081 --server.ssl.enabled=true --server.ssl.key-store=file:/D:/Codex-tmp/demo-gateway.p12 --server.ssl.key-store-type=PKCS12
```

Используйте обычные настройки БД шлюза. Для календаря замените профиль на `schedule-demo` или перечислите оба через запятую. Сертификат шлюза укажите в доверенном хранилище приложения. Например, для проверки curl используйте `--cacert D:/Codex-tmp/demo-gateway.crt`. При запуске assistant добавьте перед `-jar` параметры `-Djavax.net.ssl.trustStore=D:/Codex-tmp/demo-trust.jks` и `-Djavax.net.ssl.trustStorePassword=changeit`. Пароль `changeit` здесь относится к хранилищу только с публичным сертификатом. Хранилище закрытого ключа использует отдельный пароль.

## Мок учебных данных на шлюзе

1. Запустите локальный `identity` с профилем `mock`. Включите на шлюзе профиль `academic-mock` и задайте `GATEWAY_IDENTITY_URL` с адресом `identity`, доступным **из шлюза**. HTTP разрешён для loopback, для другого адреса требуется HTTPS. При настройке прокси исключите заголовок X-MyTPU-Session из логов. При прямом запуске обоих JAR на одном ПК это `http://127.0.0.1:8084`.
2. Выпустите локальный служебный ключ как в разделе выше, с `--spring.profiles.active=issue-key,academic-mock`, ролью `chat.service` и `--scopes=academic.read`. Для команды выдачи задайте тот же `GATEWAY_IDENTITY_URL`. В рабочей консоли запущенного шлюза появится «Учебные данные ТПУ (мок)».
3. Войдите тестовой учёткой. С доверенного локального клиента вызовите `GET /chat/academic/schedule`, `GET /chat/academic/attendance` или `GET /chat/academic/grades`. Передайте ключ шлюза в `Authorization: Bearer …`, а локальную сессию в cookie `__Host-mytpu_session` либо мобильную сессию в `X-MyTPU-Session`. Канал предназначен для серверного вызова. Ключ шлюза хранится у доверенного клиента.
4. Сравните результаты двух учёток. Оценки различаются, у второй учётки посещаемость пуста. Без пользовательской сессии и после выхода запрос возвращает `401`, а ключ без `academic.read` получает `403`. В успешной выдаче есть `source: mock`.

Для MCP выпустите отдельный ключ типа `server` со scope `academic.read`, с разрешённой подсетью приложения и без ролей консоли или `chat.service`. Из результата выдачи возьмите идентификатор клиента `cli_…`. Укажите его в шлюзе как `MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID` и в identity как `IDENTITY_APPLICATION_ID`. Это серверные настройки. Один экземпляр identity и его хранилище сессий обслуживают одно приложение. Для общей установки потребуется привязка при создании сессии.

С доверенного бэкенда приложения вызовите `POST https://localhost:8081/mcp`. В `Authorization: Bearer …` передайте ключ приложения, а для пользователя передайте веб-cookie сессии или `X-MyTPU-Session` с мобильным токеном. Исключите оба заголовка и cookie из логов. Пример тела:

```json
{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"academic_read","arguments":{"resource":"grades"}}}
```

В `resource` также принимаются `schedule` и `attendance`. Ответ содержит синтетические записи в `result.structuredContent.items`. Для учебных данных ТПУ потребуется подключение штатного конвейера выдачи и аудита.

### Личные учебные данные в веб-демо

1. Запустите шлюз с `academic-mock` и локальный `identity` с `mock`. Используйте MCP-ключ типа `server` из предыдущего раздела. Задайте его ID как `MYTPU_GATEWAY_ACADEMIC_MCP_CLIENT_ID` у шлюза и как `IDENTITY_APPLICATION_ID` у `identity`.
2. Перед запуском Vite задайте `NODE_EXTRA_CA_CERTS` с путём к PEM-сертификату доверенного CA стенда, `ACADEMIC_GATEWAY_URL=https://localhost:8081` и `ACADEMIC_MCP_KEY` со значением локального ключа. Храните ключ в среде сервера или локальном файле `.env.local`.
3. Выполните `npm run dev -- --host 127.0.0.1` в веб-репозитории, откройте `http://localhost:5173` и войдите тестовым студентом. На странице «Расписание» откройте «Личные учебные данные». Первая учётка видит матанализ и 86 баллов, вторая — инженерную графику, 72 балла и пустую посещаемость.

Маршрут `GET /api/ai/academic/{resource}` обслуживается локальным сервером Vite. Для этого сценария assistant и ключ модели не требуются.

Для Android используйте тот же локальный стенд и debug-сборку. После `adb reverse tcp:5173 tcp:5173` войдите тестовым студентом и откройте «Сервисы» → «Личные учебные данные». Android отправляет Vite мобильную сессию. Vite передаёт шлюзу сессию в `X-MyTPU-Session` и добавляет MCP-ключ из серверной конфигурации.

## Чат демо с моделью

Остановите заглушку, если она была запущена для этого показа. Профиль assistant `demo-chat` задаёт локальный `ml-server` на `http://127.0.0.1:8090/v1`, модель `tpu-assistant`, HTTPS-шлюз и адрес `identity`. Убедитесь, что ml-server настроен на нужного провайдера и запущен. При наличии локального ml-server в профиль достаточно передать его ключ через `ML_API_KEY` или файл `ml_api_key`. Для другого OpenAI-совместимого сервиса задайте его `ML_BASE_URL`, `ML_CHAT_MODEL` и ключ. Для инструментов помощника сохраните отдельный служебный ключ `assistant_gateway_key`.

Запустите JAR assistant с `--spring.profiles.active=demo-chat` и параметрами доверенного хранилища сертификатов из раздела HTTPS. В веб-демо запустите Vite с `ASSISTANT_URL=http://127.0.0.1:8082` и `ASSISTANT_SESSION_AUTH=true`. Войдите тестовой учёткой и спросите «Как получить справку об обучении?» — этот запрос проходит через модель и инструмент поиска по документам. Обычное приветствие обслуживается коротким маршрутом без модели.
