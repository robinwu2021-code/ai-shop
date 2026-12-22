/**
 * /checkout/v1 的客户端（near-pay）。响应体是 {code, message, data, requestId}，状态码是真的（安全规范 §5.2）。
 * 静态码建单是例外：走 ai-shop 的 /public/standee/order（同域名，nginx 分流），先有门店订单再收款。
 */

export interface SessionView {
  payOrderNo: string;
  payeeName: string;
  storeName: string;
  amountMinor: number;
  currency: string;
  currencyScale: number | null;
  market: string | null;
  status: "OPEN" | "PAYING" | "DONE";
  payMethods: string[];
  expireAt: number;
  /** 收款说明（付款链接上商家填的那句） */
  subject?: string | null;
}

export interface CodeView {
  payeeName: string;
  storeName: string;
  kind: string;
  tableRef: string | null;
  currency: string;
  currencyScale: number | null;
  market: string | null;
  singleLimitMinor: number;
}

export interface Issued {
  payOrderNo: string;
  token: string;
  expireAt: number;
}

export interface StartResult {
  payOrderNo: string;
  outTradeNo: string;
  payChannel: string;
  payParams: Record<string, string>;
}

export type Outcome = "SUCCEEDED" | "PROCESSING" | "FAILED";

/** tradeNoSuffix：成功时渠道交易号后 6 位，给顾客与店员对账 */
export interface ResultView {
  result: Outcome;
  tradeNoSuffix?: string | null;
}

/** 失效（404 / 410）与其它错误分开：前者整页换成「链接已失效」，后者原地提示 */
export class ApiError extends Error {
  constructor(readonly status: number, readonly code: number | null, message: string) {
    super(message);
  }

  get gone(): boolean {
    return this.status === 404 || this.status === 410;
  }
}

const BASE = "/checkout/v1";
/** ai-shop 的立牌建单（TDD-门店立牌先建单后收款 §5） */
const STANDEE = "/public/standee";

async function call<T>(method: "GET" | "POST", path: string, body?: unknown, base = BASE): Promise<T> {
  let res: Response;
  try {
    res = await fetch(base + path, {
      method,
      headers: body === undefined ? undefined : { "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
      credentials: "same-origin",
      cache: "no-store",
      referrerPolicy: "no-referrer",
    });
  } catch {
    throw new ApiError(0, null, "network");
  }
  let json: { code?: number; message?: string; data?: T } = {};
  try {
    json = await res.json();
  } catch {
    // 非 JSON（nginx 错误页之类）按状态码处理
  }
  // 业务码不是 0 也是失败：ai-shop 的入参校验回 200 + 业务码，不能当成功往下走
  if (!res.ok || (typeof json.code === "number" && json.code !== 0)) {
    throw new ApiError(res.status, json.code ?? null, json.message ?? "");
  }
  return json.data as T;
}

const seg = (s: string) => encodeURIComponent(s);

export const api = {
  session: (token: string) => call<SessionView>("GET", `/sessions/${seg(token)}`),
  pay: (token: string, payMethod: string, payerOpenId?: string, payerAppId?: string) =>
    call<StartResult>("POST", `/sessions/${seg(token)}/pay`, { payMethod, payerOpenId, payerAppId }),
  result: (token: string) => call<ResultView>("GET", `/sessions/${seg(token)}/result`),
  code: (qrCode: string) => call<CodeView>("GET", `/codes/${seg(qrCode)}`),
  /**
   * 静态码建单：ai-shop 先建快捷支付门店订单再向 near-pay 要付款会话，回来的令牌照旧走 /sessions。
   * ai-shop 不可用就不收款（不回退到 near-pay 的 /codes/{code}/orders —— 那条只建支付单、没有门店订单）。
   * @param requestNo 同一次付款重试不变（8–64 位字母数字下划线短横线）
   */
  standeeOrder: async (qrCode: string, amountMinor: number, requestNo: string) => {
    const v = await call<Issued | undefined>("POST", "/order", { code: qrCode, amountMinor, requestNo }, STANDEE);
    // 分流没配好时这里会拿到静态页（200、不是 JSON）：没有令牌就不能往下走
    if (typeof v?.token !== "string" || !v.token || typeof v.payOrderNo !== "string") throw new ApiError(0, null, "");
    return v;
  },
};

/** 建单请求号：`qr-` + 32 位十六进制随机数 */
export function newRequestNo(win: Window): string {
  const bytes = win.crypto.getRandomValues(new Uint8Array(16));
  return "qr-" + Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}
