// 对照初始种子、额度调整和空库补种，检查官网展示的新订阅额度。
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { PLANS } from "./plans";

const MIGRATIONS = join(import.meta.dirname, "../../backend/shop-app/src/main/resources/db/migration");
const SEED_FILE = "V150__merchant_plan.sql";
const SQL = readFileSync(join(MIGRATIONS, SEED_FILE), "utf8");

/** `SELECT 'PRO', '成长版', 3, 3, 1, 14, …` → 一档 */
const RAISE = "V221__plan_store_quota_raise.sql";
const FALLBACK = "V649__entity_plan_offline_purchase.sql";
const raised = new Map([...readFileSync(join(MIGRATIONS, RAISE), "utf8").matchAll(
  /UPDATE sys_merchant_plan_def SET store_quota = (\d+),[^;]+WHERE plan_code = '([A-Z]+)'/g,
)].map(m => [m[2]!, Number(m[1])]));

function seeded(sql = SQL) {
  const re = /SELECT\s+'(FREE|PRO|CHAIN)',\s*'([^']+)',\s*(\d+),\s*(\d+),\s*(\d+),\s*(\d+)/g;
  return [...sql.matchAll(re)].map((m) => ({
    code: m[1]!,
    dbName: m[2]!,
    storeQuota: Number(m[3]),
    staffQuota: Number(m[4]),
    crossStoreStats: m[5] === "1",
    trialDays: Number(m[6]),
  }));
}

describe("档位：官网与 sys_merchant_plan_def 种子同源", () => {
  it("解析得出三档（解析不出来说明迁移的写法变了，先修这里）", () => {
    expect(seeded().map((s) => s.code)).toEqual(["FREE", "PRO", "CHAIN"]);
  });

  it.each(PLANS.map((p) => [p.code, p] as const))("%s 的额度与能力位一致", (code, plan) => {
    const db = seeded().find((s) => s.code === code)!;
    expect(
      {
        storeQuota: plan.storeQuota,
        staffQuota: plan.staffQuota,
        crossStoreStats: plan.crossStoreStats,
        trialDays: plan.trialDays,
      },
      `官网 ${plan.name}(${code}) 与 ${SEED_FILE} 对不上 —— 真源是迁移`,
    ).toEqual({
      storeQuota: raised.get(code),
      staffQuota: db.staffQuota,
      crossStoreStats: db.crossStoreStats,
      trialDays: db.trialDays,
    });
  });

  /**
   * 官网叫「专业版」而 B 端叫「成长版」，是 2026-08-20 有意选的分叉。
   * 这条断言不反对分叉，它只钉住**分叉的另一端**：DB 的名字一旦改了
   * （比如后来做了那条对齐用的 UPDATE 迁移），这里会红，提醒把 `dbName` 一起收掉。
   */
  it.each(PLANS.map((p) => [p.code, p] as const))("%s 记着 B 端在用的那个名字", (code, plan) => {
    const db = seeded().find((s) => s.code === code)!;
    expect(plan.dbName, `${code} 在库里叫「${db.dbName}」，官网的 dbName 没跟上`).toBe(db.dbName);
  });

  it("补种与原有档位升级后的定义一致", () => {
    const upgraded = seeded().map(row => ({ ...row, storeQuota: raised.get(row.code) }));
    expect(seeded(readFileSync(join(MIGRATIONS, FALLBACK), "utf8"))).toEqual(upgraded);
  });

  it("新增的档位迁移必须纳入对账", () => {
    const others = readdirSync(MIGRATIONS).filter(
      (f) => ![SEED_FILE, RAISE, FALLBACK].includes(f) && readFileSync(join(MIGRATIONS, f), "utf8").includes("sys_merchant_plan_def"),
    );
    expect(others, `这些迁移也动了档位定义：${others.join(", ")}`).toEqual([]);
  });
});
