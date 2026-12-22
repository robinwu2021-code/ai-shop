/**
 * 端上调的是固定 URL（路径不带参数），控制器注解还是带编号的路径，中间由网关按
 * `biz-noid-aliases.tsv` 改写（TDD-接口路径不带参数-全量）。对账脚本拿端上的调用去比控制器之前，
 * 先用这里换回现有端点，否则每一条都会被报成「后端没有」。
 *
 * 只认表里有的行，不猜：表里没有的原样返回，照旧由各脚本判成缺口。
 */
import { readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const TABLE = join(
  resolve(dirname(fileURLToPath(import.meta.url)), "../.."),
  "backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv",
);

/** `方法 固定路径` → `{ method, path }`（现有端点，路径带 `{名}`） */
const ALIASES = new Map(
  readFileSync(TABLE, "utf8").split("\n")
    .filter((l) => l.trim() && !l.startsWith("#"))
    .map((l) => l.split("\t"))
    .map(([method, path, template, target]) => [`${method} ${path}`, { method: target || method, path: template }]),
);
if (ALIASES.size < 100) throw new Error(`固定 URL 映射表只读到 ${ALIASES.size} 行 —— 表挪了位置或换了格式`);

/** 端上一次调用落到的现有端点；不是固定 URL 的原样返回。 */
export function realEndpoint(method, path) {
  const m = method.toUpperCase();
  return ALIASES.get(`${m} ${path}`) ?? { method: m, path };
}

/**
 * 只知道路径、不知道方法时用：路径自己，加上它各方法改写后落到的现有路径。
 * 自己也要留着 —— `/ops/scene-channel` 的 GET 是控制器里真有的，只有 POST 是改写来的。
 */
export function realPaths(path) {
  return [path, ...["GET", "POST"].map((m) => ALIASES.get(`${m} ${path}`)?.path).filter(Boolean)];
}
