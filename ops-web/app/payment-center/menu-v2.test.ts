// 运营端支付菜单重构（2026-12-05）：新页签对 near-pay v2 接口的 HTTP 映射，以及保留下来的「我是谁」、提交审批约定。
import { describe, expect, it, vi } from "vitest";
import { createPayOpsClient } from "./_api/client";
import { createHttpPayCenterApi } from "./_api/api";
import { createMockPayCenterApi } from "./_api/mock";
import { PAY_CENTER_TABS, REMOVED_TAB_REDIRECT } from "./module";

function httpApi(data: unknown = {}) {
  const f = vi.fn(async (_u: string, _i?: RequestInit) => new Response(JSON.stringify({ code: 0, message: "OK", data, requestId: "r" }), { status: 200 }));
  return { f, api: createHttpPayCenterApi(createPayOpsClient({ baseUrl: "/pay", fetcher: f as unknown as typeof fetch })) };
}
const call = (f: ReturnType<typeof vi.fn>, i = 0) => {
  const [url, init] = f.mock.calls[i] as [string, RequestInit];
  return { url, method: init.method, body: init.body ? JSON.parse(String(init.body)) : undefined };
};

describe("审核待办（near-pay OpsApprovalRequestController）", () => {
  it("列表取 /approval-requests（数组，客户端包成一页）；通过可不带说明，驳回带原因；都不加幂等号", async () => {
    const row = { approvalNo: "AP1", subjectType: "np.manual_settle", processName: "人工确认到账", subjectRef: "PO1", revision: 1, status: "PENDING", submittedBy: "ST-A", title: "t", summary: null, facts: [], submittedAt: 1 };
    const { f, api } = httpApi([row]);
    expect(await api.approvals.requests()).toEqual({ records: [row], total: 1 });
    expect(call(f, 0)).toMatchObject({ url: "/pay/approval-requests", method: "GET" });
    await api.approvals.approveRequest("AP1");
    expect(call(f, 1)).toEqual({ url: "/pay/approval-requests/AP1/approve", method: "POST", body: {} });
    await api.approvals.rejectRequest("AP/2", "材料不全");
    expect(call(f, 2)).toEqual({ url: "/pay/approval-requests/AP%2F2/reject", method: "POST", body: { reason: "材料不全" } });
  });

  it("服务端回 null 时是空表，不报错", async () => {
    const { api } = httpApi(null);
    expect(await api.approvals.requests()).toEqual({ records: [], total: 0 });
  });

  it("提交审批仍走 POST /approvals：冻结版本 = 当前版本 + 1，带幂等号", async () => {
    const { f, api } = httpApi({ approvalNo: "AP1" });
    await api.approvals.submit({ subjectType: "DATA_SCOPE_ENABLE", subjectRef: "DSA9", subjectRevision: 1, action: "ENABLE", reason: "试点" });
    expect(call(f, 0)).toMatchObject({ url: "/pay/approvals", method: "POST", body: { subjectType: "DATA_SCOPE_ENABLE", subjectRef: "DSA9", subjectRevision: 1, action: "ENABLE" } });
    expect(call(f, 0).body.requestNo).toMatch(/^ops-/);
  });
});

describe("渠道账单（near-pay OpsChannelBillController）", () => {
  it("列表按账户查（accountNo 必填）；详情；账单行可只看差异", async () => {
    const { f, api } = httpApi({ records: [], total: 0 });
    await api.channelBills.list({ accountNo: "CANWP1121PR01", page: 1, size: 20 });
    await api.channelBills.detail("ST1");
    await api.channelBills.lines("ST1", { page: 2, size: 50, differencesOnly: true });
    expect(call(f, 0).url).toBe("/pay/channel-bills?accountNo=CANWP1121PR01&page=1&size=20");
    expect(call(f, 1).url).toBe("/pay/channel-bills/ST1");
    expect(call(f, 2).url).toBe("/pay/channel-bills/ST1/lines?page=2&size=50&differencesOnly=true");
  });
});

