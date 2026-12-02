// 门店状态三维（TDD-门店状态三维拆分；09-API设计 §0.4）在 b-app / c-app 的唯一读法。
//
// 后端凡返回门店都带 `state`；老后端只发 `status`（ACTIVE / READONLY / SUSPENDED）与 `planSuspended`，
// 这里从旧字段推一份同形状的 state，页面只认 state，不再各自比较状态串。
// ops-web 不引 packages/shared，同一套优先级在 ops-web/lib/store-state.ts 另写一份 —— 改一处就要改另一处。

import type { StoreLifecycle, StoreState } from "../types/store";

/** 门店展示标签，按优先级取第一个命中的 */
export type StoreStateLabel =
  | "CLOSED"
  | "OFFLINE"
  | "DISABLED"
  | "PENDING_OPEN"
  | "PAUSED"
  | "PLAN_SUSPENDED"
  | "OPEN";

interface StoreLike {
  status?: string | null;
  planSuspended?: boolean | null;
  state?: StoreState | null;
}

const LIFECYCLES: readonly StoreLifecycle[] = ["PENDING_OPEN", "ACTIVE", "DISABLED", "CLOSED"];

/** 取门店状态三维；没有 `state` 时按旧 status 推（READONLY → DISABLED，SUSPENDED → 已下线） */
export function storeStateOf(s: StoreLike): StoreState {
  if (s.state) return s.state;
  const raw = s.status ?? "ACTIVE";
  const planSuspended = s.planSuspended === true;
  const offline = raw === "SUSPENDED";
  let lifecycle: StoreLifecycle;
  if (raw === "READONLY") lifecycle = planSuspended ? "ACTIVE" : "DISABLED";
  else if (offline) lifecycle = "ACTIVE";
  else lifecycle = (LIFECYCLES as readonly string[]).includes(raw) ? (raw as StoreLifecycle) : "ACTIVE";
  return {
    lifecycle,
    businessState: "OPEN",
    pauseReason: null,
    offline,
    planSuspended,
    acceptingOrders: lifecycle === "ACTIVE" && !offline && !planSuspended,
  };
}

/** 展示优先级：已关店 → 已下线 → 已停用 → 待开业 → 停业 → 套餐只读 → 营业中 */
export function storeStateLabel(st: StoreState): StoreStateLabel {
  if (st.lifecycle === "CLOSED") return "CLOSED";
  if (st.offline) return "OFFLINE";
  if (st.lifecycle === "DISABLED") return "DISABLED";
  if (st.lifecycle === "PENDING_OPEN") return "PENDING_OPEN";
  if (st.businessState === "PAUSED") return "PAUSED";
  if (st.planSuspended) return "PLAN_SUSPENDED";
  return "OPEN";
}

/** 商家自己能不能点启用 / 停用：只在 在用 ↔ 停用 之间，且没被下线、没关店 */
export function storeCanToggle(st: StoreState): boolean {
  return (st.lifecycle === "ACTIVE" || st.lifecycle === "DISABLED") && !st.offline;
}
