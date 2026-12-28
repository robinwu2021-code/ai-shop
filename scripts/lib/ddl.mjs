// Flyway 迁移的唯一 DDL 解析器。
//
// ═══ 为什么必须只有一份 ═══
//
// 这套解析逻辑曾经在三个脚本里各写一遍（gen-erd / gen-model-align / gen-test-schema.py），
// 于是同一类 bug 中了三次，每次都是**静默出错**——没有报错，只是产物悄悄不对：
//
//   ① 字典序排文件：V15 排在 V2 前面 → ALTER 在 CREATE TABLE 之前重放，整批被丢弃
//   ② 不认 DROP TABLE：已删的 pts_merchant_quota 在 ER 图上又画了一版
//   ③ 不认 MODIFY COLUMN：改列注释是修正语义的主要手段，不解析就永远显示建表时的旧说法
//
// 每次只在发现问题的那一个脚本里修，另外两个继续错。**修一处等于漏两处**，
// 所以这里合成一份：任何一个消费方发现的解析缺陷，其他消费方自动一起好。
//
// python 侧（gen-test-schema.py）语言不同没法共用，改由
// packages/shared/tests/schema-lineage.test.ts 断言两边解析出的表/列集合一致。

import { readFileSync, readdirSync, existsSync } from "node:fs";
import { join } from "node:path";

export const MIGRATION_DIR = "backend/shop-app/src/main/resources/db/migration";

// 进销存的迁移（db/inventory）已随服务迁到独立仓库 ../inventory（TDD-进销存独立服务与多业态 §2.37），
// 本仓库的生成器与守卫不再读它。

/**
 * 支付库的迁移目录（db/pay，另一条 Flyway 历史，独立部署时是 ai_shop_pay 库）。
 * 默认同样不进 `readSchema`（ER 图、表清单只画平台库）；单测的 H2 脚本（gen-test-schema.py）
 * 把它接在平台迁移后面，所以与 H2 对照的那条守卫要显式带上它。
 */
export const PAY_MIGRATION_DIR = "backend/pay/pay-domain/src/main/resources/db/pay";

/** 会员营销库（n_member）的迁移目录，自己一条 Flyway 历史。默认不进 `readSchema`，对会员营销表的守卫显式带上它。 */
export const MEMBER_MIGRATION_DIR = "backend/shop-core/src/main/resources/db/n_member";

// 元器件的迁移目录（ai_shop_elec）2026-09-30 随元器件迁到独立项目 ai-hxkey，不再在这里扫。

/** 每张表都有、不参与任何业务关系的审计列 */
export const AUDIT = new Set([
  "id", "tenant_no", "created_at", "created_by", "updated_at", "updated_by", "version", "deleted",
]);

// 长的写在前面：`INT` 排在 `INTEGER` 前会先匹配掉前三个字母，类型就记成了 int。
// **少一种类型 = 那一列被静默丢掉**（不是报错，是解析器眼里它不存在）——
// `geo_poi_cache.payload` 是 MEDIUMTEXT，于是实体对齐守卫报「实体多出 payload」，
// 而库里明明有这一列。加类型时顺手想一想：漏掉的那种会以「多出一个字段」的面目出现。
const COL_TYPES =
  "BIGINT|MEDIUMINT|SMALLINT|TINYINT|INTEGER|INT|VARCHAR|CHAR|DATETIME|TIMESTAMP|DATE|TIME"
  + "|MEDIUMTEXT|LONGTEXT|TINYTEXT|TEXT|JSON|DECIMAL|NUMERIC|DOUBLE|FLOAT"
  + "|MEDIUMBLOB|LONGBLOB|BLOB|BOOLEAN|BOOL";
const NOT_A_COLUMN = /^(CHECK|KEY|UNIQUE|PRIMARY|INDEX|CONSTRAINT|FULLTEXT|FOREIGN|SPATIAL)$/i;

