import { describe, expect, it, vi } from "vitest";
import { reportStoredValueSubscription } from "@/shared/stored-value-subscription";
describe("消费通知真实授权结果", () => {
  it("只上报微信明确的accept/reject/ban，不将未知或失败视为授权", async () => {
    const report = vi.fn();
    expect(await reportStoredValueSubscription("real", { real: "accept" }, report)).toBe("accepted");
    expect(report).toHaveBeenLastCalledWith(["real"], true);
    expect(await reportStoredValueSubscription("real", { real: "reject" }, report)).toBe("rejected");
    expect(report).toHaveBeenLastCalledWith(["real"], false);
    report.mockClear();
    expect(await reportStoredValueSubscription("real", {}, report)).toBe("unknown");
    expect(report).not.toHaveBeenCalled();
  });
});
