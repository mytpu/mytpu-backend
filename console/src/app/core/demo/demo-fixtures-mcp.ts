import { IntegrationView, ToolView } from '../../features/mcp/integrations/integrations.model';
import { ModeView } from '../../features/mcp/mode/mode.model';
import { CallRow } from '../../features/mcp/audit/audit.model';
import { AdminRow } from '../../features/mcp/admin-audit/admin-audit.model';

export const INITIAL_INTEGRATIONS: IntegrationView[] = [
  {
    integration: {
      id: 'rasp',
      title: 'Расписание ТПУ',
      scopes: [{ name: 'rasp.read', title: 'Расписание (чтение)', description: 'Расписание занятий и сессий' }],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: ['rasp.day', 'rasp.week', 'rasp.find'],
    },
    tools: [
      {
        name: 'rasp.day',
        scope: 'rasp.read',
        kind: 'read',
        sensitivity: 'public',
        description: 'Пары учебной группы на день',
        enabled: true,
        cacheTtlSeconds: 300,
        timeoutMs: 2000,
        ratePerMinute: 120,
        override: null,
      },
      {
        name: 'rasp.week',
        scope: 'rasp.read',
        kind: 'read',
        sensitivity: 'public',
        description: 'Пары группы на неделю. Свои значения перекрывают application.yml и доходят за 30 с.',
        enabled: true,
        cacheTtlSeconds: 600,
        timeoutMs: 4000,
        ratePerMinute: 60,
        override: { cacheTtlMs: 600000, timeoutMs: 4000, ratePerMinute: 60 },
      },
      {
        name: 'rasp.find',
        scope: 'rasp.read',
        kind: 'read',
        sensitivity: 'public',
        description: 'Поиск аудиторий, корпусов и преподавателей',
        enabled: true,
        cacheTtlSeconds: 1800,
        timeoutMs: 3000,
        ratePerMinute: 60,
        override: null,
      },
    ],
  },
  {
    integration: {
      id: 'docs',
      title: 'База знаний ТПУ',
      scopes: [{ name: 'docs.read', title: 'База знаний ТПУ (чтение)', description: 'Поиск по общей базе знаний ТПУ: help.tpu.ru, tpu.ru, devdocs.tpu.ru' }],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: ['docs_search'],
    },
    tools: [
      {
        name: 'docs_search',
        scope: 'docs.read',
        kind: 'read',
        sensitivity: 'public',
        description: 'Гибридный семантический поиск по общей базе знаний ТПУ',
        enabled: true,
        cacheTtlSeconds: 120,
        timeoutMs: 4000,
        ratePerMinute: 60,
        override: null,
      },
    ],
  },
  {
    integration: {
      id: 'auth',
      title: 'API авторизации ТПУ',
      scopes: [{ name: 'auth.read', title: 'Профиль пользователя (чтение)', description: 'Данные вошедшего в ТПУ пользователя' }],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: ['auth_user'],
    },
    tools: [
      {
        name: 'auth_user',
        scope: 'auth.read',
        kind: 'read',
        sensitivity: 'personal',
        description: 'Профиль вошедшего через ТПУ пользователя',
        enabled: true,
        cacheTtlSeconds: 0,
        timeoutMs: 3000,
        ratePerMinute: 30,
        override: null,
        fields: [
          { name: 'fullName', sensitivity: 'personal' },
          { name: 'email', sensitivity: 'sensitive' },
        ],
        outputFields: [
          { name: 'userId', sensitivity: 'public' },
          { name: 'lichnostId', sensitivity: 'public' },
          { name: 'fullName', sensitivity: 'personal' },
          { name: 'email', sensitivity: 'sensitive' },
        ],
      },
    ],
  },
  {
    integration: {
      id: 'academic',
      title: 'Свои учебные данные',
      scopes: [{ name: 'academic.read', title: 'Свои учебные данные', description: 'Личные учебные данные ТПУ' }],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: [],
    },
    tools: [],
    outputFields: [
      { name: 'grades', sensitivity: 'personal' },
      { name: 'absences', sensitivity: 'personal' },
    ],
  },
  {
    integration: {
      id: 'connectors',
      title: 'Коннекторы из консоли',
      scopes: [],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: [],
    },
    tools: [],
  },
];

export const INITIAL_MODE: ModeView = {
  mode: 'normal',
  reason: 'запуск',
  updatedAt: new Date(Date.now() - 3600000 * 24).toISOString(),
};

