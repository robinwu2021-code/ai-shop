// 期望值取自抽取前各端旧实现的真实输出，不是照新代码写的。
// 结果不许受机器时区影响：用 TZ=UTC / Asia/Taipei / America/New_York 各跑一遍都要过。
import { describe, expect, it } from "vitest";
import {
  commonOffset, countdown, countdownShort, dateTimeAt, dayAt, endOfDayAt, hourMinuteAt, hoursAhead, monthDayAt, offsetOfZone, timeOnDayAt, timestampOf, wallDateTime, wallDay, wallMonthDay, wallMonthDayTime, wallTime, zoneOfMarket,
} from "../src/datetime";

const T = [
  "2026-12-31T15:59:59Z", "2026-12-31T16:00:00Z", "2026-08-05T06:30:00Z", "2028-02-28T20:00:00Z", "1970-01-01T00:00:00Z",
].map(Date.parse).concat(NaN);
const NAN = "NaN-NaN-NaN NaN:NaN";

describe("时间戳按固定偏移显示", () => {
  it.each([
    [480, ["2026-12-31 23:59", "2027-01-01 00:00", "2026-08-05 14:30", "2028-02-29 04:00", "1970-01-01 08:00", NAN]],
    [240, ["2026-12-31 19:59", "2026-12-31 20:00", "2026-08-05 10:30", "2028-02-29 00:00", "1970-01-01 04:00", NAN]],
    [0, ["2026-12-31 15:59", "2026-12-31 16:00", "2026-08-05 06:30", "2028-02-28 20:00", "1970-01-01 00:00", NAN]],
    [-300, ["2026-12-31 10:59", "2026-12-31 11:00", "2026-08-05 01:30", "2028-02-28 15:00", "1969-12-31 19:00", NAN]],
  ])("偏移 %i 分钟", (offset, want) => {
    expect(T.map((t) => dateTimeAt(t, offset))).toEqual(want);
    expect(T.map((t) => dayAt(t, offset))).toEqual(want.map((s) => s.split(" ")[0]));
    expect(T.map((t) => monthDayAt(t, offset))).toEqual(want.map((s) => s.split(" ")[0]!.split("-").slice(1).join("-")));
    expect(T.map((t) => hourMinuteAt(t, offset))).toEqual(want.map((s) => s.split(" ")[1]));
  });

  it.each([
    [480, ["2026-12-31T13:00:00.000Z", "2026-12-31T23:20:00.000Z", "2026-12-30T01:00:00.000Z"], "2026-12-31T15:59:59.999Z"],
    [240, ["2026-12-31T17:00:00.000Z", "2027-01-01T03:20:00.000Z", "2026-12-30T05:00:00.000Z"], "2026-12-31T19:59:59.999Z"],
    [-300, ["2027-01-01T02:00:00.000Z", "2027-01-01T12:20:00.000Z", "2026-12-30T14:00:00.000Z"], "2027-01-01T04:59:59.999Z"],
  ])("偏移 %i 分钟：当天某个钟点、当天最后一毫秒", (offset, want, end) => {
    const iso = (hhmm: string, d?: number) => new Date(timeOnDayAt(T[0]!, offset, hhmm, d)).toISOString();
    expect([iso("21:00"), iso("07:20", 1), iso("9", -1)]).toEqual(want);
    expect(new Date(endOfDayAt(T[0]!, offset)).toISOString()).toBe(end);
  });
});

describe("倒计时", () => {
  const MS = [-5, 0, 1, 999, 1000, 59999, 3599999, 3600000, 21084000, 360000000, NaN];
  it("时:分:秒", () => {
    expect(MS.map(countdown)).toEqual(["00:00:00", "00:00:00", "00:00:00", "00:00:00", "00:00:01", "00:00:59",
      "00:59:59", "01:00:00", "05:51:24", "100:00:00", "NaN:NaN:NaN"]);
  });
  it("满 1 小时不显示秒", () => {
    expect(MS.map(countdownShort)).toEqual(["00:00", "00:00", "00:00", "00:00", "00:01", "00:59",
      "59:59", "01:00", "05:51", "100:00", "NaN:NaN"]);
  });
});

