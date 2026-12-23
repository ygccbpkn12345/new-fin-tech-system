import { request } from "./lib/http.mjs";
import type {
  Page,
  MarketStock,
  MarketSync,
  Stock,
  Task,
  Report,
  Reflection,
  Conversation,
  Message,
  ChatTurn,
  FetchJob,
  Dataset,
  DataRows,
  Settings,
  Algorithm,
} from "./types";
const prefix = "/api/v1";
export function key() {
  return crypto.randomUUID();
}
export function call<T>(path: string, options: RequestInit = {}): Promise<T> {
  return request(prefix + path, options) as Promise<T>;
}
function json(method: string, body: unknown, id?: string): RequestInit {
  return {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(id ? { "Idempotency-Key": id } : {}),
    },
    body: JSON.stringify(body),
  };
}
function query(params: Record<string, unknown>) {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params))
    if (v !== "" && v !== undefined && v !== null) q.set(k, String(v));
  return "?" + q.toString();
}
export const api = {
  finance: (code: string) =>
    call<import("./types").FinanceHistory>(
      "/financials/" + encodeURIComponent(code),
    ),
  reportPeriod: (code: string, period: string) =>
    call<import("./types").FinanceDetail>(
      "/financials/" +
        encodeURIComponent(code) +
        "/" +
        encodeURIComponent(period),
    ),
  company: (code: string) =>
    call<import("./types").CompanyDetail>(
      "/companies/" + encodeURIComponent(code),
    ),
  marketStocks: (keyword: string, page: number) =>
    call<Page<MarketStock> & { sync: MarketSync | null }>(
      "/market/stocks" + query({ keyword, page, size: 10 }),
    ),
  marketBars: (code: string) =>
    call<{ items: Record<string, string | number>[]; total: number }>(
      `/market/stocks/${encodeURIComponent(code)}/bars?size=250`,
    ),
  health: () =>
    call<{ status: string; dependencies: { name: string; status: string }[] }>(
      "/health",
    ),
  stocks: (params: Record<string, unknown> = {}) =>
    call<Page<Stock>>("/stocks" + query(params)),
  status: (code: string) =>
    call<Stock>(`/stocks/${encodeURIComponent(code)}/data-status`),
  dates: (code: string) =>
    call<{ stockCode: string; dates: string[]; count: number }>(
      `/stocks/${encodeURIComponent(code)}/available-dates`,
    ),
  start: (body: unknown, id: string) =>
    call<Task>("/analyses", json("POST", body, id)),
  task: (id: string) => call<Task>(`/analyses/${id}`),
  report: (id: string) => call<Report>(`/analyses/${id}/result`),
  reflection: (id: string) => call<Reflection>(`/analyses/${id}/reflection`),
  history: (params: Record<string, unknown>) =>
    call<Page<Task>>("/analyses" + query(params)),
  archiveAnalysis: (id: string) =>
    call<void>(`/analyses/${id}`, { method: "DELETE" }),
  conversations: (page = 1) =>
    call<Page<Conversation>>("/conversations" + query({ page, size: 100 })),
  conversation: (id: string) => call<Conversation>(`/conversations/${id}`),
  newConversation: (title = "新会话") =>
    call<Conversation>("/conversations", json("POST", { title })),
  rename: (id: string, title: string) =>
    call<Conversation>(`/conversations/${id}`, json("PATCH", { title })),
  archiveConversation: (id: string) =>
    call<void>(`/conversations/${id}`, { method: "DELETE" }),
  messages: (id: string, page = 1) =>
    call<Page<Message>>(
      `/conversations/${id}/messages` + query({ page, size: 100 }),
    ),
  send: (id: string, message: string, clientMessageId: string) =>
    call<ChatTurn>(
      `/conversations/${id}/messages`,
      json("POST", { message, clientMessageId }),
    ),
  fetch: (body: unknown, id: string) =>
    call<FetchJob>("/data/fetch-jobs", json("POST", body, id)),
  fetchJob: (id: string) => call<FetchJob>(`/data/fetch-jobs/${id}`),
  fetchJobs: (params: Record<string, unknown> = {}) =>
    call<Page<FetchJob>>("/data/fetch-jobs" + query(params)),
  datasets: (params: Record<string, unknown> = {}) =>
    call<Page<Dataset>>("/data/datasets" + query(params)),
  dataRows: (
    code: string,
    type: string,
    params: Record<string, unknown> = {},
  ) =>
    call<DataRows>(
      `/data/datasets/${encodeURIComponent(code)}/${encodeURIComponent(type)}/rows` +
        query(params),
    ),
  upload: (form: FormData, id: string) =>
    call<{ dataStatus: Stock; fileName: string }>("/data/uploads", {
      method: "POST",
      headers: { "Idempotency-Key": id },
      body: form,
    }),
  settings: () => call<Settings>("/settings"),
  saveSettings: (body: unknown) =>
    call<Settings>("/settings", json("PATCH", body)),
  algorithms: () => call<{ items: Algorithm[] }>("/algorithms"),
  localTools: () =>
    call<{
      items: {
        name: string;
        description: string;
        requiredParameters: string[];
      }[];
    }>("/algorithms/local-tools"),
  saveAlgorithm: (body: Algorithm, editing = false) =>
    call<Algorithm>(
      editing ? `/algorithms/${encodeURIComponent(body.name)}` : "/algorithms",
      json(editing ? "PUT" : "POST", body),
    ),
  deleteAlgorithm: (name: string) =>
    call<void>(`/algorithms/${encodeURIComponent(name)}`, { method: "DELETE" }),
};
export function errorText(e: unknown) {
  if (e instanceof Error) {
    const id = "requestId" in e ? String(e.requestId) : "";
    return e.message + (id ? `（请求 ${id}）` : "");
  }
  return "请求失败";
}
