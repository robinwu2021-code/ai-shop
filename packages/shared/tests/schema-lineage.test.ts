// 对账血缘守卫：资金账与当前积分账的关联通路必须连得上。
//
// 为什么需要它：这条链路**断了不会有任何编译错误，也不会有测试失败**。
// 把 `pts_ledger_entry.voucher_no` 改个名或删掉，代码照样编译、单测照样绿，
// 要等到月底对账对不上、或者商家问「我的积分兑付去哪了」才会发现。
// 而那时数据已经错了一个月。
//
// 通路来自 V425 积分账本与 V453+ 订单绑定：
//   资金账 stl_payment → ord_pay_group/ord_after_sale（收款与退款）
//         ord_store_order → stl_bill → stl_split_log（计提与分账）
//   积分账 pts_voucher → pts_ledger_entry / pts_pool_flow
//         ord_points_binding → ord_store_order；售后决策 → ord_points_refund_binding
//   旧 pts_user_ledger / stl_points_pool 属于未上线旧方案，保留空表，不参与当前链路
import { existsSync, readFileSync } from "node:fs";
// @ts-expect-error -- 生成器是 .mjs，没有类型声明；它是 DDL 解析的唯一真源
import { readColumnNames, readSchema as readDdlSchema } from "../../../scripts/lib/ddl.mjs";
// @ts-expect-error -- shared pure JavaScript lineage API
import { KEY_OWNERS, TABLE_KEY_OWNERS, NAME_COLLISIONS, COLLISION_MEMBERS, relations, resolveReference, columnBadge, unclassifiedBusinessKeys, describeRelation } from "../../../scripts/lib/schema-lineage.mjs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

const ROOT = join(import.meta.dirname, "../../..");
const MIGRATION_DIR = join(ROOT, "backend/shop-app/src/main/resources/db/migration");

/** 表 → 列集合。解析器只有一份（scripts/lib/ddl.mjs），这里只做视图转换。 */
function readSchema(): Map<string, Set<string>> {
  const out = new Map<string, Set<string>>();
  for (const [name, def] of readColumnNames(ROOT) as Map<string, { cols: string[] }>) {
    out.set(name, new Set(def.cols));
  }
  return out;
}

interface Hop {
  lane: string;
  from: string;
  fromCol: string;
  to: string;
  toCol: string;
  why: string;
}

const LINEAGE: Hop[] = [
  {
    lane: "资金账",
    from: "stl_payment",
    fromCol: "order_no",
    to: "ord_pay_group",
    toCol: "pay_group_no",
    why:
      "收款流水 → 订单。断了就**对不出账**：与通道账单核对是逐笔对应的，" +
      "而掉单（用户付了钱、我方没收到回调）只能靠对账发现，没有别的手段",
  },
  {
    lane: "资金账",
    from: "stl_payment",
    fromCol: "after_sale_no",
    to: "ord_after_sale",
    toCol: "after_sale_no",
    why:
      "退款流水 → 售后单。断了退款重试就没有幂等依据 —— 部分退款会有多条，" +
      "各自一次通道调用，认不出哪条退过就会退两次",
  },
  {
    lane: "资金账",
    from: "ord_store_order",
    fromCol: "store_order_no",
    to: "stl_bill",
    toCol: "sub_order_no",
    why: "一子单一张结算单；断了就不知道这单该结给谁",
  },
  {
    lane: "资金账",
    from: "stl_bill",
    fromCol: "settle_no",
    to: "stl_split_log",
    toCol: "settle_no",
    why: "分账指令与回执挂在结算单上；断了就查不到「发过但没回执」",
  },
  {
    lane: "积分账",
    from: "pts_ledger_entry",
    fromCol: "voucher_no",
    to: "pts_voucher",
    toCol: "voucher_no",
    why: "不可变积分分录必须回溯到唯一凭证；凭证保存幂等键和完整过账结果。",
  },
  {
    lane: "积分账",
    from: "pts_pool_flow",
    fromCol: "voucher_no",
    to: "pts_voucher",
    toCol: "voucher_no",
    why: "资金池 U/C/D/B 变动与用户积分分录共用凭证，保证复式过账原子可追溯。",
  },
  {
    lane: "订单接线",
    from: "ord_points_binding",
    fromCol: "sub_order_no",
    to: "ord_store_order",
    toCol: "store_order_no",
    why: "积分接线绑定冻结到原门店子单，便于单独接通或脱离而不改变普通订单行为。",
  },
  {
    lane: "售后接线",
    from: "ord_points_refund_binding",
    fromCol: "after_sale_no",
    to: "ord_after_sale",
    toCol: "after_sale_no",
    why: "售后积分决策必须绑定原售后单；重试沿用冻结决策，避免重复退款或反向过账。",
  },
  {
    lane: "积分账",
    from: "stl_payment",
    fromCol: "sub_order_no",
    to: "ord_store_order",
    toCol: "store_order_no",
    why:
      "补差流水 → 子单。断了就不知道这一单补没补上，而**补差失败必须阻断分账**：" +
      "认不出对应关系，要么漏拦（商家少收），要么全拦（好单也结不了）",
  },
];

