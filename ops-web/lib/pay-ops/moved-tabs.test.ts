import { describe, expect, it } from "vitest";
import { movedToPayCenter } from "./moved-tabs";

// TDD-主应用对接near-pay-v2 S6：ai-shop 已不再有这些页签的后端，near-pay /pay-ops/v2 有对应页 → 跳支付中心。
describe("旧运营页签改去支付中心", () => {
  it("有 v2 对应的页签跳到支付中心对应页", () => {
    expect(movedToPayCenter("/finance", "settle-batches")).toBe("/payment-center/?tab=settlements");
    expect(movedToPayCenter("/finance", "channel-messages")).toBe("/payment-center/?tab=channel-calls");
    expect(movedToPayCenter("/finance", "pay-channels")).toBe("/payment-center/?tab=channels");
    expect(movedToPayCenter("/orders", "pay")).toBe("/payment-center/?tab=recon-diffs");
    expect(movedToPayCenter("/orders", "repair")).toBe("/payment-center/?tab=recon-diffs");
  });
  it("没有 v2 对应、或 ai-shop 自己还有的页签不动", () => {
    for (const [page, tab] of [["/finance", "settlements"], ["/finance", "payables"], ["/orders", "close"], ["/orders", "search"], ["/orders", null]] as const)
      expect(movedToPayCenter(page, tab)).toBeNull();
  });
});
