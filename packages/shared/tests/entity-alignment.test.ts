// Java 实体与库表的字段对齐。
//
// ═══ 这是守卫体系的盲区 ═══
//
// 已有的守卫覆盖了四条边：
//   契约 ↔ 库      gen-model-align
//   契约 ↔ 前端    wire-alignment
//   库   ↔ 血缘    schema-lineage
//   库   ↔ 单测库  JS/Python 双解析器
//
// **唯独没有「实体 ↔ 库」**。于是迁移里加的每一列，实体不跟也不会有任何症状 ——
// MyBatis-Plus 不会因为实体少一个字段而报错，它只是**读不出那一列**。
// 发现方式通常是：有人写了查询，拿到 null，以为是数据问题。
//
// 真实规模：这条守卫第一次跑起来时，`stl_bill` 的实体落后库 8 列，
// 另有 5 张表**根本没有实体**（共 73 列）。全部是 V20 之后加的。
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
// @ts-expect-error -- 生成器是 .mjs，没有类型声明；它是 DDL 解析的唯一真源
import { readSchema, AUDIT, readShopSchema, MEMBER_MIGRATION_DIR } from "../../../scripts/lib/ddl.mjs";

import { BACKEND, BASE_FIELDS, ROOT, camel, scanEntities } from "./helpers/java-entities";
// @ts-expect-error -- shared evidence validator is an ES module without declarations
import { persistenceOwners } from "../../../scripts/lib/persistence-owners.mjs";


/**
 * 还没有实体的表，**必须登记在这里并写清为什么**。
 *
 * 登记不是豁免，是「知道欠着」。补上实体之后要从这里删掉 ——
 * 删不掉说明还没做完。
 */
const NO_ENTITY_YET: Record<string, string> = {
  sys_sequence: "JdbcDocumentNumberRepository.SEQUENCES 按天登记单据号游标",
  sys_number_range: "CosIdSequences.TABLE 分段申请业务号",
  ivc_channel_application: "V16 通道申请旧结构，服务库当前快照使用通道请求",
  ivc_channel_application_revision: "V16 通道申请修订历史，随旧通道申请保留",
  ivc_channel_application_event: "V16 通道申请事件，随旧通道申请保留",
  ivc_channel_account_revision: "V16 账户修订，当前通道配置并入开票档案",
  ivc_channel_route: "V16 路由已并入 ivc_regime_profile",
  ivc_channel_route_event: "V16 路由事件随旧路由保留",
  ivc_invoice_application_event: "旧申请事件，当前申请直接维护操作人与驳回原因",
  ivc_invoice_delivery: "旧投递表，当前使用发票传输记录",
  mch_brand_financial_change: "既有P6预留品牌财务变更投影；当前没有独立生产读写入口，P6完整阶段仍待交付，不作为本批餐饮数据来源。",
  mkt_counter_campaign_fence: "共享 marketing owner 协调行由 CounterCampaignFenceMapper 显式 exact-PK SQL 维护，SELECT revision 返回 Long；不映射 ORM 实体，不是 beauty 表或业务账。",
  sys_outbox_stream: "平台事件流序号由 JdbcOutboxStore 固定 Source.PLATFORM 的 JdbcTemplate 加锁分配，按 stream_key 查询 next_sequence；采用 source-bound JDBC 适配器，无独立 ORM 实体。",
  sys_outbox_delivery: "平台投递状态由 JdbcOutboxStore 固定 Source.PLATFORM 的 JdbcTemplate 追加、认领和回写，按投递 id 或 event_no/handler_id 查询；采用 source-bound JDBC 适配器，无独立 ORM 实体。",
  sys_outbox_operation: "平台重放/跳过审计由 JdbcOutboxStore 固定 Source.PLATFORM 的 JdbcTemplate 追加，按 request_id 查询幂等操作；采用 source-bound JDBC 适配器，无独立 ORM 实体。",
  prd_stock_sync_operation: "库存同步幂等操作由 StockReconcileService 的 JdbcTemplate 维护，按 operation_no 读取结果并按门店查询历史，映射 OperationResult/OperationRecord 与 JSON 结果；已有 JDBC/record 模型，无独立 ORM 实体。",
  prd_stock_alignment_batch: "库存初始对齐批次由 StockAlignmentService 的 JdbcTemplate 维护，按 batch_no/entity_no/store_no 查询 Batch 并生成 BatchView；已有 JDBC/record 工作流模型，无独立 ORM 实体。",
  prd_stock_alignment_line: "库存初始对齐明细由 StockAlignmentService 的 JdbcTemplate 追加和回写，按 batch_no/line_no 查询 StoredLine 并生成 LineView；已有 JDBC/record 快照模型，无独立 ORM 实体。",
  ord_refund_coupon_scope: "退款券分摊冻结范围由 RefundObligationMapper 的持久 SQL 写入并按 order_no 查询，RefundCouponScopeServiceImpl/RefundObligationServiceImpl 读写 Scope record 的 JSON 快照；采用 SQL mapper/record 模型，无独立 ORM 实体。",
  lgs_push_event: "物流推送审计由 PushIngestion 通过 JdbcTemplate 追加与回写，按事件号定点读取，不使用 ORM 实体。",
  lgs_precheck_cache: "渠道预检缓存由 LogisticsPortImpl 通过 JdbcTemplate 读写，按运单身份定点读取，不使用 ORM 实体。",
  lgs_update_log: "物流更新审计由 WaybillUpdateAudit 通过 JdbcTemplate 追加并按运单查询，不使用 ORM 实体。",
};

