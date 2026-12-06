// 渠道账户启用进度（台湾 P0 O4）与核准后交接（O5）的纯规则。
// 状态由 near-pay 派生（ChannelAccountService.activationState），前端不重算，只决定「下一步该谁做什么」。
import type { ChannelAccountDetail, ChannelAccountRow, StoreBinding } from "./types";

/** 下一步：核验 → 开产品 → 导入密钥 → 激活；可收款后看绑定 */
export type ActivationStep = "verify" | "products" | "credential" | "activate" | "bind" | null;

export function activationStep(state: string | null | undefined): ActivationStep {
  switch (state) {
    case "PENDING_VERIFICATION": return "verify";
    case "PENDING_PRODUCTS": return "products";
    case "PENDING_CREDENTIAL": return "credential";
    case "PENDING_ACTIVATION": return "activate";
    case "ACTIVE": return "bind";
    default: return null;
  }
}

/** 还没导入的密钥名（detail.secrets 为空 = 不需要本账户密钥，或老后端） */
export const missingSecrets = (d: Pick<ChannelAccountDetail, "secrets">): string[] => (d.secrets ?? []).filter((s) => !s.present).map((s) => s.name);

/** 已激活却一个门店都没绑上：自动绑定失败或上线前已开通，要手工绑定 */
export const needsManualBind = (a: Pick<ChannelAccountRow, "activationState" | "status" | "boundStoreCount">): boolean =>
  (a.activationState ?? a.status) === "ACTIVE" && a.boundStoreCount === 0;

/** 系统自动绑定（S7d 写 bound_by=system:onboarding，A1 §6.3）；老数据的 system 也算 */
export const isAutoBound = (b: Pick<StoreBinding, "boundBy">): boolean => b.boundBy === "system" || b.boundBy.startsWith("system:");

/** O5 交接三步走到哪：0 核验（含开产品）、1 导入密钥、2 激活、3 完成；停用等其它状态不标 */
export function handoverStage(state: string | null | undefined): 0 | 1 | 2 | 3 | null {
  switch (activationStep(state)) {
    case "verify": case "products": return 0;
    case "credential": return 1;
    case "activate": return 2;
    case "bind": return 3;
    default: return null;
  }
}
