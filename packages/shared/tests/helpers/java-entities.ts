// 扫描 Java 实体：entity-alignment（旧单库）与 member-entity-alignment（会员营销库）共用。
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

export const ROOT = join(import.meta.dirname, "../../../..");
export const BACKEND = join(ROOT, "backend");

/** BaseEntity 已经提供的字段，实体自己不再声明 */
export const BASE_FIELDS = new Set([
  "id", "tenantNo", "createdAt", "createdBy", "updatedAt", "updatedBy", "version", "deleted",
]);

export const camel = (s: string) =>
  s.split("_").map((p, i) => (i ? p[0]!.toUpperCase() + p.slice(1) : p)).join("");

/** 收集 backend 下所有 `@TableName("xxx")` 的实体，键是表名 */
export function scanEntities(dir: string, out = new Map<string, { file: string; fields: Set<string>; source: string }>(), splitAudit = false) {
  for (const e of readdirSync(dir)) {
    if (e === "target" || e === "node_modules") continue;
    const p = join(dir, e);
    if (statSync(p).isDirectory()) scanEntities(p, out, splitAudit);
    else if (e.endsWith(".java")) {
      let src = readFileSync(p, "utf8");
      const table = src.match(/@TableName\("(\w+)"\)/)?.[1];
      if (!table) continue;
      // shop.audit.table-shape 在同一表名下切换两种互斥结构，不能取字段并集。
      const t = splitAudit && table === "sys_audit_log" && e === "SysAuditLog.java"
        ? "legacy.sys_audit_log" : table;
      const seen = new Set<string>([p]);
      let child = src;
      let childFile = p;
      for (;;) {
        const parent = child.match(/\bclass\s+\w+\s+extends\s+(\w+)/)?.[1];
        if (!parent || parent === "BaseEntity") break;
        const imported = child.match(new RegExp(`import\\s+([\\w.]+\\.${parent});`))?.[1];
        const samePackage = join(childFile, "..", `${parent}.java`);
        const parentFile = existsSync(samePackage) ? samePackage : imported
          ? join(childFile.slice(0, childFile.indexOf("/src/main/java/")), "src/main/java", ...imported.split(".")) + ".java" : null;
        if (!parentFile || !existsSync(parentFile)) throw new Error(`Cannot resolve entity parent ${parent}: ${p}`);
        if (seen.has(parentFile)) throw new Error(`Cyclic entity inheritance: ${p}`);
        seen.add(parentFile);
        childFile = parentFile;
        child = readFileSync(parentFile, "utf8");
        src += "\n" + child;
      }
      // `private Long x;` / `private List<String> y;` / `private Map<String, X> z;`
      // `@TableField("col")` 显式映射优先 —— 全库改名（merchant_no→entity_no）后
      // 字段名与列名分离是常态，对齐要按**实际映射到的列**算。
      // 带初始值的字段（`private String favoriteType = TYPE_GOODS;`）同样是映射。
      // Getter/Setter 等字段注解可以位于 TableField 与字段之间，必须整组读取。
      const fields = new Set(
        [...src.matchAll(
          /((?:@[\w.]+(?:\([^)]*\))?\s*)*)private\s+[\w.]+(?:<[^>]*>)?(?:\[\])?\s+(\w+)\s*(?:=[^;]*)?;/g,
        )].map((m) => {
          const column = m[1]!.match(/@(?:[\w]+\.)*TableField\(\s*"(\w+)"\s*\)/)?.[1];
          return column ? camel(column) : m[2]!;
        }),
      );
      /*
       * 同一张表可能有两个实体：过渡期老实体只改了表名、新实体在新模块里（TDD-物流模块 批 1：
       * FulShipment 与 LgsWaybill 都映射 lgs_waybill）。这条检查要回答的是「这一列有没有人读得到」，
       * 所以按**所有实体字段的并集**对账 —— 只取最后扫到的那个，会因为目录顺序误报过渡用的那一个。
       */
      const prev = out.get(t);
      out.set(t, prev
        ? { file: `${prev.file} + ${p.slice(ROOT.length + 1)}`, fields: new Set([...prev.fields, ...fields]), source: prev.source + "\n" + src }
        : { file: p.slice(ROOT.length + 1), fields, source: src });
    }
  }
  return out;
}