// shedlock 进这里而不是 NO_ENTITY_YET：**它不是欠账，是框架自管表**。
// 表结构由 ShedLock 硬编码（列名不能改），读写全在 JdbcTemplateLockProvider 内部，
// 配一个实体反而会让人以为可以用它读锁状态 —— 而那样读到的是不带锁语义的快照。
/*
 * 会话与登录日志六张进这里而不是 NO_ENTITY_YET：**它们不是欠账，是有意不配实体**。
 *
 * <p>读写全在 `shop-auth-store` 的 SessionDao / LoginLogDao 里，用 `JdbcClient`
 * 原生 SQL（按 token_hash 单点查、按 user_no 取登录史、GC 的 DELETE）。
 * 配一个 MyBatis 实体的害处是实在的：数据域是 MyBatis-Plus 的拦截器，
 * 有了实体这些表就会被它看见 —— 而它们恰恰不该被按业务归属过滤
 * （撤销轮询与失败登录流按用途就是跨用户的）。
 * 同 shedlock 那条：配实体反而会让人以为可以那样用它。
 */
const IGNORE = new RegExp("^(flyway_schema_history|sys_idempotent|sys_outbox|shedlock"
  + "|(usr|mch|ops)_(session|login_log))$");

/** 返回既无 ORM 实体、也无精确非 ORM 登记的业务表。 */
function unregisteredBusinessTables(
  schemaTables: Iterable<string>,
  entities: ReadonlyMap<string, unknown>,
  registrations: Readonly<Record<string, string>>,
): string[] {
  return [...schemaTables]
    .filter((t) => !IGNORE.test(t) && !entities.has(t) && !sqlOwners.has(t) && !Object.hasOwn(registrations, t));
}

const entities = existsSync(BACKEND) ? scanEntities(BACKEND, new Map(), true) : new Map();
const schema: Map<string, { cols: { name: string }[] }> = readShopSchema(ROOT, entities.keys());
for (const [table, entity] of scanEntities(join(ROOT, "backend-plugins"))) {
  if (schema.has(table) && !entities.has(table)) entities.set(table, entity);
}
/*
 * 会员营销的表在自己的库（db/n_member），由 member-entity-alignment.test.ts 对；这里从两边都拿掉。
 * 旧库里同前缀、已没有实体的表是搬库前的旧结构，也不再归本文件管。
 * 求团询价（mkt_request / mkt_quote）、集单期（pmt_period）、内容位（mkt_content_slot）不是会员营销的，照旧在这里报。
 */
