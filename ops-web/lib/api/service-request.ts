// 旁路服务（OpsKit 审批、near-pay 支付）的请求骨架：请求头、超时、204。不重试。
// 响应与错误各服务格式不同，由调用方解析。
// 不放 lib/api/https：那里受 shop openapi 对账闸门约束，而这些端点不属于 shop。

export interface ServiceClientOptions {
  baseUrl?: string;
  fetcher?: typeof fetch;
  getToken?: () => string | null | undefined;
  locale?: () => string;
  timeoutMs?: number;
}

export interface ServiceRequest {
  method: string;
  url: string;
  /** JSON 请求体 */
  body?: unknown;
  /** 表单上传，与 body 二选一；不设 Content-Type，边界由浏览器写 */
  form?: FormData;
  accept?: string;
}

export interface ServiceErrors {
  /** 非 2xx 响应 → 要抛的错误 */
  fromResponse(res: Response): Promise<Error>;
  timeout(): Error;
}

/** 超时覆盖到读完响应体为止，所以成功响应也在这里面读（`read`）。 */
export function createServiceRequest(opts: ServiceClientOptions, errors: ServiceErrors) {
  const fetcher = opts.fetcher ?? ((...a: Parameters<typeof fetch>) => fetch(...a));
  const timeoutMs = opts.timeoutMs ?? 15000;

  return async function send<T>(req: ServiceRequest, read: (res: Response) => Promise<T>): Promise<T> {
    const token = opts.getToken?.();
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const res = await fetcher(req.url, {
        method: req.method,
        credentials: "same-origin",
        cache: "no-store",
        signal: controller.signal,
        headers: {
          Accept: req.accept ?? "application/json",
          ...(req.body !== undefined ? { "Content-Type": "application/json" } : {}),
          ...(token ? { Authorization: `Bearer ${token}` } : {}),
          ...(opts.locale ? { "Accept-Language": opts.locale() } : {}),
        },
        ...(req.form ? { body: req.form } : req.body !== undefined ? { body: JSON.stringify(req.body) } : {}),
      });
      if (!res.ok) throw await errors.fromResponse(res);
      if (res.status === 204) return undefined as T;
      return await read(res);
    } catch (e) {
      if (controller.signal.aborted) throw errors.timeout();
      throw e;
    } finally {
      clearTimeout(timer);
    }
  };
}
