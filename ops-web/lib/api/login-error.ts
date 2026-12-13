// 登录 / 第二因子失败 → 给人看的一句话。
//
// 登录页原先直接显示后端或 http 层的通用文案，结果是：
// - 密码错了，后端回 10401（UNAUTHORIZED），页面写「登录已失效，请重新登录」—— 他根本还没登录过；
// - 登录服务没起来，网关回 502，页面写「服务器错误」—— 分不清是密码问题还是系统问题，只会反复重试。
// 这里按「是谁的问题、下一步做什么」分开说。
// 后端对「用户不存在」与「密码错误」故意回同一个错（防用户名探测），所以前端也只说「用户名或密码错误」。
import { isApiError } from "./error";

/** 后端 ErrorCode（shop-base ErrorCode）里登录会用到的几个 */
const UNAUTHORIZED = 10401;
const TOO_MANY_REQUESTS = 10429;

export type LoginStep = "login" | "verify";
type Translate = (key: string) => string;

export function loginErrorMessage(error: unknown, step: LoginStep, t: Translate): string {
  if (!isApiError(error)) return error instanceof Error && error.message ? error.message : t("common.failed");
  const code = error.code;
  if (code === UNAUTHORIZED || code === 401) return t(step === "verify" ? "login.badCode" : "login.badCredentials");
  if (code === TOO_MANY_REQUESTS || code === 429) return t("login.tooManyAttempts");
  if (code === -1) return t("login.serviceUnreachable");
  // 网关回的 502/503/504：后端服务没起来或超时（响应体不是 JSON，code 就是 HTTP 状态）
  if (code === 502 || code === 503 || code === 504) return t("login.serviceUnavailable");
  if (code >= 500 && code < 600) return t("login.serviceError");
  return error.message || t("common.failed");
}
