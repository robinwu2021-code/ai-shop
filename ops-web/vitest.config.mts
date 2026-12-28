import { defineConfig } from "vitest/config";
import path from "node:path";

// lib纯函数默认node；页面挂载场景在测试文件内显式启用happy-dom。
export default defineConfig({
  test: {
    include: ["lib/**/*.test.ts", "app/payment-center/**/*.test.ts", "app/approvals/**/*.test.ts"],
    environment: "node",
    // Node 25+ 的全局存储需要文件，DOM 测试使用各自窗口的隔离存储。
    execArgv: Number(process.versions.node.split(".")[0]) >= 25 ? ["--no-experimental-webstorage"] : [],
  },
  resolve: {
    alias: { "@": path.resolve(import.meta.dirname) },
  },
});
