import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, render } from "./app";

type Reply = { status: number; body: unknown };
let routes: Record<string, Reply>;
let calls: { method: string; url: string; body?: string }[];

function ok(data: unknown): Reply {
  return { status: 200, body: { code: 0, message: "OK", data, requestId: "r1" } };
}

const SESSION = {
  payOrderNo: "PYO1", payeeName: "邻里鲜果", storeName: "中山店", amountMinor: 1990, currency: "CNY",
  currencyScale: 2, market: "CN", status: "OPEN", payMethods: ["TEST_PAY"], expireAt: Date.now() + 600_000,
};

beforeEach(() => {
  calls = [];
  routes = {};
  vi.stubGlobal("fetch", vi.fn(async (url: string, init?: RequestInit) => {
    const method = init?.method ?? "GET";
    calls.push({ method, url, body: init?.body as string | undefined });
    const r = routes[`${method} ${url}`] ?? { status: 404, body: { code: 10404, message: "", data: null } };
    return new Response(JSON.stringify(r.body), { status: r.status, headers: { "Content-Type": "application/json" } });
  }));
  Object.defineProperty(window.navigator, "languages", { value: ["zh-CN"], configurable: true });
  document.body.innerHTML = '<main id="app"></main>';
  sessionStorage.clear();
});

afterEach(() => vi.unstubAllGlobals());

async function open(path: string) {
  window.history.replaceState(null, "", path);
  const app = createApp(document.getElementById("app")!);
  await render(app);
  return app;
}

const flush = () => new Promise((r) => setTimeout(r, 0));