export const INITIAL_CALLS: CallRow[] = [
  { id: 107, at: new Date(Date.now() - 1000 * 42).toISOString(), requestId: 'req_107', clientId: 'Бот «Помоги мне»', channel: 'mcp', tool: 'docs_search', argsHash: 'a91f…7c2e', outcome: 'failed', errorCode: 'таймаут rag', cacheHit: false, durationMs: 3000 },
  { id: 106, at: new Date(Date.now() - 1000 * 65).toISOString(), requestId: 'req_106', clientId: 'Claude Code — деканат', channel: 'mcp', tool: 'rasp.week', argsHash: '04bd…e1a9', outcome: 'failed', errorCode: 'rasp.tpu.ru ответил 502', cacheHit: false, durationMs: 812 },
  { id: 105, at: new Date(Date.now() - 1000 * 180).toISOString(), requestId: 'req_105', clientId: 'Сайт «Мой ТПУ»', channel: 'mcp', tool: 'rasp.day', argsHash: 'c3d0…55f1', outcome: 'denied', errorCode: 'лимит ключа', cacheHit: false, durationMs: 2 },
  { id: 104, at: new Date(Date.now() - 1000 * 300).toISOString(), requestId: 'req_104', clientId: 'Бот «Помоги мне»', channel: 'mcp', tool: 'help.create', argsHash: '77e2…0b4d', outcome: 'denied', errorCode: 'нет ключа help.tpu.ru', cacheHit: false, durationMs: 1 },
  { id: 103, at: new Date(Date.now() - 1000 * 540).toISOString(), requestId: 'req_103', clientId: 'Мобильное приложение', channel: 'mcp', tool: 'lms.deadlines', argsHash: '5ab9…d310', outcome: 'failed', errorCode: 'таймаут lms.tpu.ru', cacheHit: false, durationMs: 5000 },
  { id: 102, at: new Date(Date.now() - 1000 * 920).toISOString(), requestId: 'req_102', clientId: 'Claude Code — деканат', channel: 'mcp', tool: 'devdocs.search', argsHash: 'e8c4…9a02', outcome: 'failed', errorCode: 'ответ не JSON', cacheHit: false, durationMs: 340 },
  { id: 100, at: new Date(Date.now() - 1000 * 1800).toISOString(), requestId: 'req_100', clientId: 'Сайт «Мой ТПУ»', channel: 'mcp', tool: 'rasp.day', argsHash: '8b22…aa31', outcome: 'ok', errorCode: '', cacheHit: true, durationMs: 4 },
  { id: 99, at: new Date(Date.now() - 1000 * 2100).toISOString(), requestId: 'req_99', clientId: 'Бот «Помоги мне»', channel: 'mcp', tool: 'docs_search', argsHash: 'f412…63d0', outcome: 'ok', errorCode: '', cacheHit: false, durationMs: 410 },
  { id: 98, at: new Date(Date.now() - 1000 * 2500).toISOString(), requestId: 'req_98', clientId: 'Мобильное приложение', channel: 'mcp', tool: 'rasp.week', argsHash: '39a1…cc7b', outcome: 'ok', errorCode: '', cacheHit: true, durationMs: 2 },
];

