import { resourcePluralityOffenders, usesPluralCollections } from "../../../scripts/api-path-convention.mjs";
/**
 * 端点路径里「资源段 + {id}」的单复数，**按域各自一致**。
 *
 * 2026-08-06 的《契约漂移清单》定过一条「一律单数」，依据是当时在 C 端量到的
 * 「后端 65:0 也是单数」。2026-08-28 重量了一次，实况已经不是那样：
 *
 *     前缀        单数   复数   复数占比
 *     /mp   C端     24     1       4%
 *     /biz  B端     27    29      51%     ← 真正的混乱在这里
 *     /ops  平台端   7   140      95%
 *
 * 所以判据改成**按域**：
 *   · `/mp` 单数 —— 已经落地，只需防回潮
 *   · `/biz` 单数 —— 27:29 没有多数派，只能挑一个；跟同族 `/mp` 走
 *     （同一套客户端、同一套契约生成器、同一种消费方式）
 *   · `/ops` 复数 —— **它不是 140 条违规，它内部是一致的**。把 140 条线上路径
 *     改成单数，收益是命名统一，代价是动后端控制器、SecurityConfig、权限矩阵
 *     与数据域注册表。承认它是另一套约定，并同样立闸门防止单数混进去。
 *
 * **这道闸拦的是新增**，存量在 `known-plural-paths.txt` 里挂着；
 * 别为了让它变短去改线上路径 —— 那正是这条判据刻意不做的事。
 */
import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(__dirname, "../../..");

const SPECS = [
  ["docs/api/openapi.yaml", "C 端"],
  ["docs/api/openapi-b.yaml", "B 端"],
  ["docs/api/openapi-ops.yaml", "平台端"],
] as const;

function paths(file: string): string[] {
  const s = readFileSync(join(ROOT, file), "utf8");
  const i = s.indexOf("\npaths:");
  if (i < 0) return [];
  return [...s.slice(i).matchAll(/^ {2}"?(\/[^"\s:]+)"?:\s*$/gm)].map((m) => m[1]);
}

/** 「资源段 + {id}」的所有出现，连同它该是单数还是复数 */
function offenders(): string[] {
  const out: string[] = [];
  for (const [file] of SPECS) {
    for (const p of paths(file)) {
      for (const segment of resourcePluralityOffenders(p)) out.push(`${p}  ${segment}`);
    }
  }
  return [...new Set(out)].sort();
}

/**
 * ⚠️ **仓库里有两个 `known-plural-paths.txt`，同名但判据不同，登记一份不够。**
 *
 * | 清单 | 谁读它 | 判据 |
 * |---|---|---|
 * | `<仓库根>/known-plural-paths.txt` | 本文件 | 资源段单复数与**本域约定**不符（40 条） |
 * | `b-app/scripts/known-plural-paths.txt` | `b-app/scripts/gen-openapi.mjs` | **复数资源名紧跟 id**（20 条） |
 *
 * 两份的条目互不包含 —— 它们不是同一份清单的两个副本，是两道不同的闸。
 *
 * <p>2026-08-30 真实代价：有人给 `/biz/inventory/suppliers/:no` 破例，
 * 按 `gen-openapi` 的提示登进了 `b-app/scripts/` 那份，本文件这道闸仍然红，
 * 而它当时只说「从 known-plural-paths.txt 里删掉」—— <b>没有目录，
 * 而恰好有两个同名文件</b>。查的人会先怀疑闸门，再怀疑自己没保存。
 *
 * <p>下面每条提示都写全路径。**根治是把其中一份改名**（比如按判据叫
 * `known-plural-with-id.txt`），但那要动 `gen-openapi.mjs` 的读取点，
 * 当天那个文件正被别人编辑，共享工作区里同时写同一个文件会互相覆盖 ——
 * 所以先补提示，改名留作单独一笔。
 */
const LIST = "known-plural-paths.txt";
/** 提示里一律写全路径：同名文件有两个，只写文件名等于没说。 */
const LIST_LABEL = `<仓库根>/${LIST}`;
const OTHER_LIST = "b-app/scripts/known-plural-paths.txt（同名，另一道闸，判据是「复数+id」）";