describe("对账血缘", () => {
  const schema = readSchema();
  const tables = readDdlSchema(ROOT);

  it("manual execution uses scoped original owner relations without changing existing task/grant owners", () => {
    const unit = resolveReference(tables, "ord_service_execution", "unit_no");
    expect(unit?.to).toBe("ord_service_execution_unit");
    expect(unit?.scope).toEqual([
      { from: "tenant_no", to: "tenant_no" }, { from: "entity_no", to: "entity_no" },
      { from: "store_no", to: "store_no" },
    ]);
    expect(resolveReference(tables, "ord_service_execution_unit", "source_line_no")?.to)
      .toBe("ord_checkout_line");
    expect(resolveReference(tables, "ord_service_execution_action", "execution_no")?.to)
      .toBe("ord_service_execution");
    expect(resolveReference(tables, "ord_service_execution_unit", "task_no")).toBeNull();
    expect(KEY_OWNERS.task_no.table).toBe("notify_push_task");
    expect(resolveReference(tables, "mbr_reach_log", "task_no")?.to).toBe("notify_push_task");
    expect(relations(tables).some((r: any) => r.from === "ord_service_execution_unit"
      && r.to === "notify_push_task")).toBe(false);
    expect(resolveReference(tables, "ent_sale_reservation", "grant_no")?.to).toBe("ent_grant");
    expect(resolveReference(tables, "ord_service_execution", "grant_no")).toBeNull();
  });

  it("V756 将订单关联指向支付组和门店订单，V759 的登录表在主库单独部署", () => {
    expect(resolveReference(tables, "ord_service_execution_unit", "sub_order_no")).toMatchObject({
      to: "ord_store_order", toCol: "store_order_no",
      scope: expect.arrayContaining([{ from: "order_no", to: "pay_group_no" }]),
    });
    expect(resolveReference(tables, "mch_entity_apply", "applicant_login_no")).toBeNull();
    expect(resolveReference(new Map([...tables, ["mch_login", { cols: [{ name: "login_no" }] }]]),
      "mch_entity_apply", "applicant_login_no")).toMatchObject({ to: "mch_login", toCol: "login_no" });
  });

  it("共用人员键归属明确且不把账号关联或岗位编号误连到其他业务", () => {
    expect(KEY_OWNERS.personnel_no).toEqual({ table: "mch_personnel" });
    expect(KEY_OWNERS.assignment_no).toEqual({ table: "mch_personnel_store" });
    expect(NAME_COLLISIONS.link_no).toContain("人员");
    expect(NAME_COLLISIONS.position_no).toContain("岗位");
    expect(schema.get("mch_personnel_store")?.has("personnel_no")).toBe(true);
    expect(schema.get("mch_personnel_position")?.has("assignment_no")).toBe(true);
  });

  it("解析到了迁移 —— 解析失效时不能静默通过", () => {
    // 正则解析最坏的失败方式是「一张表都没抽到」却报绿
    if (!existsSync(MIGRATION_DIR)) return; // 只装前端的场景
    expect(schema.size, "一张表都没解析到，多半是建表写法变了").toBeGreaterThan(30);
  });

  it.each(LINEAGE)("[$lane] $from.$fromCol → $to.$toCol", (hop) => {
    if (!schema.size) return;
    const from = schema.get(hop.from);
    const to = schema.get(hop.to);
    expect(from, `表 ${hop.from} 不存在`).toBeDefined();
    expect(to, `表 ${hop.to} 不存在`).toBeDefined();

    const missing: string[] = [];
    if (!from?.has(hop.fromCol)) missing.push(`${hop.from}.${hop.fromCol}`);
    if (!to?.has(hop.toCol)) missing.push(`${hop.to}.${hop.toCol}`);

    expect(
      missing,
      `对账链路断了：${missing.join("、")} 不存在。\n  用途：${hop.why}\n` +
        "  这条断了**不会有编译错误也不会有别的测试失败**，" +
        "要到月底对账对不上才发现 —— 所以在这里拦住。",
    ).toEqual([]);
  });

  it("新出现的跨表同名业务键必须被分类", () => {
    if (!schema.size) return;

    const unclassified = unclassifiedBusinessKeys(tables);

    expect(
      unclassified,
      "这些列名出现在多张表里，但既没登记归属、也没登记为同名不同义。\n  " +
        unclassified.join("\n  ") +
        "\n→ 它要么是外键（登记进 KEY_OWNERS，写明指向哪张表的哪一列），" +
        "要么是同名不同义（登记进 NAME_COLLISIONS 并写清差别）。\n" +
        "  留着不分类的后果：下一个按名字 join 的人会连错，而且连错了不报错。",
    ).toEqual([]);
  });

  it("支付资料原申请键和typed操作人保持各自命名域，不伪造跨族外键", () => {
    for (const column of ["request_no", "actor_no"]) {
      expect(COLLISION_MEMBERS[column]).toContain("mch_pay_service_application");
      expect(resolveReference(tables, "mch_pay_service_application", column)).toBeNull();
    }
    expect(NAME_COLLISIONS.request_no).toContain("source_caller/source_scope");
    expect(NAME_COLLISIONS.actor_no).toContain("actor_realm");
  });

  it("登记的归属真实存在 —— 指向不存在的表或列即失效", () => {
    if (!schema.size) return;
    const broken = Object.entries(KEY_OWNERS)
      .filter(([key, o]) => !schema.get(o.table)?.has(o.col ?? key))
      .map(([key, o]) => `${key} → ${o.table}.${o.col ?? key}`);
    expect(
      broken,
      `KEY_OWNERS 里这些归属指向了不存在的表或列：${broken.join("、")}`,
    ).toEqual([]);
  });

  it("登记的同名冲突仍然存在 —— 解决了要删登记", () => {
    if (!schema.size) return;
    const stale = Object.keys(NAME_COLLISIONS).filter((k) => {
      const n = [...schema.values()].filter((cols) => cols.has(k)).length;
      return n < 2;
    });
    expect(
      stale,
      `以下列名已不再跨表冲突，请从 NAME_COLLISIONS 删除：${stale.join("、")}`,
    ).toEqual([]);
  });

  it("python 侧解析出同一套表与列 —— 两种语言的解析器不能分叉", () => {
    // gen-test-schema.py 用 python 重放同一批迁移，生成 H2 建表脚本。
    // 语言不同没法共用 scripts/lib/ddl.mjs，只能靠这条断言把它拴住。
    //
    // 分叉的后果是**单测跑在一套 schema 上、线上跑在另一套**：
    // python 侧曾经字典序排文件（V15 在 V2 前），ALTER 整批被丢弃而没有任何报错。
    const p = join(ROOT, "backend/shop-app/src/test/resources/schema-test.sql");
    if (!existsSync(p) || !schema.size) return;
    const h2 = readFileSync(p, "utf8");

    const inH2 = new Set(
      [...h2.matchAll(/CREATE TABLE(?: IF NOT EXISTS)?\s+(\w+)/gi)].map((m) => m[1]!),
    );
    // 与 gen-test-schema.py 一致，支付服务已独立，主库后依次重放密钥与发票迁移。
    const histories = [
      "backend/shop-app/src/main/resources/db/migration",
      "backend/secret/secret-store/src/main/resources/db/secret",
      "backend/invoice/invoice-domain/src/main/resources/db/invoice",
    ];
    for (const history of histories) expect(existsSync(join(ROOT, history)), history).toBe(true);
    const fixtureSchema = readColumnNames(ROOT, histories) as Map<string, { cols: string[] }>;
    // sync-print-test-schema.py applies the same projection after replay.
    const print = JSON.parse(readFileSync(join(ROOT, "backend/scripts/print-test-schema.json"), "utf8"));
    const expected = new Set(fixtureSchema.keys());
    for (const name of print.retired) expected.delete(name);
    for (const name of Object.keys(print.design)) expected.add(name);
    // gen-test-schema.py 将到货批次和种子一起改名。两侧都必须只有对应阶段的表名。
    expect(fixtureSchema.has("ful_batch")).toBe(true);
    expect(fixtureSchema.has("cmt_arrival_batch")).toBe(false);
    expect(inH2.has("ful_batch")).toBe(false);
    expect(inH2.has("cmt_arrival_batch")).toBe(true);
    expected.delete("ful_batch");
    expected.add("cmt_arrival_batch");
    // Exact native-owner omissions belong to the shared H2 policy, never an ad hoc table exemption.
    const projectionPolicy = JSON.parse(readFileSync(join(ROOT, "backend/scripts/h2-fixture-policy.json"), "utf8"));
    const nativeAbsent = new Set<string>(projectionPolicy.entries
      .filter((entry: any) => entry.datasource === "PRIMARY"
        && ["NATIVE_OWNER_ABSENT", "NATIVE_OWNER_ABSENT_WITH_COMMON_ALTERS"].includes(entry.mode))
      .flatMap((entry: any) => entry.absentTables));
    const onlyJs = [...expected].filter((t) => !inH2.has(t) && !nativeAbsent.has(t));
    const onlyPy = [...inH2].filter((t) => !expected.has(t));
    const unexpectedNative = [...nativeAbsent].filter((t) => inH2.has(t));
    expect(
      { onlyJs, onlyPy, unexpectedNative },
      "JS 与 python 解析出的表集合或原生 owner 缺席策略不一致 —— 重跑 npm run gen:erd 与 gen-test-schema.py",
    ).toEqual({ onlyJs: [], onlyPy: [], unexpectedNative: [] });
  });
  const tenant = [{ from: "tenant_no", to: "tenant_no" }];
  const ref = (from: string, col: string, to: string, toCol = col, scope = tenant) => ({ from, col, to, toCol, scope });
  const byColumn = (col: string) => relations(tables).filter((r: any) => r.col === col);

  // A global marketing owner would fabricate checkout edges and lose tenant scope.
  it("quote_no 保留营销、统一定价、结算与渠道四族的限定关系", () => {
    expect(byColumn("quote_no")).toEqual([
      ref("mkt_quote_revision", "quote_no", "mkt_quote"),
      ref("ord_price_quote_line", "quote_no", "ord_price_quote"),
      ref("ord_price_quote_allocation", "quote_no", "ord_price_quote"),
      ref("ord_pricing_funding_source", "quote_no", "ord_price_quote"),
      ref("ord_industry_order_source", "quote_no", "ord_price_quote"),
      ref("ord_checkout_confirmation", "quote_no", "ord_checkout_quote"),
      ref("ord_channel_import", "quote_no", "ord_channel_quote", "quote_no", [
        ...tenant, { from: "entity_no", to: "entity_no" }, { from: "store_no", to: "store_no" },
        { from: "admission_no", to: "admission_no" },
      ]),
    ]);
  });

  it.each([
    ["prn_route_version", "route_no", "prn_route_catalog", "route_no"],
    ["prn_request", "policy_version_no", "prn_policy_version", "policy_version_no"],
    ["sv_recharge", "plan_no", "sv_recharge_plan", "plan_no"],
    ["sv_statement", "plan_no", "sv_recharge_plan", "plan_no"],
    ["ord_pricing_template", "active_revision_no", "ord_pricing_template_revision", "revision_no"],
    ["ord_store_pricing_config", "active_revision_no", "ord_store_pricing_revision", "revision_no"],
  ])("统一新增关系 %s.%s 保留真实目标列及 tenant", (from, col, to, toCol) => {
    expect(resolveReference(tables, from, col)).toEqual(ref(from, col, to, toCol));
  });

  it("新领域身份保留原根、来源作用域与版本上下文", () => {
    const local = [...tenant, { from: "entity_no", to: "entity_no" }, { from: "store_no", to: "store_no" }];
    const cases = [
      ref("ord_checkout_confirmation", "guest_no", "mbr_guest_registration", "guest_no", local),
      ref("ord_channel_preparation", "admission_no", "ord_channel_import", "admission_no", local),
      ref("ord_channel_import", "preparation_no", "ord_channel_preparation", "preparation_no",
        [...local, { from: "admission_no", to: "admission_no" }]),
      ref("ord_channel_import", "policy_no", "ord_channel_policy", "policy_no",
        [...local, { from: "channel_store_key", to: "channel_store_key" }]),
      ref("ord_channel_after_sale_line", "decision_no", "ord_channel_after_sale", "decision_no",
        [...local, { from: "admission_no", to: "admission_no" }]),
      ref("retail_channel_order_source", "party_no", "retail_channel_party", "party_no",
        [...local, { from: "channel_store_key", to: "channel_store_key" }]),
      ref("ord_channel_fulfillment_evidence", "fulfillment_no", "ord_industry_fulfillment", "fulfillment_no",
        [...local, { from: "order_no", to: "order_no" }, { from: "sub_order_no", to: "sub_order_no" }]),
      ref("rtl_channel_selection", "revision_no", "rtl_channel_selection_revision", "revision_no",
        [{ from: "entity_no", to: "entity_no" }, { from: "store_no", to: "store_no" },
          { from: "selection_no", to: "selection_no" }]),
      ref("rtl_channel_selection_draft", "selection_no", "rtl_channel_selection", "selection_no",
        [{ from: "entity_no", to: "entity_no" }, { from: "store_no", to: "store_no" }]),
      ref("ord_offline_record_event", "record_no", "ord_offline_record"),
      ref("mch_operating_entity", "owner_user_no", "usr_account", "user_no"),
      ref("mch_resource_occupation", "owner_no", "mch_booking_owner", "owner_no", local),
      ref("mch_resource_occupation", "execution_no", "ord_service_execution", "execution_no", local),
      ref("mch_resource_occupation_segment", "resource_no", "mch_resource", "resource_no",
        [...tenant, { from: "entity_no", to: "entity_no" }]),
      ref("pmt_brand_cost_fact", "source_no", "pmt_brand_cost_source", "source_no",
        [...tenant, { from: "source_type", to: "source_type" }]),
      ref("pmt_brand_coupon_command", "source_no", "pmt_brand_coupon_source", "source_no",
        [...tenant, { from: "management_no", to: "management_no" }, { from: "brand_no", to: "brand_no" },
          { from: "entity_no", to: "entity_no" }]),
    ];
    for (const expected of cases) {
      expect(resolveReference(tables, expected.from, expected.col), `${expected.from}.${expected.col}`).toEqual(expected);
      // A reference cannot survive loss of one part of its real source scope.
      for (const pair of expected.scope) {
        const incomplete = new Map(tables);
        const source = tables.get(expected.from);
        incomplete.set(expected.from, { ...source, cols: source.cols.filter((c: any) => c.name !== pair.from) });
        expect(resolveReference(incomplete, expected.from, expected.col)).toBeNull();
      }
    }
  });

  it("规划命令、原库存凭证与独立授权族不伪造成全局外键", () => {
    const protocols: Record<string, string[]> = {
      resource_command_no: ["ord_service_execution", "prd_execution_retention", "prd_execution_retention_route"],
      planned_resource_command_no: ["mch_booking_owner", "mch_resource_command", "mch_resource_occupation"],
      confirmation_operation_no: ["prd_stock_lock", "prd_execution_retention"],
      source_confirmation_no: ["prd_execution_retention", "prd_execution_retention_route"],
      retention_no: ["prd_execution_retention", "prd_execution_retention_route"],
      authorization_no: ["ord_ent_authorization", "ord_external_certificate_use"],
      owner_user_no: ["mch_entity", "mch_store_entity_claim"],
      resource_no: ["mbr_brand_audience_snapshot", "pmt_brand_cost_snapshot"],
      revision_no: ["ord_channel_fulfillment_evidence"],
      receipt_no: ["ord_channel_fulfillment_evidence"],
      party_no: ["ord_industry_order_source"],
      preparation_no: ["pts_refund_preparation_line"],
      record_no: ["sv_statement"],
      plan_no: ["ord_food_stock_bridge_command"],
      request_no: ["mch_store_opening_request", "mch_entity_creation_request"],
    };
    for (const [col, sources] of Object.entries(protocols)) for (const from of sources) {
      expect(schema.get(from)?.has(col), `${from}.${col} really exists`).toBe(true);
      expect(resolveReference(tables, from, col), `${from}.${col}`).toBeNull();
    }
    const extended = new Map(tables);
    extended.set("unreviewed_guest", { cols: ["guest_no", "tenant_no", "entity_no", "store_no"].map(name => ({ name })), uniques: new Set() });
    expect(resolveReference(extended, "unreviewed_guest", "guest_no")).toBeNull();
    expect(unclassifiedBusinessKeys(extended).some((entry: string) => entry.startsWith("guest_no（"))).toBe(true);
  });

  it("统一打印及品牌角色键归属不因抽取 resolver 而丢失", () => {
    expect(KEY_OWNERS.active_job_no).toEqual({ table: "prn_job", col: "job_no" });
    expect(KEY_OWNERS.from_brand_no).toEqual({ table: "mch_brand", col: "brand_no" });
    expect(KEY_OWNERS.to_brand_no).toEqual({ table: "mch_brand", col: "brand_no" });
    expect(KEY_OWNERS.collection_entity_no).toEqual({ table: "mch_entity", col: "entity_no" });
  });

  it("source_line_no 仅包含结算行实际存在的 scope 列", () => {
    expect(resolveReference(tables, "ord_service_execution_unit", "source_line_no"))
      .toEqual(ref("ord_service_execution_unit", "source_line_no", "ord_checkout_line", "source_line_no", [
        ...tenant, { from: "caller", to: "caller" },
        { from: "source_operation_no", to: "operation_no" },
        { from: "sub_order_no", to: "sub_order_no" },
      ]));
  });

  it("quote_no 两根不连自身或跨族，结算确认不连营销报价", () => {
    for (const root of ["mkt_quote", "ord_price_quote", "ord_checkout_quote", "ord_channel_quote"]) {
      expect(schema.get(root)?.has("quote_no")).toBe(true);
      expect(resolveReference(tables, root, "quote_no"), root).toBeNull();
      expect(byColumn("quote_no").filter((r: any) => r.from === root)).toEqual([]);
      expect(columnBadge(tables, root, "quote_no")).not.toContain('fk');
    }
    expect(byColumn("quote_no").filter((r: any) =>
      (r.from.startsWith("ord_checkout_") && r.to === "mkt_quote") ||
      (r.from.startsWith("mkt_") && r.to === "ord_checkout_quote")
    )).toEqual([]);
  });

  it("仅 operation.current_quote_no 引用 tenant 内结算报价", () => {
    const expected = ref("ord_checkout_operation", "current_quote_no", "ord_checkout_quote", "quote_no");
    expect(byColumn("current_quote_no")).toEqual([expected]);
    expect(resolveReference(tables, "ord_checkout_operation", "current_quote_no")).toEqual(expected);
    expect(columnBadge(tables, "ord_checkout_operation", "current_quote_no")).toBe('<i class="k fk">FK</i>');
    const extended = new Map(tables);
    extended.set("unreviewed_operation", { cols: [{ name: "current_quote_no" }, { name: "tenant_no" }], uniques: new Set() });
    expect(resolveReference(extended, "unreviewed_operation", "current_quote_no")).toBeNull();
    expect(columnBadge(extended, "unreviewed_operation", "current_quote_no")).toBe("");
  });

  it("quote_no 未审计来源表拒绝分类和 FK，保留 UK 优先", () => {
    const extended = new Map(tables);
    extended.set("unreviewed_quote", { cols: [{ name: "quote_no" }, { name: "tenant_no" }], uniques: new Set() });
    expect(resolveReference(extended, "unreviewed_quote", "quote_no")).toBeNull();
    expect(relations(extended).filter((r: any) => r.from === "unreviewed_quote")).toEqual([]);
    expect(columnBadge(extended, "unreviewed_quote", "quote_no")).toBe("");
    expect(unclassifiedBusinessKeys(extended).filter((x: string) => x.startsWith("quote_no（"))).toEqual([
      `quote_no（出现在 ${[...tables.keys()].filter((table) => COLLISION_MEMBERS.quote_no.includes(table)).concat("unreviewed_quote").join("、")}）`,
    ]);
    extended.get("unreviewed_quote").uniques.add("quote_no");
    expect(columnBadge(extended, "unreviewed_quote", "quote_no")).toBe('<i class="k uk">UK</i>');
    expect(resolveReference(extended, "unreviewed_quote", "quote_no")).toBeNull();
  });

  it("voucher_no 保留积分两条与储值三条同族关系且不跨族、不连根、不 self", () => {
    expect(byColumn("voucher_no").some((r: any) => r.from.startsWith("sv_") && r.to === "pts_voucher"), "stored-value must never reference points voucher").toBe(false);
    expect(byColumn("voucher_no").some((r: any) => r.from.startsWith("pts_") && r.to === "sv_voucher"), "points must never reference stored-value voucher").toBe(false);
    expect(byColumn("voucher_no")).toEqual([
      ref("pts_ledger_entry", "voucher_no", "pts_voucher", "voucher_no", []),
      ref("pts_pool_flow", "voucher_no", "pts_voucher", "voucher_no", []),
      ref("sv_entry", "voucher_no", "sv_voucher"),
      ref("sv_posting_line", "voucher_no", "sv_voucher"),
      ref("sv_statement", "voucher_no", "sv_voucher"),
    ]);
    for (const t of ["pts_voucher", "sv_voucher"]) {
      expect(resolveReference(tables, t, "voucher_no")).toBeNull();
    }
    expect(relations(tables).some((r: any) => r.from === r.to)).toBe(false);
  });

  it.each([
    ["pmt_migration_decision", "plan_no", "ent_migration_plan", "plan_no", tenant],
    ["ent_migration_import", "plan_no", "ent_migration_plan", "plan_no", tenant],
    ["ent_legacy_coupon_operation", "source_order_no", "ord_pay_group", "pay_group_no", tenant],
    ["ent_sale_reservation", "grant_no", "ent_grant", "grant_no", tenant],
    ["pmt_pay_coupon_projection", "grant_no", "ent_grant", "grant_no", tenant],
    ["ord_checkout_payment_request", "actor_account_no", "mch_account", "mch_account_no", tenant],
    ["stl_payment_operation", "actor_account_no", "mch_account", "mch_account_no", tenant],
    ["pmt_activity_reservation", "tier_no", "pmt_recharge_tier", "tier_no", [...tenant, { from: "version_no", to: "version_no" }]],
    ["prd_store_catalog_version", "catalog_no", "prd_store_catalog", "catalog_no", [...tenant, { from: "entity_no", to: "entity_no" }]],
  ])("限定正向关系 %s.%s 保留目标列和全部 scope", (from, col, to, toCol, scope) => {
    const expected = ref(from as string, col as string, to as string, toCol as string, scope as typeof tenant);
    expect(resolveReference(tables, from, col)).toEqual(expected);
    expect(relations(tables)).toContainEqual(expected);
    const uniqueSource = ["pmt_migration_decision", "ent_migration_import", "prd_store_catalog_version"].includes(from as string);
    expect(columnBadge(tables, from, col)).toBe(uniqueSource ? '<i class="k uk">UK</i>' : '<i class="k fk">FK</i>');
    const description = describeRelation(expected);
    expect(description).toContain(`${from}.${col} → ${to}.${toCol}`);
    for (const pair of scope as typeof tenant) expect(description).toContain(`${from}.${pair.from} = ${to}.${pair.to}`);
  });

  it("已审计 USER buyer 指 user_no，套餐多态 buyer 不连用户；confirmation 与迁移 return 保留 tenant", () => {
    expect(byColumn("buyer_no")).toEqual([
      ref("ord_industry_order_source", "buyer_no", "usr_account", "user_no"),
      ref("ord_checkout_operation", "buyer_no", "usr_account", "user_no"),
      ref("ord_checkout_confirmation", "buyer_no", "usr_account", "user_no"),
      ref("ord_checkout_payment_request", "buyer_no", "usr_account", "user_no"),
      ref("stl_payment_operation", "buyer_no", "usr_account", "user_no"),
      ref("ord_manual_service_admission", "buyer_no", "usr_account", "user_no"),
    ]);
    expect(resolveReference(tables, "mch_plan_purchase", "buyer_no")).toBeNull();
    expect(byColumn("confirmation_no")).toEqual([
      ref("ord_create_intent", "confirmation_no", "ord_checkout_confirmation"),
      ref("ord_checkout_operation", "confirmation_no", "ord_checkout_confirmation"),
      ref("ord_service_execution", "confirmation_no", "ord_checkout_confirmation"),
    ]);
    expect(byColumn("return_no")).toEqual([ref("ent_migration_return", "return_no", "pmt_migration_return")]);
  });

  it.each([
    ["ent_ledger", "instance_no", "ent_instance", "instance_no"],
    ["ent_use_reversal", "usage_no", "ent_usage", "usage_no"],
    ["sv_lot", "recharge_no", "sv_recharge", "recharge_no"],
    ["sv_entry", "lot_no", "sv_lot", "lot_no"],
    ["pay_ent_exception_action", "exception_no", "pay_ent_exception", "exception_no"],
    ["pay_ent_recon_diff", "recon_no", "pay_ent_recon_run", "recon_no"],
    ["ent_migration_plan", "stage_no", "ent_migration_stage", "stage_no"],
    ["ent_migration_plan", "alias_no", "ent_migration_alias", "alias_no"],
    ["ent_legacy_coupon_operation", "checkout_no", "ord_legacy_coupon_checkout", "checkout_no"],
    ["ent_migration_asset", "import_no", "ent_migration_import", "import_no"],
    ["ent_migration_return", "return_no", "pmt_migration_return", "return_no"],
    ["ent_legacy_coupon_issue", "target_template_no", "ent_template", "template_no"],
    ["ent_grant", "template_version_no", "ent_template", "version_no"],
    ["sv_recharge", "activity_version_no", "pmt_activity_version", "version_no"],
  ])("真实普通/角色引用 %s.%s → %s.%s", (from, col, to, toCol) => {
    expect(resolveReference(tables, from, col)).toEqual(ref(from, col, to, toCol));
    expect(relations(tables)).toContainEqual(ref(from, col, to, toCol));
  });

  it("协议/条件/局部键的每个实际源表均无无条件 FK", () => {
    const negatives: Record<string, string[]> = {
      receipt_no: ["stl_payment", "ent_migration_return"],
      source_event_no: ["sys_outbox", "pmt_effect_projection"],
      entry_no: ["pts_ledger_entry", "ent_ledger"],
      line_no: ["prd_stock_alignment_line", "sv_posting_line"],
      execution_no: ["ord_refund_execution", "ord_refund_obligation"],
      actor_account_no: ["mch_staff_log"],
      plan_no: ["pts_topup_plan", "ent_migration_plan"],
      source_order_no: ["ent_usage"],
      grant_no: ["ent_instance", "ent_grant"],
      tier_no: ["pmt_recharge_tier"],
      catalog_no: ["prd_store_catalog"],
    };
    for (const [col, sources] of Object.entries(negatives)) for (const from of sources) {
      expect(schema.get(from)?.has(col), `${from}.${col} really exists`).toBe(true);
      expect(resolveReference(tables, from, col), `${from}.${col}`).toBeNull();
      expect(byColumn(col).filter((r: any) => r.from === from), `${from}.${col}`).toEqual([]);
      expect(columnBadge(tables, from, col), `${from}.${col}`).not.toContain('fk');
    }
  });

  const fixture = (source = ["buyer_no", "tenant_no"], target = ["user_no", "tenant_no"], uniques: string[] = []) => new Map([
    ["ord_checkout_operation", { cols: source.map(name => ({ name })), uniques: new Set(uniques) }],
    ["usr_account", { cols: target.map(name => ({ name })), uniques: new Set() }],
  ]);
  it("目标角色列及 scope 双方列必须存在；badge 使用同一真实 resolver", () => {
    for (const f of [fixture(undefined, ["tenant_no"]), fixture(["buyer_no"]), fixture(undefined, ["user_no"]), fixture(["tenant_no"])]) {
      expect(relations(f)).toEqual([]);
      expect(columnBadge(f, "ord_checkout_operation", "buyer_no")).toBe("");
    }
    expect(relations(fixture())).toEqual([ref("ord_checkout_operation", "buyer_no", "usr_account", "user_no")]);
    expect(columnBadge(fixture(), "ord_checkout_operation", "buyer_no")).toBe('<i class="k fk">FK</i>');
    expect(columnBadge(fixture(undefined, undefined, ["buyer_no"]), "ord_checkout_operation", "buyer_no")).toBe('<i class="k uk">UK</i>');
    expect(columnBadge(fixture(undefined, ["tenant_no"], ["buyer_no"]), "ord_checkout_operation", "buyer_no")).toBe('<i class="k uk">UK</i>');
  });

  it.each(["unit_no", "action_no", "source_line_no", "source_operation_no", "declaration_no",
    "receipt_no", "source_event_no", "actor_account_no", "execution_no", "entry_no", "line_no", "catalog_no", "voucher_no", "tier_no", "plan_no", "source_order_no", "grant_no",
    "snapshot_no", "legal_entity_no", "occupation_no", "start_command_no", "logical_demand_no",
    "issuer_entity_no", "rule_version_no", "expense_entity_no", "buyer_no", "request_no", "actor_no"])("审计冲突 %s 未知新成员必须拒绝分类及 edge", col => {
    const extended = new Map(tables);
    extended.set("unreviewed_table", { cols: [{ name: col }, { name: "tenant_no" }], uniques: new Set() });
    expect(resolveReference(extended, "unreviewed_table", col)).toBeNull();
    expect(columnBadge(extended, "unreviewed_table", col)).toBe("");
    expect(unclassifiedBusinessKeys(extended).some((x: string) => x.startsWith(`${col}（`) && x.includes("unreviewed_table"))).toBe(true);
  });

  it("新增占用与品牌键已审计，局部需求及跨族快照不伪造 FK", () => {
    const debt = unclassifiedBusinessKeys(tables);
    for (const key of ["quote_no", "snapshot_no", "legal_entity_no", "occupation_no", "start_command_no",
      "logical_demand_no", "issuer_entity_no", "rule_version_no", "expense_entity_no", "buyer_no"]) {
      expect(debt.some((entry: string) => entry.startsWith(`${key}（`)), key).toBe(false);
    }
    expect(byColumn("snapshot_no")).toEqual([]);
    expect(byColumn("logical_demand_no")).toEqual([]);
    for (const source of ["mch_resource_occupation_unit", "mch_resource_occupation_segment", "mch_resource_occupation_bucket"]) {
      expect(resolveReference(tables, source, "occupation_no")).toEqual(ref(source, "occupation_no", "mch_resource_occupation",
        "occupation_no", [...tenant, { from: "entity_no", to: "entity_no" }]));
    }
    for (const source of ["mch_resource_occupation", "mch_resource_occupation_unit"]) {
      expect(resolveReference(tables, source, "start_command_no")).toEqual(ref(source, "start_command_no", "mch_resource_command",
        "command_no", [...tenant, { from: "entity_no", to: "entity_no" }]));
    }
    for (const [col, sources] of Object.entries({
      legal_entity_no: ["mch_brand", "mbr_brand_audience_snapshot"],
      issuer_entity_no: ["pmt_brand_cost_rule", "pmt_brand_cost_snapshot", "pmt_brand_cost_statement"],
      expense_entity_no: ["pmt_brand_cost_statement", "pmt_brand_cost_fact"],
    })) for (const source of sources) {
      expect(resolveReference(tables, source, col)).toEqual(ref(source, col, "mch_entity", "entity_no"));
    }
  });

  it("品牌费用规则版本匹配完整发行范围，任一 scope 列缺失就拒绝关系", () => {
    const source = "pmt_brand_cost_snapshot", target = "pmt_brand_cost_rule";
    const scope = [...tenant, ...["management_no", "brand_no", "issuer_entity_no"].map(name => ({ from: name, to: name }))];
    expect(resolveReference(tables, source, "rule_version_no"))
      .toEqual(ref(source, "rule_version_no", target, "rule_version_no", scope));
    for (const table of [source, target]) for (const pair of scope) {
      const missing = new Map(tables);
      const def = tables.get(table);
      missing.set(table, { ...def, cols: def.cols.filter((col: any) => col.name !== pair.from) });
      expect(resolveReference(missing, source, "rule_version_no"), `${table}.${pair.from}`).toBeNull();
    }
  });

  it("全登记 owner 和限定引用目标及 scope 列真实存在", () => {
    for (const [from, owners] of Object.entries(TABLE_KEY_OWNERS) as [string, Record<string, any>][]) for (const [col, owner] of Object.entries(owners)) {
      expect(schema.get(from)?.has(col), `${from}.${col}`).toBe(true);
      expect(schema.get(owner.table)?.has(owner.col ?? col)).toBe(true);
      for (const pair of owner.scope ?? []) {
        expect(schema.get(from)?.has(pair.from)).toBe(true);
        expect(schema.get(owner.table)?.has(pair.to)).toBe(true);
      }
    }
  });

  it("原两条 points LINEAGE 是实际生产关系", () => {
    for (const from of ["pts_ledger_entry", "pts_pool_flow"]) expect(relations(tables)).toContainEqual(ref(from, "voucher_no", "pts_voucher", "voucher_no", []));
  });

  it("条件说明保留真实链路及限定语义", () => {
    expect(NAME_COLLISIONS.source_order_no).toContain("SERVICE_USE");
    expect(NAME_COLLISIONS.source_order_no).toContain("ord_store_order.store_order_no");
    expect(NAME_COLLISIONS.grant_no).toContain("MIGRATION_BASELINE");
    expect(NAME_COLLISIONS.grant_no).toContain("ent_migration_asset.baseline_no");
    expect(NAME_COLLISIONS.execution_no).toContain("PRF-");
    expect(NAME_COLLISIONS.execution_no).toContain("ord_points_refund_execution");
    expect(NAME_COLLISIONS.execution_no).toContain("ord_refund_execution");
  });

});