describe("收银台页面", () => {
  it("★★★ 付款页：收款方在金额上方；服务端字符串只当文本（不注入）", async () => {
    routes["GET /checkout/v1/sessions/tok"] = ok({ ...SESSION, payeeName: '<img src=x onerror="alert(1)">' });
    await open("/c/tok");
    expect(document.querySelector("[data-view=pay]")).not.toBeNull();
    expect(document.querySelector("[data-testid=payee]")?.textContent).toContain("<img");
    expect(document.querySelector("img")).toBeNull();
    expect(document.querySelector("[data-testid=amount]")?.textContent).toContain("19.90");
    expect(document.querySelector("button.primary")?.textContent).toContain("19.90");
  });

  it("★★★ 令牌失效（410）与不存在（404）是同一屏", async () => {
    routes["GET /checkout/v1/sessions/old"] = { status: 410, body: { code: 70093, message: "x", data: null } };
    await open("/c/old");
    expect(document.querySelector("[data-view=expired]")).not.toBeNull();
    await open("/c/none");
    expect(document.querySelector("[data-view=expired]")).not.toBeNull();
  });

  it("★★★ 小数位给不出：不显示金额、不给付款按钮", async () => {
    routes["GET /checkout/v1/sessions/tok"] = ok({ ...SESSION, currencyScale: null });
    await open("/c/tok");
    expect(document.querySelector("[data-testid=amount]")).toBeNull();
    expect(document.querySelector("button.primary")).toBeNull();
  });

  it("★★ 阿拉伯语：浏览器语言对不上时按市场 AE 选 ar，整页从右到左", async () => {
    Object.defineProperty(window.navigator, "languages", { value: ["fr-FR"], configurable: true });
    routes["GET /checkout/v1/sessions/tok"] = ok({ ...SESSION, currency: "AED", market: "AE" });
    await open("/c/tok");
    expect(document.documentElement.dir).toBe("rtl");
    expect(document.documentElement.lang).toBe("ar");
  });

  it.each([["TW", "00:30"], ["AE", "20:30"], ["US", null]])("★★ 有效期按门店市场 %s 的时间，不按手机时区", async (market, at) => {
    const expireAt = Date.UTC(2026, 11, 31, 16, 30);
    routes["GET /checkout/v1/sessions/tok"] = ok({ ...SESSION, market, expireAt });
    await open("/c/tok");
    const device = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit" }).format(expireAt);
    const text = document.querySelector("[data-view=pay]")!.textContent!;
    const hour = Number((at ?? device).slice(0, 2));
    expect(text).toMatch(new RegExp(`(?<!\\d)0?(?:${hour}|${hour % 12 || 12}):30`));
  });

  it("★★★ 选方式付款 → 测试通道直接去结果页；结果只看结果接口", async () => {
    routes["GET /checkout/v1/sessions/tok"] = ok(SESSION);
    routes["POST /checkout/v1/sessions/tok/pay"] = ok({ payOrderNo: "PYO1", outTradeNo: "T1", payChannel: "TEST",
      payParams: { prepayId: "test_1" } });
    routes["GET /checkout/v1/sessions/tok/result"] = ok({ result: "SUCCEEDED" });
    await open("/c/tok");
    (document.querySelector("button.primary") as HTMLButtonElement).click();
    for (let i = 0; i < 10 && !document.querySelector("[data-view=result]"); i++) await flush();
    expect(window.location.pathname).toBe("/result/PYO1");
    expect(document.querySelector("[data-view=result]")?.getAttribute("data-state")).toBe("succeeded");
    expect(JSON.parse(calls.find((c) => c.method === "POST")!.body!)).toMatchObject({ payMethod: "TEST_PAY" });
  });

  it("★★ 付款链接：显示收款说明与倒计时；成功页带交易号后 6 位", async () => {
    routes["GET /checkout/v1/sessions/tok"] = ok({ ...SESSION, subject: "订金", expireAt: Date.now() + 125_000 });
    await open("/c/tok");
    expect(document.querySelector("[data-testid=subject]")?.textContent).toBe("订金");
    expect(document.querySelector("[data-testid=countdown]")?.textContent).toMatch(/剩余 02:0[45]/);

    routes["POST /checkout/v1/sessions/tok/pay"] = ok({ payOrderNo: "PYO1", outTradeNo: "T1", payChannel: "TEST",
      payParams: { prepayId: "test_1" } });
    routes["GET /checkout/v1/sessions/tok/result"] = ok({ result: "SUCCEEDED", tradeNoSuffix: "123456" });
    (document.querySelector("button.primary") as HTMLButtonElement).click();
    for (let i = 0; i < 10 && !document.querySelector("[data-view=result]"); i++) await flush();
    expect(document.querySelector("[data-testid=trade-no]")?.textContent).toContain("123456");
  });

  it("★ ?lang= 压过浏览器语言", async () => {
    routes["GET /checkout/v1/sessions/tok"] = ok(SESSION);
    await open("/c/tok?lang=ar");
    expect(document.documentElement.dir).toBe("rtl");
  });

  it("★★ 渠道回跳页没有令牌：同一标签页里记过就能查；没记过只说回原页面看", async () => {
    await open("/return/PYO9");
    expect(window.location.pathname).toBe("/result/PYO9");
    expect(document.querySelector("[data-state=unknown]")).not.toBeNull();
    expect(calls).toHaveLength(0);
  });

  const CODE = { payeeName: "邻里鲜果", storeName: "中山店", kind: "STORE", tableRef: null,
    currency: "CNY", currencyScale: 2, market: "CN", singleLimitMinor: 5000 };
  const posts = () => calls.filter((c) => c.method === "POST");
  const sent = (i: number) => JSON.parse(posts()[i].body!);

  async function submit(amount: string) {
    const before = posts().length;
    (document.querySelector("[data-testid=amount-input]") as HTMLInputElement).value = amount;
    const next = document.querySelector("button.primary") as HTMLButtonElement;
    next.click();
    for (let i = 0; i < 10 && (posts().length === before || next.disabled); i++) await flush();
  }

  it("★★★ 静态码：超单笔上限前端先拦、不建单；合法金额走立牌建单（先有门店订单）后进付款页", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok(CODE);
    routes["POST /public/standee/order"] = ok({ payOrderNo: "PYO2", token: "tok2", expireAt: Date.now() + 1 });
    routes["GET /checkout/v1/sessions/tok2"] = ok({ ...SESSION, payOrderNo: "PYO2", amountMinor: 1250 });
    await open("/q/QR1");
    const input = document.querySelector("[data-testid=amount-input]") as HTMLInputElement;
    input.value = "60";
    (document.querySelector("button.primary") as HTMLButtonElement).click();
    await flush();
    expect(posts()).toHaveLength(0);
    input.value = "12.5";
    (document.querySelector("button.primary") as HTMLButtonElement).click();
    for (let i = 0; i < 10 && window.location.pathname !== "/c/tok2"; i++) await flush();
    expect(posts().map((c) => c.url)).toEqual(["/public/standee/order"]);
    expect(sent(0)).toEqual({ code: "QR1", amountMinor: 1250, requestNo: expect.stringMatching(/^[A-Za-z0-9_-]{8,64}$/) });
    expect(window.location.pathname).toBe("/c/tok2");
    expect(sessionStorage.getItem("co:PYO2")).toBe("tok2");
  });

  it("★★★ 静态码：建单失败后重试带同一个请求号（不重复建单）；改金额换请求号", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok(CODE);
    routes["POST /public/standee/order"] = { status: 503, body: {} };
    await open("/q/QR1");
    await submit("12.5");
    expect(document.querySelector("[role=status]")?.classList.contains("error")).toBe(true);
    expect(window.location.pathname).toBe("/q/QR1");
    await submit("12.50");
    await submit("13");
    expect(sent(1).requestNo).toBe(sent(0).requestNo);
    expect(sent(2).requestNo).not.toBe(sent(0).requestNo);
    expect(calls.some((c) => c.url.includes("/orders"))).toBe(false);
  });

  it("★★ 静态码：重新打开页面是新的一笔，请求号不沿用", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok(CODE);
    routes["POST /public/standee/order"] = { status: 503, body: {} };
    await open("/q/QR1");
    await submit("12.5");
    await open("/q/QR1");
    await submit("12.5");
    expect(sent(1).requestNo).not.toBe(sent(0).requestNo);
  });

  it("★★ 静态码：这张单已取消（410）留在本页提示，再点是新请求号；码停用（404）提示已停用", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok(CODE);
    routes["POST /public/standee/order"] = { status: 410, body: { code: 70093, message: "收款已失效", data: null } };
    await open("/q/QR1");
    await submit("12.5");
    expect(document.querySelector("[data-view=code]")).not.toBeNull();
    expect(document.querySelector("[role=status]")?.textContent).toBe("收款已失效");
    await submit("12.5");
    expect(sent(1).requestNo).not.toBe(sent(0).requestNo);
    routes["POST /public/standee/order"] = { status: 404, body: { code: 10404, message: "x", data: null } };
    await submit("12.5");
    expect(document.querySelector("[role=status]")?.textContent).toBe("这个收款码已停用");
  });

  it("★★ 静态码：新台币只收整数元，带角分的前端先拦、不建单", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok({ ...CODE, currency: "TWD", market: "TW", singleLimitMinor: 5_000_000 });
    routes["POST /public/standee/order"] = ok({ payOrderNo: "PYO3", token: "tok3", expireAt: Date.now() + 1 });
    await open("/q/QR1");
    (document.querySelector("[data-testid=amount-input]") as HTMLInputElement).value = "456.5";
    (document.querySelector("button.primary") as HTMLButtonElement).click();
    await flush();
    expect(posts()).toHaveLength(0);
    expect(document.querySelector("[role=status]")?.classList.contains("error")).toBe(true);
    await submit("456");
    expect(sent(0)).toMatchObject({ code: "QR1", amountMinor: 45600 });
  });

  it("★★ 静态码：状态 200 但业务码不是 0（入参被拒）按失败处理，不进付款页", async () => {
    routes["GET /checkout/v1/codes/QR1"] = ok(CODE);
    routes["POST /public/standee/order"] = { status: 200, body: { code: 10400, message: "参数不对", data: null } };
    await open("/q/QR1");
    await submit("12.5");
    expect(window.location.pathname).toBe("/q/QR1");
    expect(document.querySelector("[role=status]")?.textContent).toBe("参数不对");
    // 分流没配好拿到静态页：200 但没有令牌，同样不往下走
    routes["POST /public/standee/order"] = { status: 200, body: "<!doctype html>" };
    await submit("12.5");
    expect(window.location.pathname).toBe("/q/QR1");
    expect(document.querySelector("[role=status]")?.textContent).toBe("网络不太好，请稍后重试");
  });
});