/** 把迁移按**版本号数字**拼成一条时间线。字典序会把 V15 排在 V2 前面。 */
function concatMigrations(dir) {
  return readdirSync(dir)
    .filter((f) => f.endsWith(".sql"))
    .sort((a, b) => (parseInt(a.slice(1), 10) || 0) - (parseInt(b.slice(1), 10) || 0))
    .map((f) => readFileSync(join(dir, f), "utf8"))
    .join("\n");
}

const commentOf = (s) => s?.match(/COMMENT\s+'((?:''|\\.|[^'])*)'/i)?.[1]
  .replace(/''/g, "'").replace(/\\(.)/g, "$1") ?? "";

/**
 * 重放全部迁移，得到**当前**的表结构。
 *
 * 返回 `Map<表名, { cols, uniques, indexes, comment }>`，
 * `cols` 是 `{ name, type, nullable, comment }` 数组，顺序即建表顺序（ADD 的追加在后）。
 *
 * @param {string} root 仓库根目录
 */
export function readSchema(root, dirs = [MIGRATION_DIR]) {
  const tables = new Map();
  const present = dirs.map((d) => join(root, d)).filter((d) => existsSync(d));
  if (present.length === 0) return tables;
  // 各目录**各自按版本号排序后再拼**：两条 Flyway 历史都从 V1 开始，
  // 混在一起排会让 inv 的 V1 插到平台的 V1 后面。表是两套互不相干的，
  // 顺序无所谓 —— 但这句要写明，免得以后有人以为编号可以合并。
  return parseSchema(present.map(concatMigrations).join("\n"));
}

