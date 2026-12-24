import { afterEach, describe, expect, it, vi } from "vitest";
vi.mock("./auth", () => ({ currentAuth: () => null, scopeOf: () => ({ tenantNo: "TEN" }), refreshPerms: vi.fn(), useAuth: { getState: vi.fn() } }));
vi.mock("./notify", () => ({ notify: { error: vi.fn() } }));
import { client } from "./api/http-client";
import { beautyReason } from "./beauty-reason";
import { useLocaleStore } from "./stores/locale";

afterEach(() => { vi.unstubAllGlobals(); useLocaleStore.setState({ locale: "zh" }); });

const answer = (data: unknown) => vi.stubGlobal("fetch", vi.fn().mockResolvedValue({
  ok: true, status: 200, json: async () => ({ code: 10409, msg: "数据已变更", data }),
}));

describe("美业明细码", () => {
  it("★★★ 简、繁、英各出各的", () => {
    const data = { reason: "GOODS_UNPAID" };
    expect(beautyReason(data, "zh")).toBe("还有商品没付款，请先结账或撤掉再关单");
    expect(beautyReason(data, "zh-TW")).toContain("還有商品沒付款");
    expect(beautyReason(data, "en")).toContain("Some products are unpaid");
  });

  it("★★★ 请求被拒时按 data.reason 换成具体说明", async () => {
    answer({ reason: "TRADE_ORDER_UNPAID" });
    await expect(client.get("/ops/x")).rejects.toMatchObject({ code: 10409, message: "还没付清，收款后才能开始服务" });
  });

  it("★★★ 没登记的码显示后端的 msg，不露英文码", async () => {
    answer({ reason: "BRAND_NEW_CODE" });
    await expect(client.get("/ops/x")).rejects.toMatchObject({ message: "数据已变更" });
    expect(beautyReason({ reason: "constructor" }, "zh")).toBeNull();
  });
});
