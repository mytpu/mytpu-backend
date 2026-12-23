# Заявка в форму № 15 ТПУ (Bitrix24)

Статус: реализовано в ветках `feat/bitrix-ticket-form` (identity + Caddy) и `feat/bitrix-ticket-form`
(web), веба и бэка — PR/релиз по команде владельца. Не проверено в живом браузере.

## Цель
Из карточки «Заявка» в чате помощника открыть popup-форму № 15 ТПУ (`crm-office.tpu.ru`), предзаполнив
скрытые параметры пользователя (`corp_login`, `sotrudnik_id`, `corp_email`, `phone`, `app_id`) и видимые
поля темы/текста. Отправляет заявку человек кнопкой «Отправить» — ассистент/шлюз её не создают.

## Решения
- `sotrudnik_id` = OAuth `user_id` (решение владельца 23.12.2026; академический `student_id` из `info-study` не используем).
- `app_id` = константа `mytpu`.
- `corp_login` = логин студента: identity читает `login` из профиля ТПУ `/user` (раньше терялся), отдаёт его
  в `/api/auth/me` и в веб `Viewer.login`. Нет поля — не передаём.
- `phone` = заглушка пустая (пустые значения не передаются — `delete form.getProperties()[key]` по инструкции ТПУ).
- `app_id` передаётся всегда; `corp_email` из `Viewer.email`, если не пуст.
- Коды видимых полей взяты из живого лоадера 23.12.2026: `DYNAMIC_1152_TITLE` («Тема обращения»),
  `DYNAMIC_1152_UF_CRM_32_COMMENTS` («Текст обращения»). Если на форме они не предзаполнятся — поведение
  всё равно корректное: форма откроется пустой, пользователь введёт сам.
- Лоадер `https://crm-office.tpu.ru/upload/crm/form/loader_15_6p7pd6.js` вставляется в DOM один раз
  (guard-флаг), атрибуты `data-b24-form="click/15/6p7pd6"`, `data-skip-moving`; рядом в том же контейнере —
  скрытая служебная кнопка (виджет вешает клик на следующую за скриптом кнопку). Клик откладывается до
  `data-b24-loaded` на скрипте (обработчик вешается после загрузки `app.bundle.js`, событие `load` лоадера
  приходит раньше); контейнер не прячется через `hidden`; ошибка загрузки показывается через `onError`.
- Обработчик `b24:form:show` регистрируется до лоадера (флаг на `window`); применяет поля только к форме
  `identification.id === 15`, пустые значения удаляет.
- CSP веба добавляет `https://crm-office.tpu.ru` в `script-src`, `style-src`, `font-src`, `img-src`,
  `connect-src`, `frame-src`, `form-action`. В `script-src` также `'unsafe-eval'`: `app.bundle.js` Bitrix24
  компилирует Vue-шаблоны через `new Function`, и без `'unsafe-eval'` форма не строится —
  `#b24-<id> .b24-form-wrapper` не находится, `IntersectionObserver.observe(null)` падает
  (`parameter 1 is not of type 'Element'`). Проверено локальным headless Chrome: с `'unsafe-eval'` форма открывается.

## Проверка
- Бэк: `mvn -pl services/identity -am test` — 25/25 (новый тест `readsLoginFromProfileWhenPresent`).
- Веб: `npm test` — 32/32 (новый `tests/b24.test.ts`), `npm run build`, `npm run lint` (0 errors, 1 существующее предупреждение).
- `bash -n deploy/tpu-server/{render-caddyfile.sh,smoke-routes.sh}`; smoke-маршруты дополнены проверками CSP
  для хоста формы; полноценный прогон `deploy/tpu-server/smoke-routes.sh` с установленным Caddy — на владельце/ВМ.
- На ВМ после релиза: обновить `/usr/local/lib/mytpu/render-caddyfile.sh` из main, `sudo /usr/local/bin/mytpu-update.sh --config`,
  проверить `Content-Security-Policy` (есть `crm-office.tpu.ru`), затем в браузере под аккаунтом ТПУ открыть карточку
  «Заявка» → «Открыть форму ТПУ»: попап открывается, поля подставлены, отправка — вручную.

## Non-goals / открытые вопросы
- Автоотправка (REST/webhook) — не делаем: API/webhook у нас нет.
- Как узнать результат отправки (событие/номер) — не решаем; пользователь видит результат в самой форме.
- Реальную заявку не отправлять до отдельной команды владельца.
