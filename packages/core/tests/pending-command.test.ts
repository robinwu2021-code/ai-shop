import { beforeEach, describe, expect, it } from "vitest";
import { REJECTED_CODES, REJECTED_OR_BLOCKED_CODES, commandSlot, pendingCommand, rejectedWith, serverAnswered, type PendingOptions }
  from "../src/pending-command";

interface Cmd { key: string; amount: number }
const failed = (code: number) => Object.assign(new Error("x"), { code });

let disk: Map<string, unknown>, writes: number, full: boolean, keys: number;
beforeEach(() => { disk = new Map(); writes = 0; full = false; keys = 0; });
const storage = {
  get: (k: string) => disk.get(k) ?? "",
  set: (k: string, v: unknown) => { if (full) throw new Error("quota"); writes++; disk.set(k, v); },
  remove: (k: string) => void disk.delete(k),
};
const build = (): Cmd => ({ key: `K${++keys}`, amount: 5 });
/** 每次调用等于重新打开页面 */
function page(options?: PendingOptions) {
  const cell: { value: Cmd | null } = { value: null };
  return { cell, cmd: pendingCommand(cell, commandSlot<Cmd>(storage, () => "slot"), options) };
}

describe("明确被拒的判据", () => {
  it("名单里的码才算；没有码、断网、超时都不算", () => {
    const strict = rejectedWith(REJECTED_CODES), wide = rejectedWith(REJECTED_OR_BLOCKED_CODES);
    expect([10400, 10403, 10404, 10409].map((c) => strict(failed(c)))).toEqual([true, true, true, true]);
    expect([-1, 401, 10410, 10500, 70006, 40040].some((c) => strict(failed(c)))).toBe(false);
    expect([70006, 40040].every((c) => wide(failed(c)))).toBe(true);
    for (const e of [new Error("timeout"), null, undefined, "10400", { code: "10400" }]) expect(strict(e)).toBe(false);
  });

  it("服务端有应答：码大于 0", () => {
    expect([failed(10500), failed(401), failed(-1), failed(0), new Error("x"), null].map(serverAnswered))
      .toEqual([true, true, false, false, false, false]);
  });
});

describe("待确认命令", () => {
  it("没有结果之前一直是同一个键，重开页面也是", () => {
    const first = page();
    const sent = first.cmd.begin(build);
    expect(disk.get("slot")).toBe('{"key":"K1","amount":5}');
    expect(first.cmd.begin(build)).toBe(sent);

    const again = page();
    expect(again.cmd.restore()).toEqual(sent);
    expect(again.cmd.begin(build)).toEqual(sent);
    expect(keys).toBe(1);
  });

  it("结果未知留着，明确被拒才清掉并换新键", () => {
    const { cell, cmd } = page({ rejected: rejectedWith(REJECTED_CODES) });
    cmd.begin(build);
    expect(cmd.settle(failed(-1))).toBe(false);
    expect([cell.value?.key, disk.size]).toEqual(["K1", 1]);
    expect(cmd.settle(failed(10409))).toBe(true);
    expect([cell.value, disk.size]).toEqual([null, 0]);
    expect(cmd.begin(build).key).toBe("K2");
  });

  it("不传判据就从不自动清", () => {
    const { cmd, cell } = page();
    cmd.begin(build);
    expect(cmd.settle(failed(10400))).toBe(false);
    expect(cell.value).not.toBeNull();
  });

  it("forget 只清设备上的，界面上那一笔还在", () => {
    const { cmd, cell } = page();
    cmd.begin(build);
    cmd.forget();
    expect([cell.value?.key, disk.size]).toEqual(["K1", 0]);
  });

  it("没有记录时 restore 不动已有的值；坏记录抛给页面", () => {
    const { cmd, cell } = page();
    cell.value = { key: "MEM", amount: 1 };
    expect(cmd.restore()).toBeNull();
    expect(cell.value.key).toBe("MEM");
    disk.set("slot", "{");
    expect(() => cmd.restore()).toThrow();
  });

  it("可以存对象原文，也可以把不合格的记录当作没有", () => {
    const cell: { value: Cmd | null } = { value: null };
    const cmd = pendingCommand(cell, commandSlot<Cmd>(storage, () => "raw",
      { encode: (c) => c, decode: (raw) => (raw as Cmd).key ? raw as Cmd : null }));
    cmd.begin(build);
    expect(disk.get("raw")).toEqual({ key: "K1", amount: 5 });
    disk.set("raw", {});
    cell.value = null;
    expect(cmd.restore()).toBeNull();
  });
});

describe("设备存不进去", () => {
  it("disk-first：不算开始", () => {
    const { cmd, cell } = page();
    full = true;
    expect(() => cmd.begin(build)).toThrow("quota");
    expect(cell.value).toBeNull();
  });

  it("memory-first：再点一次照发同一个键，不再存", () => {
    const { cmd } = page({ save: "memory-first" });
    full = true;
    expect(() => cmd.begin(build)).toThrow("quota");
    expect(cmd.begin(build).key).toBe("K1");
  });

  it("every-time：每次重试前都存，存不进就不发", () => {
    const { cmd } = page({ save: "every-time" });
    cmd.begin(build);
    cmd.begin(build);
    expect(writes).toBe(2);
    full = true;
    expect(() => cmd.begin(build)).toThrow("quota");
  });
});
