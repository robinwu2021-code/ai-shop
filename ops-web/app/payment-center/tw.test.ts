import { describe, expect, it, vi } from "vitest";
import { createPayOpsClient } from "./_api/client";
import { createHttpPayCenterApi } from "./_api/api";
import { TW_CHANNELS } from "./tw-health";

function httpApi(data: unknown = { records: [], total: 0 }) {
  const f = vi.fn(async (_u: string, _i?: RequestInit) => new Response(JSON.stringify({ code: 0, message: "OK", data, requestId: "r" }), { status: 200 }));
  return { f, api: createHttpPayCenterApi(createPayOpsClient({ baseUrl: "/pay", fetcher: f as unknown as typeof fetch })) };
}

describe("台湾主流渠道运营（《支付中心-台湾主流渠道运营需求》）", () => {
  it("管理范围是蓝新、LINE Pay、街口三家", () => {
    expect([...TW_CHANNELS]).toEqual(["NEWEBPAY", "LINEPAY", "JKOPAY"]);
  });

  it("订单按渠道筛选走 near-pay 的 payChannel 参数", async () => {
    const { f, api } = httpApi();
    await api.orders.list({ page: 1, size: 20, payChannel: "JKOPAY" });
    expect(String(f.mock.calls[0][0])).toBe("/pay/orders?page=1&size=20&payChannel=JKOPAY");
  });
});
