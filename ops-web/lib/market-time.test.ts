import { describe, expect, it } from "vitest";
import { fmtMarketTime, fmtTime } from "./utils";

const at = Date.UTC(2026, 11, 31, 16, 30);

describe("运营端按这一行所属市场显示时间", () => {
  it("★★★ 台湾的行显示台北时间，阿联酋的行显示迪拜时间，不看浏览器时区", () => {
    expect(fmtMarketTime(at, "TW")).toBe("2027/1/1 00:30:00");
    expect(fmtMarketTime(new Date(at).toISOString(), "AE")).toBe("2026/12/31 20:30:00");
  });

  it("★★ 市场没给或不认识时与原来一样，空值仍是 -", () => {
    for (const m of [null, undefined, "", "US"]) expect(fmtMarketTime(at, m)).toBe(fmtTime(at));
    for (const v of [null, undefined, "", 0, "bad"]) expect(fmtMarketTime(v, "TW")).toBe("-");
  });
});
