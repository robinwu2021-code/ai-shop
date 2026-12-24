import { describe, expect, it } from "vitest";
import { beautyReason } from "./beauty-reason";

describe("美业明细码", () => {
  it("★★★ 按 data.reason 出当前语言的说明", () => {
    expect(beautyReason("zh-TW", { reason: "CAPACITY_UNAVAILABLE" })).toBe("這個時段已經約滿，請換一個時間");
    expect(beautyReason("en", { reason: "ALREADY_PAID" })).toBe("This booking is already paid");
  });

  it("★★★ 没有词条、没有原因码时给通用提示，不露英文码", () => {
    for (const data of [{ reason: "BRAND_NEW_CODE" }, { reason: "constructor" }, {}, null, undefined, "x"]) {
      expect(beautyReason("zh-CN", data)).toBe("没有完成，请刷新后再试");
    }
  });
});
