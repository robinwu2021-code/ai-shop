import { describe, expect, it } from "vitest";
import { bindableAccounts } from "./channel-accounts";
import type { ChannelAccountRow, StoreBinding } from "./_api/types";

const acc = (no: string, payChannel: string, patch: Partial<ChannelAccountRow> = {}) => ({ payMerchantNo: no, payChannel, verificationStatus: "VERIFIED", status: "ACTIVE", ...patch }) as ChannelAccountRow;
const bind = (payChannel: string, status: "ACTIVE" | "INACTIVE" = "ACTIVE") => ({ bindingNo: `B-${payChannel}`, payChannel, status }) as StoreBinding;

describe("渠道账户的两条前端规则（near-pay StoreBindingsTab 口径；渠道密钥改由部署导入，页面不再录入）", () => {
  it("可直接绑定 = 已核验 + 可收款 + 该渠道在门店上没有生效绑定（已结束的绑定不占位）", () => {
    const accounts = [acc("A1", "NEWEBPAY"), acc("A2", "LINEPAY"), acc("A3", "JKOPAY", { verificationStatus: "PENDING" }), acc("A4", "MOCKPAY", { status: "REFUND_ONLY" })];
    expect(bindableAccounts(accounts, [bind("NEWEBPAY"), bind("LINEPAY", "INACTIVE")]).map((a) => a.payMerchantNo)).toEqual(["A2"]);
  });
});