// The actual parsed coordination table has a discriminator, never a bare scope_no FK.
describe("shared marketing counter fence lineage", () => {
  const tables = readDdlSchema(ROOT);
  it("keeps ENTITY and PLATFORM scope_no conditional on tenant and scope_kind", () => {
    const columns = tables.get("mkt_counter_campaign_fence")?.cols.map((c: any) => c.name);
    expect(columns).toEqual(["tenant_no", "scope_kind", "scope_no", "revision"]);
    expect(KEY_OWNERS.scope_no).toBeUndefined();
    expect(resolveReference(tables, "mkt_counter_campaign_fence", "scope_no")).toBeNull();
    expect(relations(tables).filter((r: any) => r.from === "mkt_counter_campaign_fence")).toEqual([]);
    expect(NAME_COLLISIONS.scope_no).toContain("tenant_no+scope_kind");
    expect(NAME_COLLISIONS.scope_no).toContain("ENTITY");
    expect(NAME_COLLISIONS.scope_no).toContain("PLATFORM");
  });
  it("rejects an unknown scope_no source instead of granting a global collision exemption", () => {
    const unknown = new Map(tables);
    unknown.set("unreviewed_scope_owner", { cols: [{ name: "scope_no" }], uniques: new Set() });
    expect(unclassifiedBusinessKeys(unknown).some((key: string) =>
      key.startsWith("scope_no（") && key.includes("unreviewed_scope_owner"))).toBe(true);
    expect(resolveReference(unknown, "unreviewed_scope_owner", "scope_no")).toBeNull();
  });
});