describe("页签登记", () => {
  it("三个入口都有页签；下架页签的旧书签只转到还在的页签", () => {
    for (const s of ["settings", "acquiring", "settlement"]) expect(PAY_CENTER_TABS.some((t) => t.section === s), s).toBe(true);
    const keys = new Set<string>(PAY_CENTER_TABS.map((t) => t.key));
    for (const [from, to] of Object.entries(REMOVED_TAB_REDIRECT)) {
      expect(keys.has(from), from).toBe(false);
      expect(keys.has(to), to).toBe(true);
    }
  });

  it("页面不再调用 v2 没有的接口", async () => {
    const fs = await import("node:fs");
    const files = fs.readdirSync(new URL(".", import.meta.url)).filter((f) => f.endsWith(".tsx"));
    const banned = [/api\.approvals\.(list|detail|review|withdraw|execute|claim|release|assign)\(/, /api\.transfers\.(approve|reject)\(/, /api\.channelAccounts\.(bindCredential|enterKey)\(/,
      /api\.qualifications\./, /api\.stores\.(qrCodes|createQrCode|disableQrCode)\(/, /api\.(traces|alerts|credentials|platformKeys|apps|appApplications|approvalFlows|attempts|refunds|entries)\./];
    for (const file of files) {
      const src = fs.readFileSync(new URL(`./${file}`, import.meta.url), "utf8");
      for (const re of banned) expect(src, `${file} ${re}`).not.toMatch(re);
    }
  });
});

describe("「是不是我」按 near-pay 员工号判断（/me/access）", () => {
  it("HTTP：me() 取 /me/access；mock 的我是 admin", async () => {
    const { f, api } = httpApi({ operatorNo: "ST-NEARA", roles: ["SUPER_ADMIN"] });
    expect((await api.me()).operatorNo).toBe("ST-NEARA");
    expect(call(f, 0).url).toBe("/pay/me/access");
    expect((await createMockPayCenterApi().me()).operatorNo).toBe("admin");
  });

  it("员工号取失败会重试，不把一次超时缓存成「不是我」", async () => {
    const src = (await import("node:fs")).readFileSync(new URL("./shared.tsx", import.meta.url), "utf8");
    expect(src).toMatch(/queryKey: \[KEY, "me", api\.source\][^\n]*retry: (?!false)/);
  });

  it("数据范围页：草稿行有「提交启用审批」，按 DATA_SCOPE_ENABLE 提交", async () => {
    const src = (await import("node:fs")).readFileSync(new URL("./data-scopes-tab.tsx", import.meta.url), "utf8");
    expect(src).toMatch(/key: "submitEnable"[\s\S]*subjectType: "DATA_SCOPE_ENABLE"[\s\S]*action: "ENABLE"/);
  });
});

describe("near-pay 错误文案键不直接露给运营（166 验收：规则并发修改弹出 err.conflict）", () => {
  it("err.* 按 HTTP 状态换成人话；VERSION_CONFLICT 与普通文本照旧", async () => {
    const { errorText } = await import("./shared");
    const { PayOpsError } = await import("./_api/client");
    const { PAY_CENTER_COPY } = await import("./copy");
    const c = PAY_CENTER_COPY.zh;
    expect(errorText(new PayOpsError("err.conflict", { status: 409, reasonCode: "STATE_CONFLICT" }), c)).toBe(c.errConflict);
    expect(errorText(new PayOpsError("err.not_found", { status: 404, reasonCode: "NOT_FOUND" }), c)).toBe(c.errNotFound);
    expect(errorText(new PayOpsError("err.forbidden", { status: 403 }), c)).toBe(c.errForbidden);
    expect(errorText(new PayOpsError("err.internal", { status: 500 }), c)).toBe(c.errServer);
    expect(errorText(new PayOpsError("err.bad_request", { status: 400 }), c)).toBe(c.errBadRequest);
    expect(errorText(new PayOpsError("x", { status: 409, reasonCode: "VERSION_CONFLICT" }), c)).toBe(c.versionChanged);
    expect(errorText(new PayOpsError("退款金额超过可退余额", { status: 400 }), c)).toBe("退款金额超过可退余额");
  });
});
