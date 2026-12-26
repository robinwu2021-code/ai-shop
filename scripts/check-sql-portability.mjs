#!/usr/bin/env node
/**
 * SQL 方言闸门：**新写的 SQL 必须能在 MySQL 9 上跑。**
 *
 * 线上、测试库、本机都是 MySQL 9（见 docs/technical/reference/正式数据库清单.md、
 * deploy/tencent/mysql97/README.md），MariaDB 已停用。所以只查 MariaDB 独有的写法：
 * 每一条都在 MySQL 9.7 上实跑过，确实报错。MySQL 自己的写法（utf8mb4_0900_*、MEMBER OF、多值索引）直接放行。
 *
 * ⚠️ **已应用的迁移是只读的**（改一个字符 Flyway checksum 就对不上，线上起不来），
 * 所以历史进基线，只准变短；它们在 MySQL 上由 FlywayMysql9MigrationSql 在执行时改写。
 *
 * 不看两类文件，因为 MySQL 不会照原样执行它们：
 *   · H2 测试建表脚本（application-h2db.yml 的 schema-locations）：MySQL 版由 gen-mysql-test-schema.py 转换出来，那一份照查
 *   · src/test/java：直接在测试库上执行的，写错了测试自己会红；其余是喂给迁移改写器、结构解析器的老写法
 *
 * 用法：node scripts/check-sql-portability.mjs [--check]
 */
