// 覆盖范围：认证登录 + 工作台（P-16.1）。端点前缀 /ops/**（C 端是 /mp/**）。
import { ApiError } from "../error";
import type { LoginResp } from "@/lib/types";
import { client } from "../http-client";
import type { Role } from "@/lib/auth";

/** 后端 `/ops/auth/login` 的原样响应。**与 ops-web 的 LoginResp 不同形** */
export interface BackendStaff {
  staffNo: string;
  username: string;
  realName: string;
  roles?: string[];
  perms?: string[];
  businessModules?: string[];
  status?: string;
  /**
   * 数据域（2026-08-11 后端补上）。空 = 不限定。
   *
   * ⚠️ **裁剪尚未生效** —— 后端各域查询还没按它过滤。
   * 前端照常带着它走（`scopeOf()` 一直在做），但别把它当成一道保护。
   */
  merchantNo?: string;
  communityNo?: string;
  pickupNo?: string;
  mustChangePassword?: boolean;
}

interface BackendLogin {
  token?: string | null;
  challenge?: string | null;
  challengeTo?: string | null;
  staff?: BackendStaff | null;
}

/**
 * 后端角色码 → ops-web 角色码。
 *
 * 后端 Perms.ROLE_PERMS 与 ops-web 的联合类型都是十一个岗位（矩阵 §2.3）——
 * 十一个都配齐了（2026-08-11）。认不出来的一律落到最小权限，
 * **不是落到 SUPER_ADMIN**：认不出角色时给全权，是这类映射最坏的失败方式。
 */
const BACKEND_ROLE: Record<string, Role> = {
  SUPER_ADMIN: "SUPER_ADMIN",
  // 这三个是异名同义的历史遗留
  BD: "MERCHANT_BD",
  GOODS_OPS: "PRODUCT_OPS",
  SUPPORT: "CS",
  // 后端 2026-08-11 补的七个，两边同名 —— 列出来而不是靠「认不出就原样返回」，
  // 因为那样一来拼错的角色码也会被当成合法角色放进联合类型
  CAMPAIGN_OPS: "CAMPAIGN_OPS",
  COMMUNITY_OPS: "COMMUNITY_OPS",
  AUDITOR: "AUDITOR",
  FINANCE: "FINANCE",
  RISK: "RISK",
  ANALYST: "ANALYST",
  TECH_OPS: "TECH_OPS",
  // 元器件负责人（V371，2026-09-30），两边同名
  ELEC_ADMIN: "ELEC_ADMIN",
};

/**
 * 导出给 `https/iam.ts` 用：员工列表也要把后端角色码翻成 ops-web 的。
 * **只能有一份** —— 两处各写一份翻译表，改一个角色名就会漏掉另一处，
 * 而漏掉的表现是那一列显示 `role.undefined`（实测过）。
 */
export function toOpsRole(backendRole?: string): Role {
  // 认不出来就当分析员（只读），而不是超管
  return (backendRole && BACKEND_ROLE[backendRole]) || "ANALYST";
}

/**
 * ops-web 角色码 → 后端角色码（{@link BACKEND_ROLE} 的反向表，只在异名同义的三个上有差）。
 *
 * **筛选/查询场景必须过这一层**：员工列表按角色筛选时，前端把 ops-web 的
 * `PRODUCT_OPS` 原样当查询参数发给后端，而库里存的是 `GOODS_OPS`——
 * 请求 200、返回 0 条，界面上看是「筛了没结果」，跟没这个人一样，
 * 而实际上是查询词从一开始就没对上库里的值。
 * 由 `listStaffs` 在发请求前调用。
 */
const OPS_TO_BACKEND: Record<string, string> = Object.fromEntries(
  Object.entries(BACKEND_ROLE).map(([backend, ops]) => [ops, backend]),
);
export function toBackendRole(opsRole?: string): string | undefined {
  return opsRole ? (OPS_TO_BACKEND[opsRole] ?? opsRole) : undefined;
}
import type { DashboardApi } from "../contracts/dashboard";

function mapLogin(raw: BackendLogin, username = ""): LoginResp {
  const staff = raw?.staff;
  if (raw?.challenge) return {
    username, role: "ANALYST", token: "", perms: [],
    challenge: raw.challenge, challengeTo: raw.challengeTo ?? undefined,
  };
  return {
    username: staff?.username ?? username,
    role: toOpsRole(staff?.roles?.[0]), token: raw?.token ?? "", perms: staff?.perms ?? [], businessModules: staff?.businessModules,
    merchantNo: staff?.merchantNo, communityNo: staff?.communityNo, pickupNo: staff?.pickupNo,
    mustChangePassword: staff?.mustChangePassword === true,
  };
}

/** Complete email 2FA without adding a required method to mock DashboardApi implementations. */
export async function verifyLoginChallenge(challenge: string, code: string): Promise<LoginResp> {
  if (!challenge || !/^\d{6}$/.test(code)) throw new Error("A six-digit verification code is required");
  return dashboardHttp.verifyLogin(challenge, code);
}

