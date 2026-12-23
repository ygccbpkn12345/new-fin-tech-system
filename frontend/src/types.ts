export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}
export interface Stock {
  stockCode: string;
  stockName: string;
  available: boolean;
  recommended: boolean;
  missing: string[];
  message: string;
  hasTechnicalData: boolean;
  hasNewsData: boolean;
  hasFundamentalData: boolean;
  hasResultData: boolean;
  hasTrainMemory: boolean;
  hasTestMemory: boolean;
}
export interface Module {
  module: string;
  status: string;
  completedAt: string | null;
  result: Record<string, unknown> | null;
}
export interface Task {
  analysisId: string;
  stockCode: string;
  stockName: string;
  analysisDate: string;
  dataSource: string;
  analysisMode: "unknown" | "mock" | "model";
  status: string;
  progress: number | null;
  currentNode: string | null;
  modules: Module[];
  reflectionStatus: string;
  resultAvailable: boolean;
  errorCode: string | null;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
}
export interface AnalystReport {
  module: string;
  name: string;
  status: string;
  signal: string;
  confidence: number | null;
  routeWeight: number | null;
  summary: string | null;
  report: string | null;
}
export interface Report {
  analysisId: string;
  analysisMode: "mock" | "model";
  analysisDate: string;
  stockCode: string;
  stock: {
    stockName: string;
    currentPrice: number | null;
    changePercent: number | null;
  };
  chartData: {
    date: string;
    price: number;
    ma5: number | null;
    ma10: number | null;
    volume: number | null;
  }[];
  analysts: AnalystReport[];
  routerWeights: { module: string; finalWeight: number | null }[];
  managerDecision: { summary: string | null; rawText: string | null };
  riskAssessment: {
    summary: string | null;
    rawText: string | null;
    keyRisks: string[];
  };
  finalDecision: {
    action: string;
    positionRatio: number | null;
    confidence: number | null;
    confidenceSource: string;
    coreReason: string | null;
    keyRisks: string[];
    rawText: string | null;
  };
  warnings: string[];
}
export interface Reflection {
  analysisId: string;
  status: string;
  reason: string | null;
  content: {
    summary: string;
    fullText: string;
    roleReflections: { role: string; content: string }[];
  } | null;
  environmentSimulation: {
    outcomeDescription: string | null;
    isForwardValidation: false;
  } | null;
  errorMessage: string | null;
}
export interface Conversation {
  conversationId: string;
  title: string;
  messageCount: number;
  runtimeState: string;
  canContinue: boolean;
  pendingTool: string | null;
  missingParameters: string[];
  awaitingConfirmation: boolean;
  latestAnalysisId: string | null;
  updatedAt: string;
}
export interface Message {
  messageId: string;
  sequence: number;
  role: "user" | "assistant" | "tool";
  type: string;
  content: string;
  analysisId: string | null;
  missingParameters: string[];
  result: {
    tool: string;
    status: string;
    summary: string;
    data: Record<string, unknown>;
    actions: {
      type: string;
      label: string;
      target: string | null;
      value: string | null;
    }[];
  } | null;
  createdAt: string;
}
export interface ChatTurn {
  conversationId: string;
  clientMessageId: string;
  replayed: boolean;
  messages: Message[];
  state: Conversation;
}
export interface FetchJob {
  jobId: string;
  stockCode: string;
  dataSource: string;
  startDate: string;
  endDate: string;
  createdAt: string;
  updatedAt: string;
  status: string;
  errorMessage: string | null;
  result: {
    message: string;
    marketRowCount: number;
    latestDate: string | null;
    failedModules: string[];
    dataStatus: Stock;
    modules: Record<
      string,
      { status: string; count: number | null; message: string | null }
    >;
  } | null;
}
export interface Dataset {
  recentQuotes?: Record<string, string>[];
  stockCode: string;
  dataType: string;
  label: string;
  fileName: string;
  sizeBytes: number;
  rowCount: number | null;
  dateFrom: string | null;
  dateTo: string | null;
  updatedAt: string;
  errorMessage: string | null;
}
export interface DataRows extends Page<Record<string, string>> {
  stockCode: string;
  dataType: string;
  columns: string[];
}
export interface Settings {
  llmConfig: {
    baseUrl: string;
    quickThinkLlm: string;
    deepThinkLlm: string;
    timeout: number;
    maxRetries: number;
    apiKeyConfigured: boolean;
    maskedApiKey: string | null;
  };
  dataConfig: {
    dataSource: string;
    crawlUrl: string;
    dataDir: string;
    dataCache: string;
    resultDir: string;
    tushareTokenConfigured: boolean;
    maskedTushareToken: string | null;
  };
}
export interface Algorithm {
  name: string;
  description: string;
  requiredParameters?: string[];
  kind: "python" | "http";
  localTool?: string | null;
  http?: {
    url: string;
    method?: string;
    timeoutSeconds?: number;
    requestMapping?: Record<string, string>;
    responseMapping?: Record<string, string>;
    summaryField?: string | null;
  } | null;
}

export interface MarketStock {
  stockCode: string;
  stockName: string;
  exchange: string;
  recentQuotes: { date: string; close: number }[];
  updatedAt: string | null;
  errorMessage: string | null;
}
export interface MarketSync {
  state: string;
  startedAt: string;
  finishedAt: string | null;
  total: number;
  processed: number;
  failures: number;
  writtenRows: number;
  latestDay: string | null;
}

export interface CompanyDetail {
  profile: {
    code: string;
    ticker: string;
    exchange: string;
    name: string;
    business: string;
    sector: string;
    industry: string;
    segment: string;
    csrc: string | null;
    listed: string | null;
    founded: string | null;
    province: string | null;
    details: Record<string, string | null>;
    updatedAt: string;
  };
  peers: { code: string; name: string }[];
  sync: {
    state: string;
    finishedAt: string | null;
    changed: number;
    failed: number;
    total: number;
    processed: number;
  } | null;
}

export type FinanceSummary = {
  code: string;
  name: string;
  period: string;
  orgType: string;
  currency: string;
  notice: string | null;
  revised: string | null;
  metrics: Record<string, number | null>;
};
export type FinanceHistory = {
  segment: string;
  history: FinanceSummary[];
  sync: CompanyDetail["sync"];
};
export type Statement = Record<string, number | string>;
export type FinanceDetail = {
  balance: Statement;
  income: Statement;
  cash: Statement;
  peers: FinanceSummary[];
  synced: string;
};
