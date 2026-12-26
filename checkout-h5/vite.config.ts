import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";
import { checkoutMock } from "./mock";

// 收银台与 /checkout/v1 同域（安全规范 §2.5：同源、不开 CORS）。本机开发经代理到后端，生产由 nginx 同域分流；
// 静态码建单 /public/standee 转给 ai-shop（STANDEE_API），Host 原样带过去 —— 付款会话只认顾客打开的域名。
// CHECKOUT_MOCK=1 时不代理，挂本机假接口看界面（mock.ts，不进构建产物）
const mock = process.env.CHECKOUT_MOCK === "1";

export default defineConfig({
  resolve: { alias: { "@ai-shop/core": fileURLToPath(new URL("../packages/core/src", import.meta.url)) } },
  build: { target: "es2020", cssCodeSplit: false, sourcemap: false },
  plugins: mock ? [checkoutMock()] : [],
  server: mock ? {} : {
    proxy: {
      "/checkout/v1": { target: process.env.CHECKOUT_API ?? "http://localhost:8081", changeOrigin: false },
      "/public/standee": { target: process.env.STANDEE_API ?? "http://localhost:8080", changeOrigin: false },
    },
  },
  test: { environment: "jsdom" },
});
