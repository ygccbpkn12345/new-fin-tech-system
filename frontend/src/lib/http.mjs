export class ApiError extends Error {
  constructor(status, code, message, requestId = "") {
    super(message);
    this.status = status;
    this.code = code;
    this.requestId = requestId;
  }
}
/** @param {string} url @param {RequestInit} [options] */
export async function request(url, options = {}) {
  const response = await fetch(url, options);
  if (response.status === 204) return undefined;
  let body;
  try {
    body = await response.json();
  } catch {
    throw new ApiError(
      response.status,
      "INVALID_RESPONSE",
      "服务返回了无效响应",
    );
  }
  if (!response.ok || body.code !== "OK")
    throw new ApiError(
      response.status,
      body.code || "REQUEST_FAILED",
      body.message || "请求失败",
      body.requestId || "",
    );
  return body.data;
}
