import { payCenterHref, type PayCenterTabKey } from "@/app/payment-center/module";

/**
 * 删内嵌支付后，ai-shop 运营端旧页签里已没有后端、而 near-pay /pay-ops/v2 有对应页的那几个
 * （TDD-主应用对接near-pay-v2 S6）：打开旧页签直接换到支付中心，菜单里的旧链接也跟着走。
 * 没有 v2 对应的（子订单结算单、分账、应付、积分……）不在这里，等 near-pay 补口。
 */
const MOVED: Record<string, Record<string, PayCenterTabKey>> = {
  // pay-channels：通道启停在「支付渠道」，费率在同组的「渠道成本」（pay-v2 2026-12-04：不另做费率适配口）。
  // settle-batches、channel-messages 原指向结算记录、渠道调用，两页 v2 已下架（2026-12-05），不再转。
  "/finance": { "pay-channels": "channels" },
  "/orders": { pay: "recon-diffs", repair: "recon-diffs" },
};

export function movedToPayCenter(page: string, tab: string | null): string | null {
  const key = tab ? MOVED[page]?.[tab] : undefined;
  return key ? payCenterHref(key) : null;
}