export function parseSchema(sql) {
  const tables = new Map();

  for (const { name, body, tail } of createDefinitions(sql)) {
    const cols = [];
    const uniques = new Set();
    const indexes = [];
    // 索引名 → 列规格。**DROP INDEX 是按名字删的**，不记名字就删不掉
    const indexNames = new Map();
    for (const raw of splitTopLevel(body)) {
      const line = raw.trim();
      const u = line.match(/^UNIQUE KEY (\w+) \(([^)]*)\)/i);
      if (u) {
        u[2].split(",").forEach((c) => uniques.add(c.trim()));
        indexNames.set(u[1], null); // 唯一键：记名字以便被 DROP，但不进 indexes
        continue;
      }
      const k = line.match(/^KEY (\w+) \(([^)]*)\)/i);
      if (k) {
        const spec = k[2].replace(/\s+/g, " ");
        indexes.push(spec);
        indexNames.set(k[1], spec);
        continue;
      }
      const c = line.match(new RegExp("^`?(\\w+)`?\\s+(" + COL_TYPES + ")(?![\\w])", "i"));
      if (!c || NOT_A_COLUMN.test(c[1])) continue;
      cols.push({
        name: c[1],
        type: c[2].toLowerCase(),
        nullable: !/NOT NULL/i.test(line),
        comment: commentOf(line),
      });
    }
    tables.set(name, {
      cols,
      uniques,
      indexes,
      indexNames,
      comment: tail.match(/COMMENT\s*=?\s*'([^']*)'/)?.[1] ?? "",
    });
  }

  // 删表要跟着走，否则已废除的表会一直出现在产物里
  // 删掉之后又建的是重建，留新结构
  for (const m of sql.matchAll(/DROP TABLE(?: IF EXISTS)?\s+(\w+)/gi)) {
    const recreated = new RegExp(`CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?\`?${m[1]}\\b`, "i");
    if (!recreated.test(sql.slice(m.index))) tables.delete(m[1]);
  }

  // 表改名要先于列级 ALTER 重放：同一份迁移常常是「先改名，再往新名上加列」。
  // 不认它的话，新表名在 tables 里不存在，后续 ALTER 被 `if (!t) continue` 静默丢掉，
  // 于是那张表的列集合停在改名前 —— 报出来的是「实体多出一堆字段」，
  // 而真正的原因是这个解析器没跟上改名。
  // old→new，供列级 ALTER 阶段回溯：一条 `ADD COLUMN` 若发生在改名**之前**的版本、
  // 但本阶段（改名先于列 ALTER 重放）已经把旧名删了，列会静默丢。记下映射，列阶段兜住。
  const renamed = new Map();
  for (const m of sql.matchAll(/ALTER TABLE\s+(\w+)\s+RENAME TO\s+(\w+)/gi)) {
    const [, from, to] = m;
    const t = tables.get(from);
    if (!t) continue;
    t.name = to;
    tables.delete(from);
    tables.set(to, t);
    renamed.set(from, to);
  }

  // 表注释也会被改。不解析的话，图上和文档里显示的永远是**建表当天**的说法 ——
  // `pts_merchant_ledger` 就一直挂着「额度 + 金额双口径」，而模型早已不是双口径了。
  for (const m of sql.matchAll(/ALTER TABLE\s+(\w+)\s+COMMENT\s*=?\s*'([^']*)'/gi)) {
    const t = tables.get(m[1]);
    if (t) t.comment = m[2];
  }

  // 建表之后独立加/删的索引。**不解析的话产物只反映建表当天的索引** ——
  // 本仓库有 19 条独立索引 DDL 一条都没被看见，而删掉的索引还留在文档里：
  // `pts_user_ledger` 的 `(user_no, biz_type, expire_at)` 在 V30 随 expire_at 一起删了，
  // 文档上却挂到了现在，读的人会照着一个不存在的索引去写查询。
  for (const m of sql.matchAll(
    /CREATE(?:\s+UNIQUE)?\s+INDEX\s+(\w+)\s+ON\s+(\w+)\s*\(([^)]*)\)/gi,
  )) {
    const [, name, table, cols] = m;
    const t = tables.get(table);
    if (!t) continue;
    const spec = cols.replace(/\s+/g, " ").trim();
    if (/UNIQUE/i.test(m[0])) cols.split(",").forEach((c) => t.uniques.add(c.trim()));
    else if (!t.indexes.includes(spec)) t.indexes.push(spec);
    t.indexNames.set(name, spec);
  }
  for (const m of sql.matchAll(/DROP INDEX\s+(\w+)\s+ON\s+(\w+)/gi)) {
    const [, name, table] = m;
    const t = tables.get(table);
    const spec = t?.indexNames?.get(name);
    if (t && spec) {
      t.indexes = t.indexes.filter((i) => i !== spec);
      t.indexNames.delete(name);
    }
  }

  // ALTER 必须重放：只看 CREATE TABLE 得到的是**已被后续迁移改过的旧结构**。
  // 真实踩到过：`ord_sub_order.pickup_code` 在 V6 改名成 `verify_code`，
  // 而报告照旧说「契约的 verifyCode 与库列 pickup_code 不一致」—— 早就一致了。
  // 反向更危险：漏看 ADD COLUMN 会把已有的列报成缺失，照着补一遍就是重复加列。
  //
  // `IF NOT EXISTS` / `IF EXISTS` 必须跳过：不跳的话 `(\w+)` 会把 **IF 当成列名**，
  // 于是解析出一列叫 `if`，而真正那一列不见了 —— SchemaDriftTest 报「列不一致」，
  // 差异里却看不出所以然（踩过一次）。
  // 幂等迁移不是可选风格：一次失败的迁移不该需要人手工进库才能重试（见 V18 的说明），
  // 所以解析器要认它，而不是逼人把 IF NOT EXISTS 去掉。
  // 一条 ALTER 可以带多个子句；只在 SQL 代码中的分号处结束语句，
  // 再按顶层逗号分子句。引号/注释里的分号不能截断 COMMENT 或丢掉后续 ALTER。
  // 下游也直接读取完整子句，不再用 [^;]* 把合法的元数据截短。
  for (const { table, action } of alterActions(sql)) {
    const m = action.match(
      /^(ADD(?:\s+COLUMN)?|RENAME\s+COLUMN|DROP\s+COLUMN|MODIFY(?:\s+COLUMN)?|CHANGE\s+COLUMN)\s+(?:IF\s+(?:NOT\s+)?EXISTS\s+)?`?(\w+)`?(?:\s+([\w()`]+))?([\s\S]*)$/i,
    );
    if (!m) continue;
    const [, opRaw, col, rest, tail] = m;
    // 直接命中优先；命中不到再看它是不是被改名了（列 ALTER 版本早于改名的情况）
    const t = tables.get(table) ?? tables.get(renamed.get(table));
    if (!t) continue;
    switch (opRaw.toUpperCase().replace(/\s+/g, " ")) {
      case "ADD":
      case "ADD COLUMN":
        if (NOT_A_COLUMN.test(col)) break;
        if (!t.cols.some((c) => c.name === col)) {
          t.cols.push({
            name: col,
            type: (rest || "varchar").toLowerCase().replace(/\(.*/, ""),
            nullable: !/NOT NULL/i.test(tail ?? ""),
            comment: commentOf(tail),
          });
        }
        break;
      case "DROP COLUMN":
        t.cols = t.cols.filter((c) => c.name !== col);
        // 索引里也要摘掉。MySQL 会静默这么做，产物不跟着做的话，
        // 文档上就会出现一个引用了不存在列的索引，而读的人会照着它写查询
        t.indexes = t.indexes
          .map((i) => i.split(",").map((c) => c.trim()).filter((c) => c !== col).join(", "))
          .filter(Boolean);
        break;
      case "MODIFY":
      case "MODIFY COLUMN": {
        const hit = t.cols.find((c) => c.name === col);
        if (!hit) break;
        if (rest) hit.type = rest.toLowerCase().replace(/\(.*/, "");
        hit.nullable = !/NOT NULL/i.test(tail ?? "");
        // 只有真写了 COMMENT 才覆盖 —— MODIFY 常用来改类型而不重述注释
        const cm = commentOf(tail);
        if (cm) hit.comment = cm;
        break;
      }
      case "CHANGE COLUMN": {
        // `CHANGE COLUMN a b 类型 …` —— rest 是新名，类型与注释在 tail 里
        const hit = t.cols.find((c) => c.name === col);
        if (!hit || !rest) break;
        hit.name = rest.replaceAll("`", "");
        hit.type = tail.trim().split(/[\s(]/)[0].toLowerCase();
        hit.nullable = !/NOT NULL/i.test(tail);
        hit.comment = commentOf(tail) || hit.comment;
        break;
      }
      case "RENAME COLUMN": {
        // `RENAME COLUMN a TO b` —— rest 是 "TO"，新名在 tail 里
        const to = tail?.trim().split(/\s+/)[0]?.replaceAll("`", "");
        const hit = t.cols.find((c) => c.name === col);
        if (hit && to) hit.name = to;
        break;
      }
    }
  }
  return tables;
}

/** 只要列名的扁平视图 —— 给不关心类型/注释的消费方 */
export function readColumnNames(root, dirs) {
  const out = new Map();
  for (const [name, def] of readSchema(root, dirs)) {
    out.set(name, { cols: def.cols.map((c) => c.name), comment: def.comment });
  }
  return out;
}

/**
 * Mask quotes and comments once so punctuation only has structural meaning in SQL code.
 * Keep literal text in clean for column metadata, replacing comments with whitespace.
 */
function sqlText(sql) {
  // Use UTF-16 offsets, as String.slice and RegExp do (including non-BMP comments).
  const clean = sql.split("");
  const code = sql.split("");
  for (let i = 0; i < sql.length;) {
    const start = i;
    const ch = sql[i];
    const line = (ch === "-" && sql[i + 1] === "-" && /\s|^$/.test(sql[i + 2] ?? "")) || ch === "#";
    const block = ch === "/" && sql[i + 1] === "*";
    if (line || block) {
      if (line) {
        while (i < sql.length && sql[i] !== "\n") i++;
      } else {
        i = sql.indexOf("*/", i + 2);
        if (i < 0) throw new Error("Malformed SQL: unclosed comment");
        i += 2;
      }
      for (let j = start; j < i; j++) clean[j] = code[j] = sql[j] === "\n" ? "\n" : " ";
    } else if (ch === "'" || ch === '"' || ch === "`") {
      i++;
      let closed = false;
      while (i < sql.length) {
        if (sql[i] === "\\") { i += 2; continue; }
        if (sql[i++] !== ch) continue;
        if (sql[i] === ch) { i++; continue; }
        closed = true;
        break;
      }
      if (!closed) throw new Error("Malformed SQL: unclosed quote");
      for (let j = start; j < i; j++) code[j] = " ";
    } else i++;
  }
  return { clean: clean.join(""), code: code.join("") };
}

/** CREATE bodies end at their matching parenthesis; the existing table-tail bound is 600. */
function* createDefinitions(sql) {
  const { clean, code } = sqlText(sql);
  const header = /\bCREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?`?(\w+)`?(?!\w)/gi;
  for (let m; (m = header.exec(clean));) {
    if (code[m.index].toUpperCase() !== "C") continue;
    let start = header.lastIndex;
    while (/\s/.test(clean[start] ?? "")) start++;
    if (code[start] !== "(") throw new Error(`Malformed SQL: missing CREATE body for ${m[1]}`);
    start++;
    const nextCreate = /\bCREATE\s+TABLE\b/gi;
    nextCreate.lastIndex = start;
    const boundary = nextCreate.exec(code)?.index ?? code.length;
    let depth = 1;
    let end = start;
    for (; end < boundary; end++) {
      if (code[end] === ";") throw new Error(`Malformed SQL: unclosed CREATE ${m[1]}`);
      if (code[end] === "(") depth++;
      if (code[end] === ")" && --depth === 0) break;
    }
    if (depth !== 0) throw new Error(`Malformed SQL: unclosed CREATE ${m[1]}`);
    let tailEnd = end + 1;
    let tailDepth = 0;
    while (tailEnd < boundary && tailEnd - end - 1 <= 600 && code[tailEnd] !== ";") {
      if (code[tailEnd] === "(") tailDepth++;
      if (code[tailEnd] === ")" && --tailDepth < 0) throw new Error("Malformed SQL: unmatched table-tail parenthesis");
      tailEnd++;
    }
    if (tailDepth !== 0) throw new Error("Malformed SQL: unclosed table-tail parenthesis");
    if (tailEnd >= boundary || code[tailEnd] !== ";" || tailEnd - end - 1 > 600) {
      throw new Error(`Malformed SQL: missing or oversized table tail for ${m[1]}`);
    }
    yield { name: m[1], body: clean.slice(start, end), tail: clean.slice(end + 1, tailEnd) };
    header.lastIndex = tailEnd + 1;
  }
}

/** Read complete ALTER statements from the same quote/comment mask used by CREATE. */
function* alterActions(sql) {
  const { clean, code } = sqlText(sql);
  const header = /\bALTER\s+TABLE\s+`?(\w+)`?\s+/gi;
  // 反引号在 code 里被抹成空格，表名只能从 clean 认；命中落在引号或注释里的跳过
  for (let m; (m = header.exec(clean));) {
    if (code[m.index].toUpperCase() !== "A") continue;
    const start = header.lastIndex;
    const terminator = code.indexOf(";", start);
    const end = terminator < 0 ? code.length : terminator;
    for (const action of splitTopLevel(clean.slice(start, end))) {
      yield { table: m[1], action };
    }
    header.lastIndex = end + 1;
  }
}

/** Split CREATE definitions and ALTER actions only on commas outside quotes/comments/parentheses. */
function splitTopLevel(body) {
  const { clean, code } = sqlText(body);
  const parts = [];
  let start = 0;
  let depth = 0;
  for (let i = 0; i < code.length; i++) {
    if (code[i] === "(") depth++;
    if (code[i] === ")" && --depth < 0) throw new Error("Malformed SQL: unmatched parenthesis");
    if (code[i] === "," && depth === 0) {
      parts.push(clean.slice(start, i).trim());
      start = i + 1;
    }
  }
  if (depth !== 0) throw new Error("Malformed SQL: unclosed parenthesis");
  if (clean.slice(start).trim()) parts.push(clean.slice(start).trim());
  return parts;
}

// 仅拆出有独立回放契约的历史表，重新出现实体或迁移丢失时阻断。
export function removeHistoricalTables(root, db, schema, entities) {
  const dir = join(root, "docs/technical/design/schema/ddl");
  const { libs } = JSON.parse(readFileSync(join(dir, "flyway-map.json"), "utf8"));
  const historical = parseSchema(readFileSync(join(dir, libs[db].history), "utf8"));
  if (!historical.size) throw new Error("Empty historical schema: " + db);
  for (const name of historical.keys()) {
    if (entities.has(name)) throw new Error("Historical table has a live entity: " + name);
    if (!schema.delete(name)) throw new Error("Historical table missing from migrations: " + name);
  }
}

// 当前模块迁移优先。未从 V1 建表的主库与已搬迁的服务表，按仓内建库快照补齐。
// 旧单库只为仍在部署清单内或显式绑定的 JDBC 表提供迁移依据。
export function readShopSchema(root, entities) {
  const read = f => readFileSync(join(root, f), "utf8");
  const {libs} = JSON.parse(read("docs/technical/design/schema/ddl/flyway-map.json"));
  const current = readSchema(root, ["n_trade_full", "n_service", "n_secret", "cim", "n_job"]
    .flatMap(db => libs[db].sequences));
  const inventory = new Set([...read("docs/technical/reference/数据库表清单.md")
    .matchAll(/^\| `(\w+)` \|/gm)].map(m => m[1]));
  for (const name of entities) inventory.add(name);
  for (const name of ["lgs_precheck_cache", "lgs_push_event", "lgs_update_log"]) inventory.add(name);
  const owners = JSON.parse(read("scripts/lib/persistence-owners.json"));
  const snapshot = name => read("backend/shop-app/src/test/resources/schema-" + name + ".sql");
  const base = parseSchema([snapshot("platform-test"),
    ...libs.n_base.sequences.map(d => concatMigrations(join(root, d)))].join("\n"));
  const fixtures = parseSchema(snapshot("test"));
  const service = parseSchema(snapshot("service-test"));
  const legacy = readSchema(root);
  // 旧平台的同名审计表是 staff_no 结构，新审计投影使用公共库定义。
  const audit = parseSchema(read("docs/technical/design/schema/ddl/02-n_common.sql"));
  current.set("legacy.sys_audit_log", legacy.get("sys_audit_log"));
  current.set("sys_audit_log", audit.get("sys_audit_log"));
  // 这六列只出现在合并后的服务库建表快照，单独跑 invoice 迁移不会创建它们。
  for (const [name, columns] of Object.entries({
    ivc_invoice_application: ["issued_at", "reject_reason", "operator_no"],
    ivc_regime_profile: ["active_account_no", "route_version", "environment"],
  })) {
    const table = current.get(name);
    for (const column of columns) {
      const field = service.get(name).cols.find(c => c.name === column);
      if (!field) throw new Error("Missing service column " + name + "." + column);
      if (!table.cols.some(c => c.name === column)) table.cols.push(field);
    }
  }
  for (const name of inventory) {
    const def = base.get(name) ?? current.get(name) ?? service.get(name) ?? fixtures.get(name) ?? legacy.get(name);
    if (def) current.set(name, def);
  }
  for (const name of Object.keys(owners)) {
    if (!current.has(name) && legacy.has(name)) current.set(name, legacy.get(name));
  }
  return current;
}
