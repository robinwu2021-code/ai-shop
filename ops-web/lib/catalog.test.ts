import { expect, test } from "vitest";
import { subjects, delta } from "./catalog";
test("allowlist trims duplicates and rejects the shared tenant", () => {
  expect(subjects(" A, B，A\nC ")).toEqual(["A","B","C"]);
  expect(() => subjects("*")).toThrow();
});
test("publish identifies added and removed permissions", () => {
  expect(delta(["a","b"],["b","c"])).toEqual({ added:["c"], removed:["a"] });
});
test("template tab reads independently of global role administration", async () => {
  const { readFileSync } = await import("node:fs");
  const nav = readFileSync(new URL("./nav.ts", import.meta.url), "utf8");
  expect(nav).toMatch(/\/iam\?tab=templates".*iam:template:read/);
});
