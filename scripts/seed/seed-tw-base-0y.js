// 台湾 0 元一年基础方案（PLAN_BASE_0_1Y_TW）目录种子，2026-12-06。
// 用户：「0元是通用基础套餐，不分行业，所有行业都可用」。服务端规则一个 SKU 只能属一个行业，
// 所以每个行业各一个 0 元 SKU（同名同内容），引用该行业 BASE 档。
//
// 只走运营端接口（与 seed-mall-catalog-tw.py 同一条校验链），不直接写库。
// 在已登录的 ops-web 页面控制台运行：令牌从页面登录态读取，不打印、不外传。
//   await seedBase0y({ apply: false })   // 预演，只读
//   await seedBase0y({ apply: true })    // 写入
//
// 规则（IndustryPublicationService）：非 legacy 发布要 FREE/BASE/PRO/GROWTH/CHAIN 五档齐全，高档权益是低档超集。
// 零售、餐饮现在只有 FREE/PRO/CHAIN：补 BASE（= FREE 权益）与 GROWTH（= PRO 权益，不上架）草稿。
// 服务业五档已在，BASE 由候选 SKU 带上架。BASE 一律只含 END_BIZ_APP（END_APP_POS 只允许零售）。
async function seedBase0y({ apply = false, apiBase = "/ops-shop-81" } = {}) {
  const OP = "seed-tw-base-0y-2026-12-06";
  const BIZ = "END_BIZ_APP";
  const TYPES = {
    RETAIL: { label: "零售" },
    FOOD: { label: "餐飲" },
    SERVICE: { label: "服務業" },
  };
  const PRODUCT = { productNo: "tw-plan-base-0y", categoryCode: "subscriptions", kind: "PLAN",
    name: "基礎方案", description: "通用基礎套餐：商戶 App 基礎功能，0 元一年", sortOrder: 1 };
  const SKU_TITLE = "基礎方案・0 元一年";
  const skuNo = (t) => `plan-base-0-1y-tw-${t.toLowerCase()}`;
  const ZERO = { currency: "TWD", minor: "0" };
  const REFUND = { unusedDigital: "MANUAL_ONLY", usedDigital: "MANUAL_ONLY" };
  const log = [];
  const say = (m) => { log.push(m); };

  const auth = JSON.parse(localStorage.getItem("shop-ops-auth") || "null");
  const token = auth && auth.state && auth.state.token;
  if (!token) throw new Error("未登录 ops-web");

  async function call(method, path, body) {
    const res = await fetch(apiBase + path, {
      method,
      headers: { Authorization: "Bearer " + token, ...(body ? { "Content-Type": "application/json" } : {}) },
      body: body ? JSON.stringify(body) : undefined,
    });
    let out; try { out = await res.json(); } catch { out = { code: res.status }; }
    if (!out || (out.code !== 0 && out.code !== "0"))
      throw new Error(`${method} ${path} → ${JSON.stringify(out).slice(0, 500)}`);
    return out.data;
  }
  const write = async (what, method, path, body) => {
    if (!apply) { say(`[预演] ${what}`); return null; }
    const d = await call(method, path, body); say(`✓ ${what}`); return d;
  };
  const cat = () => call("GET", "/ops/biz-mall/catalog");

  const defOf = (c, planNo) => c.planDefinitions.find((p) => p.planNo === planNo);
  const verOf = (c, no) => c.planVersions.find((v) => v.draft.planVersionNo === no);
  const sameEnds = (a, b) => JSON.stringify([...a].sort()) === JSON.stringify([...b].sort());
  // 档位当前版本；没有就找同档草稿
  function tierVersion(c, t, tier) {
    const d = defOf(c, `${t}:${tier}`);
    if (d && d.currentVersionNo) return verOf(c, d.currentVersionNo);
    return c.planVersions.find((v) => v.status === "DRAFT" && v.draft.typeCode === t && v.draft.tier === tier) || null;
  }

  // 1. 补 BASE / GROWTH 草稿
  let c = await cat();
  for (const t of Object.keys(TYPES)) {
    if (!c.businessTypes.some((x) => x.draft.typeCode === t)) { say(`! 行业 ${t} 不存在，跳过`); continue; }
    const free = tierVersion(c, t, "FREE"), pro = tierVersion(c, t, "PRO"), chain = tierVersion(c, t, "CHAIN");
    if (!free || !pro || !chain) { say(`! ${t} 缺 FREE/PRO/CHAIN，跳过`); continue; }
    const plan = { BASE: [`${TYPES[t].label}基礎版`, "商戶 App 基礎功能", free.draft.entitlementCodes],
      GROWTH: [`${TYPES[t].label}成長版（未開放）`, "暫未開放", pro.draft.entitlementCodes] };
    for (const tier of ["BASE", "GROWTH"]) {
      const have = tierVersion(c, t, tier);
      if (have) { say(`= ${t}:${tier} ${have.draft.displayName} [${have.draft.entitlementCodes}] ${have.status}`); continue; }
      const [name, summary, ends] = plan[tier];
      await write(`方案草稿 ${t}:${tier} ${name} [${ends}]`, "POST", `/ops/industry-plans/${t}:${tier}/versions`, {
        planVersionNo: null, typeCode: t, tier, displayName: name, summary, entitlementCodes: ends,
        policyVersion: "tw-launch-1", expectedVersion: 0, reason: OP });
    }
  }

  // 2. 商品（通用，三行业）
  c = await cat();
  if (c.products.some((p) => p.draft.productNo === PRODUCT.productNo)) say(`= 商品 ${PRODUCT.productNo}`);
  else await write(`商品 ${PRODUCT.productNo} ${PRODUCT.name}`, "POST", "/ops/biz-mall/products", {
    ...PRODUCT, allowedBusinessTypes: Object.keys(TYPES), expectedVersion: 0, reason: OP });

  // 3. 每行业一个 0 元 SKU 草稿（引用该行业 BASE 版本）
  c = await cat();
  for (const t of Object.keys(TYPES)) {
    const base = tierVersion(c, t, "BASE");
    const no = skuNo(t);
    const exists = c.skuVersions.find((v) => v.draft.skuNo === no);
    if (exists) { say(`= SKU ${no} ${exists.status}`); continue; }
    if (!base) { say(`[预演] SKU ${no}（BASE 草稿建好后才能建）`); continue; }
    await write(`SKU 草稿 ${no} ${SKU_TITLE} NT$0 / 365 天 → ${base.draft.planVersionNo}`, "POST",
      `/ops/biz-mall/products/${PRODUCT.productNo}/skus`, {
        skuNo: no, skuVersionNo: null, title: SKU_TITLE, listPrice: ZERO, price: ZERO,
        allowedBusinessTypes: [t], refundPolicy: REFUND,
        components: [{ componentNo: null, kind: "PLAN", planVersionNo: base.draft.planVersionNo, entitlementCode: null,
          hardwareSkuNo: null, periodDays: 365, unitCount: 1, allocationWeight: 100, gift: false,
          activationPolicy: "ON_FULFILLMENT", title: SKU_TITLE }],
        maxPerOrder: 1, expectedVersion: 0, reason: OP });
  }

  // 4. 按行业发布：五档 + 该行业 0 元 SKU
  c = await cat();
  for (const t of Object.keys(TYPES)) {
    const tiers = ["FREE", "BASE", "PRO", "GROWTH", "CHAIN"].map((x) => tierVersion(c, t, x));
    const sku = c.skuVersions.find((v) => v.draft.skuNo === skuNo(t) && v.status === "DRAFT");
    const def = c.skuDefinitions.find((s) => s.skuNo === skuNo(t));
    if (!sku) { say(def && def.saleStatus === "ON_SALE" ? `= 行业 ${t} 0 元 SKU 已在售` : `[预演] 发布行业 ${t}`); continue; }
    if (tiers.some((v) => !v)) { say(`[预演] 发布行业 ${t}（缺档位草稿）`); continue; }
    const type = c.businessTypes.find((x) => x.draft.typeCode === t);
    const [free, base, pro, growth, chain] = tiers.map((v) => v.draft.planVersionNo);
    await write(`发布行业 ${t}：五档 + SKU ${skuNo(t)}`, "POST", `/ops/business-types/${t}/plan-publications`, {
      operationNo: `${OP}-${t}`.slice(0, 64), freePlanVersionNo: free, basePlanVersionNo: base, proPlanVersionNo: pro,
      growthPlanVersionNo: growth, chainPlanVersionNo: chain, candidateSkuVersionNos: [sku.draft.skuVersionNo],
      expectedCatalogVersion: type.catalogVersion,
      expectedPlanVersions: Object.fromEntries(tiers.map((v) => [v.draft.planVersionNo, v.version])),
      expectedSkuVersions: { [sku.draft.skuVersionNo]: sku.version },
      expectedPlanDefinitionVersions: Object.fromEntries(c.planDefinitions.filter((p) => p.typeCode === t).map((p) => [p.planNo, p.version])),
      expectedSkuDefinitionVersions: { [def.skuNo]: def.version },
      reason: OP });
  }

  // 5. 回读
  c = await cat();
  const plans = c.planDefinitions.filter((p) => TYPES[p.typeCode]).map((p) => `${p.planNo} ${p.saleStatus}`);
  const skus = c.skuDefinitions.filter((s) => s.skuNo.startsWith("plan-base-0-1y-tw-")).map((s) => `${s.skuNo} ${s.saleStatus}`);
  return { mode: apply ? "apply" : "dry-run", log, plans, skus };
}