const memberSchema = readSchema(ROOT, [MEMBER_MIGRATION_DIR]);
for (const table of memberSchema.keys()) {
  // 专题的 mapper 走商品库，会员营销库里那份只是副本，仍归本文件
  if (table.startsWith("prd_topic")) continue;
  schema.delete(table);
  entities.delete(table);
}
for (const table of [...schema.keys()]) {
  if (/^(mbr|pmt|ent|sv|mkt)_/.test(table) && !/^(mkt_(request|quote|content_slot)|pmt_period$)/.test(table)
      && !entities.has(table)) schema.delete(table);
}
const sqlOwners = persistenceOwners(ROOT, JSON.parse(readFileSync(join(ROOT, "scripts/lib/persistence-owners.json"), "utf8")));
// 只登记具体生产 SQL，注释与同名文案不能作为读写证据。
const bindings: Record<string, string> = JSON.parse(readFileSync(join(ROOT, "scripts/lib/direct-sql-bindings.json"), "utf8"));
for (const [table, file] of Object.entries(bindings)) {
  const src = readFileSync(join(ROOT, file), "utf8");
  const literals = [...src.matchAll(/"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\/\/[^\n]*|\/\*[\s\S]*?\*\//g)]
    .filter(m => m[0].startsWith('"')).map(m => m[0]).join("\n");
  if (!/^backend(-plugins)?\/.*\/src\/main\/java\/.*\.java$/.test(file)
      || !new RegExp("\\b(?:from|into|update|join)\\s+\x60?" + table + "\\b", "i").test(literals)) {
    throw new Error("Missing SQL binding for " + table + " in " + file);
  }
  sqlOwners.add(table);
}
for (const table of sqlOwners) {
  if (!schema.has(table) && !memberSchema.has(table)) throw new Error(`Persistence owner names a missing table: ${table}`);
}

/** SQL adapters are mappings too: require their real table binding and every business column. */
const SQL_PERSISTENCE: Record<string, string> = {
  prd_stock_sync_operation: "shop-gateway/src/main/java/ai/neargo/shop/invbridge/StockReconcileService.java",
  prd_stock_alignment_batch: "shop-gateway/src/main/java/ai/neargo/shop/invbridge/StockAlignmentService.java",
  prd_stock_alignment_line: "shop-gateway/src/main/java/ai/neargo/shop/invbridge/StockAlignmentService.java",
  ord_refund_coupon_scope: "shop-core/src/main/java/ai/neargo/shop/trade/order/mapper/RefundObligationMapper.java",
  ord_refund_obligation: "shop-core/src/main/java/ai/neargo/shop/trade/order/mapper/RefundObligationMapper.java",
  ...Object.fromEntries(["sys"].flatMap((prefix) =>
    ["stream", "delivery", "operation"].map((suffix) => [
      `${prefix}_outbox_${suffix}`,
      "shop-store-mybatis/src/main/java/ai/neargo/shop/event/outbox/runtime/JdbcOutboxStore.java",
    ]))),
};

const withoutJavaComments = (src: string) => src.replace(
  /"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\/\/[^\n]*|\/\*[\s\S]*?\*\//g,
  (token) => token.startsWith('"') ? token : " ",
);

/** Read the first Java call argument, respecting quotes and nested calls. */
function firstArgument(src: string, start: number): string {
  let depth = 0;
  let quoted = false;
  for (let i = start; i < src.length; i++) {
    const ch = src[i];
    if (quoted) {
      if (ch === "\\") i++;
      else if (ch === '"') quoted = false;
    } else if (ch === '"') quoted = true;
    else if (ch === "(") depth++;
    else if (ch === ")") {
      if (!depth) return src.slice(start, i);
      depth--;
    } else if (ch === "," && !depth) return src.slice(start, i);
  }
  return "";
}

/** Expand string concatenation only; SQL parameters and mapper arguments are never part of SQL. */
function sqlForTable(src: string, table: string): string[] {
  const clean = withoutJavaComments(src);
  const variables = new Map<string, string>();
  const prefix = table.match(/^(sys|inv)_outbox_/);
  if (prefix && clean.includes(`("${prefix[1]}")`)) variables.set("source.prefix", prefix[1]!);
  if (table === "inv_event_consumed" && clean.includes('"inv_event_consumed".equals(inbox)'))
    variables.set("inbox", table);
  const expand = (expression: string): string => [...expression.matchAll(/"(?:\\.|[^"\\])*"|\b[a-zA-Z_]\w*(?:\.\w+)*\b/g)]
    .map((m) => m[0].startsWith('"') ? m[0].slice(1, -1) : variables.get(m[0]) ?? " ").join("");
  for (const match of clean.matchAll(/(?:String\s+|this\.)(\w+)\s*=\s*([^;]+);/g)) {
    variables.set(match[1]!, expand(match[2]!.replace(/\bcatalogPrefix\s*\+/, "")));
  }
  const sql: string[] = [];
  for (const match of clean.matchAll(/(?:(?:jdbc|writer|db)\.\w+|@(Select|Insert|Update|Delete))\s*\(/g)) {
    const expression = firstArgument(clean, match.index! + match[0].length);
    const text = expand(expression);
    if (!/^\s*(SELECT|INSERT|UPDATE|DELETE)\b/i.test(text)) continue;
    if (!new RegExp(`(?:FROM|INTO|UPDATE)\\s+${table}\\b`, "i").test(text)) continue;
    sql.push(text);
  }
  return sql;
}

function mappedSqlColumns(src: string, table: string): Set<string> {
  // SQL string values and comments do not prove a column is mapped.
  const sql = sqlForTable(src, table).join("\n").replace(/'(?:''|\\.|[^'])*'|--[^\n]*|\/\*[\s\S]*?\*\//g, " ");
  return new Set([...sql.matchAll(/\b[a-z][a-z0-9_]*\b/g)].map((m) => m[0]));
}

function hasSqlTableBinding(src: string, table: string): boolean {
  return sqlForTable(src, table).length > 0;
}

/** 库里的业务列（去掉 BaseEntity 那八列），转成 camelCase */
const businessCols = (table: string) =>
  (schema.get(table)?.cols ?? [])
    .map((c) => camel(c.name))
    .filter((c) => !AUDIT.has(c) && !BASE_FIELDS.has(c));

describe("Java 实体与库表对齐", () => {
  it("多个字段注解之间的显式列映射仍优先于 Java 字段名", () => {
    const fields = entities.get("trd_shipping_upload")?.fields;
    expect(fields?.has("sourceSnapshot")).toBe(true);
    expect(fields?.has("sourceSnapshotJson")).toBe(false);
  });

  it("打印实体的业务归属与版本字段参与真实列对齐", () => {
    expect(entities.get("prn_agent")?.fields.has("entityNo")).toBe(true);
    expect(entities.get("prn_agent")?.fields.has("version")).toBe(true);
  });

  it("解析到了实体与表 —— 一个都没有多半是路径或注解写法变了", () => {
    expect(schema.size, "没解析到迁移").toBeGreaterThan(20);
    expect(entities.size, "没扫到 @TableName 实体").toBeGreaterThan(10);
  });

/**
 * **刻意不映射**的列：库里有、实体故意不映射。按表按列登记，且要写明为什么。
 *
 * 与「忘了加字段」的区别是**有没有替代读法**：忘了加，那一列就没人读得到；
 * 刻意不映射，是因为读它反而会读到错的东西。
 *
 * ⚠️ 只放到列这一级，不许整表豁免 —— 整表豁免之后，
 * 这张表上任何真正的漏字段都不会再报。
 */
const DELIBERATELY_UNMAPPED: Record<string, Record<string, string>> = {
  sys_audit_log: Object.fromEntries([
    "auditNo", "requestId", "roleSnapshot", "face", "fromStatus", "toStatus", "beforeVersion",
    "afterVersion", "subjectHash", "approvalRef", "evidenceRef",
  ].map(field => [field, "SysAuditRecord 只映射本仓写入列，审批与状态流转列由支付服务写入"])),
  auth_ticket: Object.fromEntries([
    "verifiedType", "verifiedValue", "agreed", "marketCode", "originTokenHash", "originPrincipal", "originKind", "identityNos", "canCreateOwner", "resetMethod", "attempts", "consumedAt",
  ].map(field => [field, "会员码只映射票据公共字段，身份验证与重置字段由各用途 SQL 维护"])),
  ops_staff: Object.fromEntries([
    "roles",
  ].map(field => [field, "角色已迁移到 sys_role_member，OpsStaffRoles 显式停用旧列"])),
  mch_entity: Object.fromEntries([
    "legalSubjectNo", "posPinEnabled", "ownershipChangeNo", "payOnboardingState", "payApprovedRevision", "payApprovedRef", "payRegistrationNo", "payMerchantNo", "invoiceUsage", "payObservedRequestNo", "payObservedActor", "payNextCheckAt", "paySyncedAt",
  ].map(field => [field, "主体通用资料不覆盖归属、POS 验证和支付入驻投影，独立服务按业务命令更新"])),
  mch_role: Object.fromEntries([
    "perms", "originKind", "templateCode", "adoptedRev", "reviewedRev", "adoptedName", "adoptedAt", "activeSource", "activeName",
  ].map(field => [field, "权限与模板采用版本由角色授权模块单独维护"])),
  mch_store: Object.fromEntries([
    "defaultEntityNo", "defaultTaxType", "invoiceTiming", "ownershipChangeNo", "operationalReviewNo",
  ].map(field => [field, "默认主体、开票和归属审批由各业务投影维护，门店资料不回写"])),
  file_media_asset: Object.fromEntries([
    "storageProviderCode", "storageLocationRef",
  ].map(field => [field, "存储后端定位信息保留在库内，媒体资产实体按对象键访问"])),
  prd_goods: {
    pointsConfig: "旧版商品积分配置列保留在已应用 schema；新积分方案不按商品写配置，避免 MyBatis updateById 覆盖遗留值。",
  },
  ord_sub_order: {
    pointsGranted: "旧版积分发放标记保留在已应用 schema；新积分方案以 points voucher 与订单绑定事实实现幂等，不读写该列。",
    openAfterSaleNo:
      "V406 售后占位（一张订单同时只有一张进行中售后，库内 CAS）。只由 AfterSaleSlotMapper 的专用 SQL 读写 ——" +
      "订单流程会先读子单再 updateById，实体若映射它，会把读到的旧占位原样写回，占位就再也释放不掉。",
  },
  sys_pay_channel: {
    markets:
      "V295 起通道×市场在 sys_pay_channel_market 关系表。这一列还在库里（已应用的迁移是冻结的，" +
      "且留着才有回滚余地），但不再被写入 —— 映射它就会有人读到陈旧值，" +
      "那正是「运营改了一张表、领域读另一张，保存成功而改动不生效且不报错」的形状。",
  },
};

  it("实体不缺列 —— 少一个字段 MyBatis 不报错，只是**读不出那一列**", () => {
    const drift: string[] = [];
    for (const [table, { file, fields }] of entities) {
      const waived = DELIBERATELY_UNMAPPED[table] ?? {};
      const missing = businessCols(table)
        .filter((c) => !fields.has(c))
        .filter((c) => !waived[c]);
      if (missing.length) drift.push(`${table}（${file}）缺 ${missing.length} 列：${missing.join("、")}`);
    }
    expect(
      drift,
      "实体落后于库表。MyBatis-Plus 不会因此报错，表现是**查出来是 null**，" +
        "而排查的人会先怀疑数据：\n  " +
        drift.join("\n  ") +
        "\n→ 给实体补上字段。",
    ).toEqual([]);
  });

  it("实体没有库里不存在的字段 —— 那种写入会在运行时才炸", () => {
    const ghost: string[] = [];
    for (const [table, { file, fields, source }] of entities) {
      const cols = new Set(businessCols(table));
      // @TableField(exist = false) 的字段不落库，扫描认不出来，所以只报有把握的：
      // 名字看起来像列（非集合、非 transient）却在库里没有
      const extra = [...fields].filter(
        (f) => !cols.has(f) && !BASE_FIELDS.has(f) && !source
          .match(new RegExp(`exist\\s*=\\s*false[^;]*?\\b${f}\\b|\\b${f}\\b[^;]*?exist\\s*=\\s*false`)),
      );
      if (extra.length) ghost.push(`${table}（${file}）多出：${extra.join("、")}`);
    }
    expect(
      ghost,
      "实体有库里没有的字段。插入/更新时才会炸，而那时是线上：\n  " + ghost.join("\n  "),
    ).toEqual([]);
  });

  it("每张业务表都有实体，或已登记为「知道欠着」", () => {
    const naked = unregisteredBusinessTables(schema.keys(), entities, NO_ENTITY_YET);
    expect(
      naked,
      "这些表没有 Java 实体，也没登记原因：\n  " +
        naked.join("\n  ") +
        "\n→ 要么补实体，要么登记进 NO_ENTITY_YET 并写清何时补。" +
        "\n  留着不管的后果：这张表只能靠手写 SQL 访问，而没人知道它已经建好了。",
    ).toEqual([]);
  });

  it("登记的非 ORM 表通过分类，未登记的新业务表仍被拒绝", () => {
    const probe = "quality_unregistered_business_probe";
    expect(unregisteredBusinessTables([...schema.keys(), probe], entities, NO_ENTITY_YET))
      .toEqual([probe]);
  });

  it("删去真实非 ORM 登记后，真实业务表与未知 probe 都被拒绝", () => {
    const registrations = { ...NO_ENTITY_YET };
    delete registrations.lgs_precheck_cache;
    const probe = "quality_unregistered_business_probe";
    expect(unregisteredBusinessTables([...schema.keys(), probe], entities, registrations).sort())
      .toEqual([probe, "lgs_precheck_cache"].sort());
  });

  it("已验证 SQL owner 可独立提供分类，未知来源仍被拒绝", () => {
    const registrations = { ...NO_ENTITY_YET };
    delete registrations.sys_outbox_stream;
    expect(sqlOwners.has("sys_outbox_stream")).toBe(true);
    expect(unregisteredBusinessTables(["sys_outbox_stream", "quality_unregistered_sql_probe"], entities, registrations))
      .toEqual(["quality_unregistered_sql_probe"]);
  });

  it("已有积分、物流登记与新增 JDBC owner 表共同参与分类", () => {
    const tables = ["lgs_precheck_cache", "lgs_push_event", "sys_outbox_stream", "prd_stock_sync_operation",
      "prd_stock_alignment_batch", "prd_stock_alignment_line", "ord_refund_coupon_scope",
      "sys_outbox_delivery", "sys_outbox_operation"];
    for (const table of tables) {
      expect(schema.has(table), `真实迁移缺少 ${table}`).toBe(true);
      expect(entities.has(table), `${table} 应由非 ORM owner 维护`).toBe(false);
    }
    expect(unregisteredBusinessTables(tables, entities, NO_ENTITY_YET)).toEqual([]);
  });

  it("继承的登记键与自带原型键不能放行未知业务表", () => {
    const probe = "quality_unregistered_business_probe";
    const registrations = Object.assign(Object.create({ [probe]: "继承键不是登记" }), NO_ENTITY_YET);
    expect(unregisteredBusinessTables([probe, "toString"], entities, registrations))
      .toEqual([probe, "toString"]);
  });

  it("SQL persistence mappings must bind their table and cover every business column", () => {
    const missing: string[] = [];
    for (const [table, file] of Object.entries(SQL_PERSISTENCE)) {
      const src = readFileSync(join(BACKEND, file), "utf8");
      expect(schema.has(table), `Stale SQL mapping: ${table}`).toBe(true);
      expect(hasSqlTableBinding(src, table), `No real SQL table binding: ${table} in ${file}`).toBe(true);
      const mapped = mappedSqlColumns(src, table);
      // 退款义务由 SQL 与 OrdRefundObligation 共同读写。
      for (const col of schema.get(table)?.cols ?? []) {
        if (!AUDIT.has(col.name) && !mapped.has(col.name) && !entities.get(table)?.fields.has(camel(col.name))) missing.push(`${table}.${col.name} in ${file}`);
      }
    }
    expect(missing, "SQL mapping misses business columns: " + missing.join(", ")).toEqual([]);
  });

  it("SQL coverage rejects missing bindings, missing columns and prose-only mentions", () => {
    const src = 'jdbc.query("SELECT real_column FROM probe", mapper);'
      + ' // missing_column\n String message = "missing_column";';
    expect(hasSqlTableBinding(src, "probe")).toBe(true);
    expect(hasSqlTableBinding(src, "unbound")).toBe(false);
    expect(hasSqlTableBinding('String error = "Missing FROM probe";', "probe")).toBe(false);
    expect(mappedSqlColumns('jdbc.query("SELECT real_column FROM probe WHERE id=?", mapper, "missing_column");', "probe").has("missing_column")).toBe(false);
    expect(mappedSqlColumns(src + 'jdbc.query("SELECT missing_column FROM unrelatedtable", mapper);', "probe").has("missing_column")).toBe(false);
    expect(mappedSqlColumns(src, "probe").has("real_column")).toBe(true);
    expect(mappedSqlColumns(src, "probe").has("missing_column")).toBe(false);
    expect(mappedSqlColumns('/* jdbc.query("SELECT fake FROM probe"); */', "probe").has("fake")).toBe(false);
  });

  it("登记的「欠着」确实还欠着 —— 补完要删登记", () => {
    const stale = Object.keys(NO_ENTITY_YET).filter((t) => entities.has(t));
    expect(stale, `这些表已经有实体了，请从 NO_ENTITY_YET 删除：${stale.join("、")}`).toEqual([]);
  });
});


describe("manual execution permanent authority entity alignment", () => {
  for (const table of ["ord_fulfillment_unit", "ord_execution", "ord_fulfillment"]) {
    it(`${table} declares every business column and inherits actual BaseEntity`, () => {
      const entity = entities.get(table);
      expect(entity).toBeDefined();
      const columns = schema.get(table)?.cols.filter((c: { name: string }) => !AUDIT.has(c.name))
        .map((c: { name: string }) => camel(c.name));
      expect(columns).toBeDefined();
      expect([...entity!.fields].filter(field => !BASE_FIELDS.has(field)).sort()).toEqual(columns!.sort());
      const source = readFileSync(join(ROOT, entity!.file), "utf8");
      expect(source).toMatch(/extends BaseEntity/);
      expect(NO_ENTITY_YET[table]).toBeUndefined();
    });
  }
});