export const INITIAL_ADMIN_AUDIT: AdminRow[] = [
  { id: 34, at: new Date(Date.now() - 60000 * 4).toISOString(), actorId: 'cli_85ab1a64281b4351', actorOwner: 'console-admin', action: 'rag.post', objectType: 'rag', objectId: '/playground', before: JSON.stringify({ query: 'бассейн политехник', access: 'public' }), after: JSON.stringify({ status: 200, answer: { found: false, reason: 'below_soft_threshold', candidates: Array.from({ length: 30 }, (_, i) => ({ rrf: 0.03 - i / 1000, path: `Раздел ${i + 1}`, place: i + 1, similarity: 0.84 - i / 200 })) } }) },
  { id: 33, at: new Date(Date.now() - 60000 * 25).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'rag.put', objectType: 'rag', objectId: '/sources/12/state', before: JSON.stringify({ enabled: false }), after: JSON.stringify({ status: 200, answer: { id: 12, enabled: false } }) },
  { id: 32, at: new Date(Date.now() - 60000 * 40).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'rag.post', objectType: 'rag', objectId: '/sources/page', before: JSON.stringify({ url: 'https://tpu.ru/university/sport/pool' }), after: JSON.stringify({ status: 502, answer: { error: 'page_fetch_failed' } }) },
  { id: 31, at: new Date(Date.now() - 60000 * 70).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'connector.publish', objectType: 'connector', objectId: 'library-catalog', before: JSON.stringify({ version: '2' }), after: JSON.stringify({ version: 3 }) },
  { id: 30, at: new Date(Date.now() - 60000 * 90).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'connector.secret.set', objectType: 'connector', objectId: 'library-catalog', before: JSON.stringify({ secret: 'api_token', set: false }), after: JSON.stringify({ secret: 'api_token', set: true }) },
  { id: 29, at: new Date(Date.now() - 3600000 * 3).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'key.permissions', objectType: 'key', objectId: 'cli_2b9e04d1', before: JSON.stringify({ owner: 'Бот «Помоги мне»', scopes: ['rasp.read'], rateLimits: { 'rasp.day': 60 }, readOnly: true, updatedAt: '2026-11-01T10:00:00Z' }), after: JSON.stringify({ owner: 'Бот «Помоги мне»', scopes: ['rasp.read', 'docs.read'], rateLimits: { 'rasp.day': 120 }, readOnly: true, updatedAt: '2026-11-07T10:00:00Z' }) },
  { id: 28, at: new Date(Date.now() - 3600000 * 5).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'key.revoke', objectType: 'key', objectId: 'cli_9d01aa77', before: JSON.stringify({ owner: 'Тестовый ключ', enabled: true }), after: JSON.stringify({ owner: 'Тестовый ключ', enabled: false }) },
  { id: 27, at: new Date(Date.now() - 3600000 * 6).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'key_request.reject', objectType: 'key_request', objectId: '41', before: JSON.stringify({ status: 'pending', requester: 'Петров П. П.' }), after: JSON.stringify({ status: 'rejected', requester: 'Петров П. П.', rejectReason: 'нет обоснования доступа к ЛК' }) },
  { id: 26, at: new Date(Date.now() - 3600000 * 8).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'key.create', objectType: 'key', objectId: 'cli_51fe0c3a', before: null, after: JSON.stringify({ owner: 'Сайт «Мой ТПУ»', kind: 'server', scopes: ['rasp.read', 'docs.read'], networks: ['10.20.0.0/16'] }) },
  { id: 25, at: new Date(Date.now() - 3600000 * 12).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'integration.state', objectType: 'integration', objectId: 'moodle', before: JSON.stringify({ enabled: true }), after: JSON.stringify({ enabled: false, reason: 'обновление Moodle до 4.5' }) },
  { id: 24, at: new Date(Date.now() - 3600000 * 18).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'mode.set', objectType: 'mode', objectId: 'mode', before: JSON.stringify({ mode: 'read_only' }), after: JSON.stringify({ mode: 'normal', reason: 'работы завершены' }) },
  { id: 23, at: new Date(Date.now() - 3600000 * 20).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'mode.set', objectType: 'mode', objectId: 'mode', before: JSON.stringify({ mode: 'normal' }), after: JSON.stringify({ mode: 'internal_only', reason: 'сбой выдачи токенов oauth.tpu.ru' }) },
  { id: 22, at: new Date(Date.now() - 3600000 * 28).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'tool.state', objectType: 'tool', objectId: 'help.reply', before: JSON.stringify({ enabled: true }), after: JSON.stringify({ enabled: false, reason: 'технические работы' }) },
  { id: 21, at: new Date(Date.now() - 3600000 * 32).toISOString(), actorId: 'adm_7f3a', actorOwner: 'Демидов А. В.', action: 'tool.limits', objectType: 'tool', objectId: 'rasp.week', before: JSON.stringify({ cacheTtlMs: 300000, timeoutMs: 3000 }), after: JSON.stringify({ cacheTtlMs: 600000, timeoutMs: 4000, ratePerMinute: 60 }) },
  { id: 20, at: new Date(Date.now() - 3600000 * 48).toISOString(), actorId: 'adm_1c0b', actorOwner: 'Иванов И. И.', action: 'mode.set', objectType: 'mode', objectId: 'mode', before: JSON.stringify({ mode: 'normal' }), after: JSON.stringify({ mode: 'normal', reason: 'запуск' }) },
];