describe("端点路径：资源段的单复数按域一致", () => {
  it("★★ 新端点必须跟随本域的约定（按已发布的资源命名空间）", () => {
    const known = new Set(
      readFileSync(join(ROOT, LIST), "utf8")
        .split("\n").map((l) => l.trim()).filter((l) => l && !l.startsWith("#")),
    );
    const now = offenders();
    const fresh = now.filter((x) => !known.has(x));
    expect(
      fresh,
      `这些新端点与本域约定不符（传统 /mp、/biz 单数；/ops 与已发布管理和门店集合命名空间复数）：\n  ${fresh.join("\n  ")}\n`
        + `\n  要破例就登记进 ${LIST_LABEL}（读它的是本文件 api-path-naming.test.ts）。`
        + `\n  ⚠️ 另有一份 ${OTHER_LIST} —— 登记一份不够，两道闸各读各的。`,
    ).toEqual([]);
  });

  it("★ 清单只许变短 —— 修好了不删，那条路径就永远免检", () => {
    const known = [
      ...new Set(
        readFileSync(join(ROOT, LIST), "utf8")
          .split("\n").map((l) => l.trim()).filter((l) => l && !l.startsWith("#")),
      ),
    ];
    const now = new Set(offenders());
    const stale = known.filter((k) => !now.has(k)).sort();
    expect(
      stale,
      `这几条已经改好了，从 ${LIST_LABEL} 里删掉：\n  ${stale.join("\n  ")}\n`
        + `\n  ⚠️ 别删错文件：另有一份 ${OTHER_LIST}。`,
    ).toEqual([]);
  });
});


describe("已发布资源命名空间边界", () => {
  it("支付服务的回查复用已发布单数商家路径，不能扩成其他 OPS 单数资源", () => {
    for (const path of [
      "/ops/merchant/{merchantNo}/pay-service",
      "/ops/merchant/{merchantNo}/pay-service/apply",
      "/ops/merchant/:entityNo/pay-service",
      "/ops/merchant/{merchantNo}/pay-service/requests/{requestNo}",
    ]) expect(resourcePluralityOffenders(path), path).toEqual([]);
    for (const path of [
      "/ops/merchant/{merchantNo}",
      "/ops/merchant/{merchantNo}/pay-service-extra",
      "/ops/merchant/{merchantNo}/another-service",
    ]) expect(resourcePluralityOffenders(path), path).toContain("merchant");
    expect(resourcePluralityOffenders("/ops/merchant/{merchantNo}/pay-service/request/{requestNo}"))
      .toEqual(["request"]);
  });

  it("保持管理和门店集合的复数，同时保留传统域的单数", () => {
    for (const path of [
      "/biz/business-types/{typeCode}/plans",
      "/biz/management/spaces/{space}/grants/{grant}",
      "/biz/management/brands/:brand/stored-value/issuer",
      "/biz/stores/{store}/stored-value/activities/{activity}",
      "/biz/stores/:store/stored-value/issuer-recharges/:recharge",
      "/biz/stores/{store}/fulfillment/{channel}/impact",
      "/biz/coupon/{coupon}", "/mp/order/{order}", "/ops/orders/{order}",
    ]) expect(resourcePluralityOffenders(path), path).toEqual([]);
  });
  it("同一命名空间不能混入反向拼写，也不能放宽相似前缀", () => {
    for (const [path, bad] of [
      ["/biz/business-types/{typeCode}/another", "business-types"],
      ["/biz/management/store/{store}", "store"],
      ["/biz/stores/{store}/stored-value/activity/{activity}", "activity"],
      ["/biz/coupons/{coupon}", "coupons"],
      ["/biz/stores/{store}/fulfillment/{id}", "fulfillment"],
      ["/mp/orders/{order}", "orders"],
      ["/ops/order/{order}", "order"],
      ["/biz/stores-extra/{store}/activities/{activity}", "activities"],
      ["/biz/management-extra/brands/{brand}", "brands"],
    ]) expect(resourcePluralityOffenders(path), path).toContain(bad);
    expect(usesPluralCollections("/biz/stores-extra/{store}")).toBe(false);
    expect(usesPluralCollections("/biz/stores/lookup/activities/{activity}")).toBe(false);
  });
});

describe("P5已发布URL兼容边界", () => {
  it("精确兼容不放行陌生的同类订单路径", () => {
    const known = new Set(readFileSync(join(ROOT, LIST), "utf8").split("\n").map(line => line.trim()));
    for (const path of ["/biz/stored-value/consumptions/orders/{orderNo}/future-action", "/mp/entitlement-service-orders/{orderNo}/future-action", "/mp/orders/{orderNo}/new-authorizations"]) {
      const bad = resourcePluralityOffenders(path);
      expect(bad.length).toBeGreaterThan(0);
      expect(bad.filter(segment => !known.has(`${path}  ${segment}`)).length).toBeGreaterThan(0);
    }
  });
});
