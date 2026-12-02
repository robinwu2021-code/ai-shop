// 统一 API 错误类型（mock 与真实后端同抛此类）。code 对齐后端 ErrorCode（0=成功）。
export class ApiError extends Error {
  code: number;
  /** 后端随错误一起下发的机器可读细节（BizDetailedException 的 data），没有时为空 */
  data?: unknown;
  constructor(code: number, message: string, data?: unknown) {
    super(message);
    this.name = "ApiError";
    this.code = code;
    this.data = data;
  }
}

export function isApiError(e: unknown): e is ApiError {
  return e instanceof ApiError;
}
