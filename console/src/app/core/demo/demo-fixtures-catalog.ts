import { IntegrationCatalogView } from '../../features/mcp/key-wizard/key-wizard.model';

export const INITIAL_CATALOG: IntegrationCatalogView[] = [
  {
    integration: {
      id: 'rasp',
      title: 'Расписание ТПУ',
      scopes: [
        {
          name: 'rasp.read',
          title: 'Расписание (чтение)',
          description: 'Поиск занятий, сессий, расписания аудиторий и преподавателей',
        },
      ],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: ['rasp_find'],
    },
    tools: [
      {
        name: 'rasp_find',
        scope: 'rasp.read',
        kind: 'read',
        sensitivity: 'public',
        description: 'Поиск расписания пар и сессий по группам и преподавателям',
        enabled: true,
        cacheTtlSeconds: 300,
        timeoutMs: 3000,
        ratePerMinute: 60,
      },
    ],
  },
  {
    integration: {
      id: 'docs',
      title: 'База знаний ТПУ',
      scopes: [
        {
          name: 'docs.read',
          title: 'База знаний ТПУ (чтение)',
          description: 'Поиск по общей базе знаний ТПУ: help.tpu.ru, tpu.ru, devdocs.tpu.ru',
        },
      ],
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
        ratePerMinute: 40,
      },
    ],
  },
  {
    integration: {
      id: 'academic',
      title: 'Свои учебные данные',
      scopes: [
        {
          name: 'academic.read',
          title: 'Свои учебные данные',
          description: 'Личные учебные данные ТПУ',
        },
      ],
      enabled: true,
      health: { status: 'UP' },
      missingSecrets: [],
      tools: [],
    },
    tools: [],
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
  {
    integration: {
      id: 'auth',
      title: 'API авторизации ТПУ',
      scopes: [
        {
          name: 'auth.read',
          title: 'Профиль пользователя (чтение)',
          description: 'Данные вошедшего в ТПУ пользователя',
        },
      ],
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
        fields: [
          { name: 'fullName', sensitivity: 'personal' },
          { name: 'email', sensitivity: 'sensitive' },
        ],
      },
    ],
  },
];
