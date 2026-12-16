export interface EvalQuestionItem {
  id?: number;
  question: string;
  expectedUrls: string[];
  hasAnswer: boolean;
  note?: string | null;
}

export interface EvalRunItem {
  id: number;
  at: string;
  questions: number;
  hit3: number;
  hit5: number;
  falseFound: number;
}

export interface AssistantEvalQuestion {
  id: string;
  question: string;
  intent: string | null;
  tool: string | null;
  args: Record<string, string>;
  mustContain: string[];
  source: string | null;
  directOk: boolean;
  trap: string | null;
}

export interface AssistantEvalQuestionsResponse {
  questions: AssistantEvalQuestion[];
  total: number;
}

export interface AssistantEvalImportResult {
  added: number;
  total: number;
}

export type AssistantEvalRunStatus = 'running' | 'done' | 'failed';

export interface AssistantEvalRunSummary {
  id: number;
  at: string;
  finishedAt: string | null;
  status: AssistantEvalRunStatus;
  total: number;
  errors: number | null;
  toolRate: number | null;
  argsRate: number | null;
  answerRate: number | null;
  directRate: number | null;
  averageMillis: number | null;
  p95Millis: number | null;
  toolThresholdMet: boolean | null;
  answerThresholdMet: boolean | null;
  directThresholdMet: boolean | null;
  promptTokens: number | null;
  completionTokens: number | null;
  costConfigured: boolean | null;
  estimatedCost: number | null;
}

export interface AssistantEvalCall {
  tool: string;
  arguments: Record<string, unknown>;
}

export interface AssistantEvalRow {
  question: AssistantEvalQuestion;
  answer: string | null;
  outcome: string;
  calls: AssistantEvalCall[];
  toolCorrect: boolean;
  argsChecked: boolean;
  argsCorrect: boolean;
  answerChecked: boolean;
  answerCorrect: boolean;
  direct: boolean;
  promptTokens: number;
  completionTokens: number;
  durationMillis: number;
  error: string | null;
}

export interface AssistantEvalReport {
  rows: AssistantEvalRow[];
  total: number;
  errors: number;
}

export interface AssistantEvalRunDetail {
  summary: AssistantEvalRunSummary;
  errorCode: string | null;
  report: AssistantEvalReport | null;
}