import { readFileSync, readdirSync, statSync, existsSync } from "node:fs";
import { join, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { maskSqlNoise } from "./lib/sql-mask.mjs";

const ROOT = join(fileURLToPath(import.meta.url), "../..");
export const SCAN_ROOTS = Object.freeze(["backend", "backend-plugins/shop-industry-beauty", "backend-plugins/shop-commerce-integration"]);

/**
 * 每条规则要能**指出替代写法** —— 只说「不许用」的闸门，人会绕过去而不是改对。
 *
 * `re` 用 `g` 标志，因为一个文件里可能有多处，报第一处会让人以为只有一处。
 */
const RULES = [
  {
    id: "uca1400-collation",
    // 前面要有空白或等号：replace("utf8mb4_uca1400_ai_ci", …) 这种只提名字的不是 SQL
    re: /(?<=[\s=])utf8mb4_uca1400[a-z0-9_]*/gi,
    side: "MariaDB",
    why: "MariaDB 11.4+ 独有的 UCA 14.0.0 排序规则，MySQL 没有这个名字",
    /*
     * 首选删掉整条、跟随库默认：与已有表 join 时两边排序规则不同会报 Illegal mix of collations，
     * 而 H2 不解析 COLLATE，本地测不出来（2026-08-31 的 V284__event_consumed 就是这样）。
     */
    fix: "删掉整条 ENGINE/CHARSET/COLLATE，跟随库默认；确实要写就用 utf8mb4_0900_ai_ci，并确认与它 join 的表是同一个",
  },
  {
    id: "create-index-if-not-exists",
    re: /CREATE\s+(?:UNIQUE\s+)?INDEX\s+IF\s+NOT\s+EXISTS/gi,
    side: "MariaDB",
    why: "MySQL 的 CREATE INDEX 不接受 IF NOT EXISTS",
    fix: "Flyway 迁移本来就只跑一次，直接去掉 IF NOT EXISTS",
  },
  {
    id: "drop-index-if-exists",
    re: /DROP\s+INDEX\s+IF\s+EXISTS/gi,
    side: "MariaDB",
    why: "MySQL 的 DROP INDEX 不接受 IF EXISTS",
    fix: "去掉 IF EXISTS；不确定索引在不在就先查 information_schema",
  },
  {
    id: "alter-column-if-exists",
    re: /(?:ADD|DROP|MODIFY|CHANGE)\s+COLUMN\s+IF\s+(?:NOT\s+)?EXISTS/gi,
    side: "MariaDB",
    why: "MySQL 的 ALTER TABLE 子句不接受 IF (NOT) EXISTS",
    fix: "去掉；迁移只跑一次，幂等靠 Flyway 的版本号而不是靠 SQL",
  },
  {
    id: "mariadb-returning",
    re: /\b(?:INSERT|REPLACE|DELETE)\b[\s\S]{0,400}?\bRETURNING\b/gi,
    side: "MariaDB",
    why: "MariaDB 的 INSERT/DELETE ... RETURNING，MySQL 没有",
    fix: "改成先写后读，或用 LAST_INSERT_ID()",
  },
  {
    id: "mariadb-sequence",
    re: /\b(?:CREATE\s+SEQUENCE|NEXTVAL\s*\(|PREVIOUS\s+VALUE\s+FOR)\b/gi,
    side: "MariaDB",
    why: "MariaDB 的序列对象，MySQL 没有",
    fix: "用 AUTO_INCREMENT，或沿用项目现有的 BizKey 发号",
  },
  {
    id: "mariadb-persistent-column",
    re: /\bAS\s*\([\s\S]{1,200}?\)\s*PERSISTENT\b/gi,
    side: "MariaDB",
    why: "生成列的 PERSISTENT 是 MariaDB 拼法",
    fix: "写成 STORED",
  },
];

/** H2 测试直接加载的建表脚本，名单以测试配置为准 */
function h2Scripts(root) {
  const dir = join(root, "backend/shop-app/src/test/resources");
  const config = join(dir, "application-h2db.yml");
  const line = existsSync(config) ? readFileSync(config, "utf8").match(/^\s*schema-locations:(.*)$/m) : null;
  return new Set(line ? [...line[1].matchAll(/classpath:([^,\s]+)/g)].map((m) => join(dir, m[1])) : []);
}

/** 扫 SQL 迁移，以及 Java 里手写的 SQL（@Select/@Update/... 与文本块） */
function targets(root, scanRoots) {
  const out = [];
  const h2 = h2Scripts(root);
  const skipped = (p) => h2.has(p) || (p.endsWith(".java") && p.split(sep).join("/").includes("/src/test/java/"));
  function walk(d) {
    for (const f of readdirSync(d)) {
      const p = join(d, f);
      if (statSync(p).isDirectory()) {
        if (f === "target" || f === "node_modules" || f === ".git") continue;
        walk(p);
      } else if ((f.endsWith(".sql") || f.endsWith(".java")) && !skipped(p)) {
        out.push(p);
      }
    }
  }
  for (const dir of scanRoots) {
    if (existsSync(join(root, dir))) walk(join(root, dir));
  }
  return out;
}

/** 行号：报「哪一行」比报「哪个文件」有用得多 —— 大迁移动辄几百行 */
function lineOf(src, idx) {
  return src.slice(0, idx).split(/\r\n|\r|\n/).length;
}

/**
 * 有界静态提取：每个 Java 普通字符串 / textblock 独立扫描，不拼接、不求值。
 * Java 注释和字符字面量先跳过；SQL 注释/字符串交给唯一 maskSqlNoise。
 * offsets 将 Java 基本转义解码后的每个字符映回源码，\\n 不会伪造文件行号。
 * 不实现 Unicode 预处理、完整 textblock 缩进语义或运行时 SQL 分析。
 */
function javaSqlPayloads(source) {
  const payloads = [];
  const escapes = { n: "\n", r: "\r", t: "\t", b: "\b", f: "\f", s: " ",
    '"': '"', "'": "'", "\\": "\\" };
  let i = 0;
  while (i < source.length) {
    if (source.startsWith("//", i)) {
      while (i < source.length && source[i] !== "\n" && source[i] !== "\r") i++;
    } else if (source.startsWith("/*", i)) {
      const end = source.indexOf("*/", i + 2);
      i = end < 0 ? source.length : end + 2;
    } else if (source[i] === "'") {
      i++;
      while (i < source.length) {
        if (source[i] === "\\") i += 2;
        else if (source[i++] === "'") break;
      }
    } else if (source[i] === '"') {
      const delimiter = source.startsWith('"""', i) ? '"""' : '"';
      i += delimiter.length;
      let text = "";
      const offsets = [];
      while (i < source.length && !source.startsWith(delimiter, i)) {
        const offset = i;
        let value = source[i++];
        if (value === "\\" && i < source.length) {
          const escaped = source[i++];
          // Java textblock line continuation contributes no SQL characters.
          if (escaped === "\n") continue;
          if (escaped === "\r") { if (source[i] === "\n") i++; continue; }
          value = escapes[escaped] ?? `\\${escaped}`;
        }
        text += value;
        for (let n = 0; n < value.length; n++) offsets.push(offset);
      }
      i += delimiter.length;
      payloads.push({ text, offsets });
    } else {
      i++;
    }
  }
  return payloads;
}

export function scanSqlPortability(root, scanRoots = SCAN_ROOTS) {
  const baseline = join(root, "backend/known-sql-dialect.txt");
  const hits = [];
  for (const p of targets(root, scanRoots)) {
    const source = readFileSync(p, "utf8");
    const payloads = p.endsWith(".java") ? javaSqlPayloads(source) : [{ text: source }];
    for (const payload of payloads) {
      const src = maskSqlNoise(payload.text);
      for (const r of RULES) {
        r.re.lastIndex = 0;
        let m;
        while ((m = r.re.exec(src)) !== null) {
          hits.push({
            file: relative(root, p),
            line: lineOf(source, payload.offsets ? payload.offsets[m.index] : m.index),
            id: r.id,
            side: r.side,
            why: r.why,
            fix: r.fix,
            text: m[0].replace(/\s+/g, " ").slice(0, 60),
          });
          if (m[0].length === 0) r.re.lastIndex++;   // 防零宽匹配死循环
        }
      }
    }
  }

  const known = existsSync(baseline)
    ? new Set(readFileSync(baseline, "utf8").split("\n").map((l) => l.trim())
        .filter((l) => l && !l.startsWith("#")))
    : new Set();

  /**
   * 基线的键是 **文件 + 规则**，不带行号。
   * 带行号的话，同一个文件里插一行注释就会让所有条目「变新」——
   * 那种闸门第二天就会被人加 `--no-verify` 绕过去。
   */
  const keyOf = (h) => `${h.file}\t${h.id}`;
  const fresh = hits.filter((h) => !known.has(keyOf(h)));
  const stale = [...known].filter((k) => !hits.some((h) => keyOf(h) === k));
  return { hits, fresh, stale, knownCount: known.size };
}

function main() {
  const { hits, fresh, stale, knownCount } = scanSqlPortability(ROOT);
  const freshKeys = new Set(fresh.map((h) => `${h.file}\t${h.id}`));
  const byFile = new Map();
  for (const h of hits) {
    if (!byFile.has(h.file)) byFile.set(h.file, []);
    byFile.get(h.file).push(h);
  }

  console.log(`SQL 方言扫描｜命中 ${hits.length} 处 / ${byFile.size} 个文件（已知欠账 ${knownCount} 条）`);
  if (fresh.length) {
    console.log(`\n★ 新增 ${fresh.length} 处：`);
    for (const h of fresh) {
      console.log(`   ${h.file}:${h.line}`);
      console.log(`     [${h.side} 独有] ${h.text}`);
      console.log(`     为什么不行：${h.why}`);
      console.log(`     改成：${h.fix}`);
    }
  }
  if (stale.length) {
    console.log(`\n✅ 基线里这 ${stale.length} 条已经不再命中，删掉：`);
    for (const k of stale) console.log(`      ${k.replace("\t", "  ")}`);
  }

  const check = process.argv.includes("--check");
  if (check && fresh.length) {
    console.error(`\n✗ ${freshKeys.size} 个文件用了 MySQL 跑不了的 SQL。`);
    console.error("  线上与测试库都是 MySQL 9，按上面每条的「改成」改。backend/known-sql-dialect.txt 只收历史迁移，不再往里加。");
    process.exit(1);
  }
  if (check && stale.length) {
    console.error(`\n✗ 基线里有 ${stale.length} 条已经不再命中了，删掉它。`);
    console.error("  留着的话那个文件将来把方言写回去也不会有人发现 —— 名单上的是免检的。");
    process.exit(1);
  }
  if (!fresh.length && !stale.length) console.log("\n✓ 没有新增的方言依赖");
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main();
