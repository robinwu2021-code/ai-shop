// 门店状态三维（TDD-门店状态三维拆分；09-API设计 §0.4）在 ops-web 的唯一读法。
//
// ops-web 不引 packages/shared，同一套优先级在 packages/shared/src/utils/store-state.ts 另有一份
// —— 改一处就要改另一处。
//
// 后端凡返回门店都带 `state`；老后端只发 `status`（ACTIVE / READONLY / SUSPENDED），
// 这里推一份同形状的，页面只认 state。
import type { StoreGovern, StoreLifecycle, StoreState } from "@/lib/types";

/** 门店展示标签，按优先级取第一个命中的 */
export type StoreStateLabel = "CLOSED" | "OFFLINE" | "DISABLED" | "PENDING_OPEN" | "PAUSED" | "PLAN_SUSPENDED" | "OPEN";

const LIFECYCLES: readonly StoreLifecycle[] = ["PENDING_OPEN", "ACTIVE", "DISABLED", "CLOSED"];

export function storeStateOf(s: Pick<StoreGovern, "status" | "state">): StoreState {
  if (s.state) return s.state;
  const raw: string = s.status ?? "ACTIVE";
  const offline = raw === "SUSPENDED";
  const lifecycle: StoreLifecycle = raw === "READONLY" ? "DISABLED"
    : (LIFECYCLES as readonly string[]).includes(raw) ? (raw as StoreLifecycle) : "ACTIVE";
  return {
    lifecycle, businessState: "OPEN", pauseReason: null, offline, planSuspended: false,
    acceptingOrders: lifecycle === "ACTIVE" && !offline,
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

/** 关店前置检查没过时后端带回的清单（错误码 70111 的 data） */
export interface StoreCloseBlocker {
  type: "OPEN_ORDERS" | "OPEN_AFTER_SALES" | string;
  count: number;
}

export function closeBlockersOf(data: unknown): StoreCloseBlocker[] {
  const list = (data as { blockers?: unknown } | null | undefined)?.blockers;
  return Array.isArray(list)
    ? list.filter((b): b is StoreCloseBlocker => !!b && typeof (b as StoreCloseBlocker).type === "string")
    : [];
}