/** Validate a shared token against the real STAFF backend, even in mock UI mode. */
export async function verifySharedOpsToken(token: string) {
  const response = await fetch(`${process.env.NEXT_PUBLIC_API_BASE || ""}/ops/auth/me`, {
    headers: { Authorization: `Bearer ${token}`, "Accept": "application/json" },
    cache: "no-store",
  });
  // Only an explicit authentication rejection invalidates the session. Network/5xx/
  // malformed responses are retryable and must not erase a potentially valid token.
  if (response.status === 401 || response.status === 403) throw new ApiError(response.status, "Shared operations session is invalid");
  const body = await response.json();
  const staff: BackendStaff | undefined = body?.data;
  if (body?.code === 401 || body?.code === 403 || staff?.status === "DISABLED") throw new ApiError(401, "Shared operations session is invalid");
  if (!response.ok || (body.code !== undefined && body.code !== 0) || !staff?.username || !Array.isArray(staff.roles)) {
    throw new Error("Unable to verify the shared operations session. Please retry.");
  }
  return {
    businessModules: staff.businessModules,
    token, username: staff.username, role: toOpsRole(staff.roles[0]),
    perms: Array.isArray(staff.perms) ? staff.perms.filter((p): p is string => typeof p === "string") : [],
    merchantNo: staff.merchantNo, communityNo: staff.communityNo, pickupNo: staff.pickupNo,
  };
}

export const dashboardHttp: DashboardApi = {
  /*
   * 后端只认凭据，角色由它自己从 STAFF 账号上取 —— 前端传角色等于自己给自己授权。
   *
   * **这里必须做一次映射**：后端返回的是 `{token, staff:{username, roles:[…], perms:[…]}}`，
   * 而 ops-web 用的是扁平的 `{username, role, token}`。直接当 LoginResp 用的话
   * `role` 恒为 undefined —— 而权限判定读的是 `ROLE_PERMS[role]`，
   * 于是**连真后端登录后运营端所有按钮都失效**。mock 下 role 正常，所以开发期看不出来。
   *
   * 角色码两端也不同名（后端 BD / GOODS_OPS / SUPPORT），在这里翻译一次，
   * 不把两套词都放进 Role 联合类型 —— 那只会让「这个角色到底叫什么」有两个答案。
   */
  login: async (username, password) => {
    const raw = await client.post<BackendLogin>("/ops/auth/login", { username, password });
    return mapLogin(raw, username);
  },
  verifyLogin: async (challenge, code) => {
    const raw = await client.post<BackendLogin>("/ops/auth/login/verify", { challenge, code });
    return mapLogin(raw);
  },
  me: async () => {
    const staff = await client.get<BackendStaff>("/ops/auth/me");
    return {
      username: staff?.username ?? "",
      staffNo: staff?.staffNo,
      mustChangePassword: staff?.mustChangePassword,
      role: toOpsRole(staff?.roles?.[0]),
      // me 不换发 token —— 调用方保留手里那张
      token: "",
      perms: staff?.perms ?? [], businessModules: staff?.businessModules,
      merchantNo: staff?.merchantNo,
      communityNo: staff?.communityNo,
      pickupNo: staff?.pickupNo,
    };
  },
  forgotPassword: (username) => client.post("/ops/auth/forgot", { username }),
  resetPassword: (token, newPassword) => client.post("/ops/auth/reset", { token, newPassword }),
  changeOwnPassword: (oldPassword, newPassword) => client.post("/ops/staffs/me/password", { oldPassword, newPassword }),
  menu: () => client.get("/ops/menu"),
  getDashboardKpi: () => client.get("/ops/dashboard/kpi"),
  getDashboardTrend: () => client.get("/ops/dashboard/trend"),
  getAcquisitionFunnel: () => client.get("/ops/dashboard/funnel"),
  getMerchantRanking: () => client.get("/ops/dashboard/merchants"),
  getStoreRanking: (q = {}) =>
    client.get("/ops/dashboard/stores", { days: q.days ?? 30, limit: q.limit ?? 20 }),
};

/**
 * 服务端吊销当前令牌（POST /ops/auth/logout）。平台运营与支付运营共用这一个令牌，
 * 吊销后两端下一次请求都是 401。尽力而为：失败或超时不阻塞本地退出。
 */
export async function revokeOpsSession(token: string): Promise<void> {
  if (!token) return;
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 3000);
  try {
    await fetch(`${process.env.NEXT_PUBLIC_API_BASE || ""}/ops/auth/logout`, {
      method: "POST", headers: { Authorization: `Bearer ${token}` }, cache: "no-store", signal: ctrl.signal,
    });
  } catch { /* 网络失败：本地照常退出，令牌到期自然失效 */ } finally { clearTimeout(timer); }
}
