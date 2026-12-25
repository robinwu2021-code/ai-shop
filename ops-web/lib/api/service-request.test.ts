// 审批与支付中心共用一份请求骨架。这里从两个客户端的入口断言，钉住各自的请求头、超时与错误提示。
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createOpsKitApi, OpsKitError } from "@/app/approvals/_api/client";
import { createPayOpsClient, PayOpsError } from "@/app/payment-center/_api/client";

type Fetch = typeof fetch;
const options = (fetcher: unknown) => ({ baseUrl: "/x", fetcher: fetcher as Fetch, getToken: () => "tok", locale: () => "zh-TW" });
const approvals = (fetcher: unknown) => createOpsKitApi(options(fetcher));
const pay = (fetcher: unknown) => createPayOpsClient(options(fetcher));
const replies = (body: BodyInit | null, init?: ResponseInit) => vi.fn(async (_url: string, _init: RequestInit) => new Response(body, init));
const failure = (p: Promise<unknown>) => p.then(() => { throw new Error("应当失败"); }, (e) => e);

const BASE_HEADERS = { Accept: "application/json", Authorization: "Bearer tok", "Accept-Language": "zh-TW" };

describe("发出的请求", () => {
  const sent = (f: ReturnType<typeof replies>) => {
    const { signal, ...init } = f.mock.calls[0]![1];
    expect(signal).toBeInstanceOf(AbortSignal);
    return init;
  };

  it("GET 不带 Content-Type，有请求体才带", async () => {
    for (const [make, get, post] of [
      [approvals, (c: any) => c.me(), (c: any) => c.withdraw("A1")],
      [pay, (c: any) => c.get("/a"), (c: any) => c.command("/a", {}, { idempotent: false })],
    ] as const) {
      const g = replies("{}"); await get(make(g));
      expect(sent(g)).toEqual({ method: "GET", credentials: "same-origin", cache: "no-store", headers: BASE_HEADERS });
      const p = replies("{}"); await post(make(p));
      expect(sent(p)).toEqual({ method: "POST", credentials: "same-origin", cache: "no-store", headers: { ...BASE_HEADERS, "Content-Type": "application/json" }, body: "{}" });
    }
  });

  it("没有令牌、没有界面语言时不带对应的头", async () => {
    const a = replies("{}"); await createOpsKitApi({ baseUrl: "/x", fetcher: a as unknown as Fetch }).me();
    const p = replies("{}"); await createPayOpsClient({ baseUrl: "/x", fetcher: p as unknown as Fetch }).get("/a");
    expect(sent(a).headers).toEqual({ Accept: "application/json" });
    expect(sent(p).headers).toEqual({ Accept: "application/json" });
  });

  it("支付的表单上传不带 Content-Type（边界由浏览器写），取文件换 Accept", async () => {
    const f = replies("{}"); await pay(f).upload("/a", {}, new File(["x"], "x.png"));
    expect(sent(f).headers).toEqual(BASE_HEADERS);
    expect(sent(f).body).toBeInstanceOf(FormData);
    const b = replies("x"); await pay(b).blob("/a", "image/png");
    expect(sent(b).headers).toEqual({ ...BASE_HEADERS, Accept: "image/png" });
  });
});

describe("响应", () => {
  it("204 是 undefined；空响应体审批当 undefined，支付当坏 JSON", async () => {
    expect(await approvals(replies(null, { status: 204 })).me()).toBeUndefined();
    expect(await pay(replies(null, { status: 204 })).get("/a")).toBeUndefined();
    expect(await approvals(replies("")).me()).toBeUndefined();
    expect(await failure(pay(replies("")).get("/a"))).toBeInstanceOf(SyntaxError);
  });

  it("错误体不是 JSON 时的提示；审批 401 有默认错误键", async () => {
    const a = await failure(approvals(replies("<html>", { status: 502, headers: { traceId: "t1" } })).me());
    expect(a).toBeInstanceOf(OpsKitError);
    expect(a).toMatchObject({ message: "HTTP 502", status: 502, key: undefined, traceId: "t1", fieldErrors: [] });
    expect(await failure(approvals(replies("", { status: 401 })).me())).toMatchObject({ status: 401, key: "opskit.auth.unauthenticated" });
    const p = await failure(pay(replies("<html>", { status: 502 })).get("/a"));
    expect(p).toBeInstanceOf(PayOpsError);
    expect(p).toMatchObject({ message: "支付服务请求失败（HTTP 502）", status: 502, reasonCode: undefined, requestId: undefined });
  });

  it("支付信封业务码非 0 / 200 视为失败，状态取 HTTP 状态", async () => {
    expect(await failure(pay(replies('{"code":"X1"}')).get("/a"))).toMatchObject({ message: "支付服务业务错误", status: 200, reasonCode: "X1" });
    for (const code of [0, "0", 200, "200"]) expect(await pay(replies(JSON.stringify({ code, data: 7 }))).get("/a")).toBe(7);
  });
});

describe("失败与超时", () => {
  beforeEach(() => { vi.useFakeTimers(); });
  afterEach(() => { vi.useRealTimers(); });

  it("网络错误原样抛出，不重试", async () => {
    for (const run of [(f: unknown) => approvals(f).me(), (f: unknown) => pay(f).get("/a")]) {
      const down = new TypeError("Failed to fetch");
      const f = vi.fn(async () => { throw down; });
      expect(await failure(run(f))).toBe(down);
      expect(f).toHaveBeenCalledTimes(1);
      expect(vi.getTimerCount()).toBe(0);
    }
  });

  const aborted = (signal: AbortSignal) => new Promise<never>((_, no) => signal.addEventListener("abort", () => no(new DOMException("aborted", "AbortError"))));
  const hangs = async (_u: string, init: RequestInit) => aborted(init.signal!);
  const hangsOnBody = async (_u: string, init: RequestInit) => ({ ok: true, status: 200, text: () => aborted(init.signal!), json: () => aborted(init.signal!) });

  it("15 秒超时，等响应体的时间也算在内", async () => {
    for (const fetcher of [hangs, hangsOnBody]) {
      for (const [run, expected] of [
        [() => approvals(fetcher).me(), { name: "OpsKitError", message: "timeout", status: 0, key: "opskit.client.timeout" }],
        [() => pay(fetcher).get("/a"), { name: "PayOpsError", message: "支付服务请求超时，请重试", status: 0 }],
      ] as const) {
        let done = false;
        const e = failure(run()).finally(() => { done = true; });
        await vi.advanceTimersByTimeAsync(14_999);
        expect(done).toBe(false);
        await vi.advanceTimersByTimeAsync(1);
        expect(await e).toMatchObject(expected);
      }
    }
  });
});