describe("不带时区的时间串只重排，不换算", () => {
  const S = ["2026-08-26T14:22:33", "2026-08-26 14:22:33", "2026-08-26T14:22", "2026-08-26", "", undefined, null];
  it("年月日 时:分", () => {
    expect(S.map(wallDateTime)).toEqual(["2026-08-26 14:22", "2026-08-26 14:22", "2026-08-26 14:22", "2026-08-26", "", "", ""]);
  });
  it("月日 时:分，不够长给空串", () => {
    expect(S.map(wallMonthDayTime)).toEqual(["08-26 14:22", "08-26 14:22", "08-26 14:22", "", "", "", ""]);
  });
  it("单取日期、月日、时分", () => {
    expect(wallDay("2026-08-26T14:22:33")).toBe("2026-08-26");
    expect(wallMonthDay("2026-08-26")).toBe("08-26");
    expect(wallTime("2026-08-26T14:22:33")).toBe("14:22");
  });
});

describe("市场时区", () => {
  it("★★★ 台湾是 +8；sys_market 之外的市场和有夏令时的时区给 null，不猜", () => {
    expect(offsetOfZone(zoneOfMarket("TW"))).toBe(480);
    expect(offsetOfZone(zoneOfMarket("CN"))).toBe(480);
    expect(offsetOfZone(zoneOfMarket("AE"))).toBe(240);
    expect(offsetOfZone(zoneOfMarket("SA"))).toBe(180);
    for (const m of ["US", "", null, undefined, "constructor"]) expect(zoneOfMarket(m)).toBeNull();
    expect(offsetOfZone("America/New_York")).toBeNull();
  });

  it("★★ 固定偏移表与 Intl 的时区数据一致，冬夏都一样", () => {
    for (const m of ["CN", "TW", "HK", "SG", "AE", "SA"]) {
      const zone = zoneOfMarket(m)!;
      for (const ts of [Date.UTC(2027, 0, 1, 20), Date.UTC(2027, 6, 1, 20)]) {
        const p = Object.fromEntries(new Intl.DateTimeFormat("en-GB", { timeZone: zone, year: "numeric", month: "2-digit",
          day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).formatToParts(ts).map((x) => [x.type, x.value]));
        expect(dateTimeAt(ts, offsetOfZone(zone)!)).toBe(`${p.year}-${p.month}-${p.day} ${p.hour}:${p.minute}`);
      }
    }
  });

  it("★★ timestampOf 与显示互为反函数，跨年也对", () => {
    expect(timestampOf("2027-01-01", "00:30", 480)).toBe(Date.UTC(2026, 11, 31, 16, 30));
    expect(timestampOf("2026-12-31", "23:59:59", 240)).toBe(Date.UTC(2026, 11, 31, 19, 59, 59));
    expect(dateTimeAt(timestampOf("2027-01-01", "00:30", 480), 480)).toBe("2027-01-01 00:30");
  });
});

describe("预约时段按门店时区", () => {
  // 台北 2027-01-01 00:30；迪拜还是 2026-12-31 20:30；纽约 2026-12-31 11:30
  const NOW = Date.UTC(2026, 11, 31, 16, 30);
  const shown = (now: number, offset: number, days: number) => hoursAhead(now, offset, days, [9, 18]).map((t) => dateTimeAt(t, offset));

  it("★★★ 从门店的今天起，每个都是门店当地的整点", () => {
    expect(shown(NOW, 480, 2)).toEqual(["2027-01-01 09:00", "2027-01-01 18:00", "2027-01-02 09:00", "2027-01-02 18:00"]);
    // 迪拜今天的 9 点和 18 点都过了
    expect(shown(NOW, 240, 2)).toEqual(["2027-01-01 09:00", "2027-01-01 18:00"]);
  });

  it("★★ 正好到点的不再给，差一毫秒的还给", () => {
    const nine = timestampOf("2027-01-01", "09:00", 480);
    expect(shown(nine, 480, 1)).toEqual(["2027-01-01 18:00"]);
    expect(shown(nine - 1, 480, 1)).toEqual(["2027-01-01 09:00", "2027-01-01 18:00"]);
  });

  it("★★★ 几家店偏移相同才有共同的偏移；有一家不知道就不知道，不同就是不同", () => {
    expect(commonOffset(["Asia/Taipei", "Asia/Shanghai"])).toBe(480);
    expect(commonOffset(["Asia/Taipei", "Asia/Dubai"])).toBe("MIXED");
    for (const zones of [[], [null], [undefined, "Asia/Taipei"], ["Asia/Taipei", "Asia/Dubai", "America/New_York"]]) {
      expect(commonOffset(zones)).toBeNull();
    }
  });
});
