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
