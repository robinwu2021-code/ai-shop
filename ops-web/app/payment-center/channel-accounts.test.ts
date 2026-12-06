import { describe, expect, it } from "vitest";
import { bindableAccounts } from "./channel-accounts";
import { envOf, formalChannel } from "./channel-env";
import type { ChannelAccountRow, StoreBinding } from "./_api/types";

const acc = (no: string, payChannel: string, patch: Partial<ChannelAccountRow> = {}) => ({ payMerchantNo: no, payChannel, verificationStatus: "VERIFIED", status: "ACTIVE", ...patch }) as ChannelAccountRow;
const bind = (payChannel: string, status: "ACTIVE" | "INACTIVE" = "ACTIVE") => ({ bindingNo: `B-${payChannel}`, payChannel, status }) as StoreBinding;

describe("渠道账户的两条前端规则（near-pay StoreBindingsTab 口径；渠道密钥改由部署导入，页面不再录入）", () => {
  it("可直接绑定 = 已核验 + 可收款 + 该渠道在门店上没有生效绑定（已结束的绑定不占位）", () => {
    const accounts = [acc("A1", "NEWEBPAY"), acc("A2", "LINEPAY"), acc("A3", "JKOPAY", { verificationStatus: "PENDING" }), acc("A4", "MOCKPAY", { status: "REFUND_ONLY" })];
    expect(bindableAccounts(accounts, [bind("NEWEBPAY"), bind("LINEPAY", "INACTIVE")]).map((a) => a.payMerchantNo)).toEqual(["A2"]);
  });

  it("测试与正式各占一个绑定位：门店已绑正式账户，仍可再绑同一渠道的测试账户（新旧两种字段都认）", () => {
    const live = acc("PR01", "NEWEBPAY", { channelCode: "NEWEBPAY", testMode: false });
    const test = acc("SB01", "NEWEBPAY_TEST", { channelCode: "NEWEBPAY", testMode: true });
    const legacyTest = acc("SB02", "LINEPAY_TEST");
    const liveBound = { ...bind("NEWEBPAY"), channelCode: "NEWEBPAY", testMode: false } as StoreBinding;
    expect(bindableAccounts([live, test, legacyTest], [liveBound]).map((a) => a.payMerchantNo)).toEqual(["SB01", "SB02"]);
    expect(bindableAccounts([live, test], [liveBound, bind("NEWEBPAY_TEST")]).map((a) => a.payMerchantNo)).toEqual([]);
  });
});

describe("渠道环境标记", () => {
  it("优先用 near-pay 的 testMode，旧版只有渠道码时按 *_TEST 判；渠道名统一为正式码", () => {
    expect(envOf({ testMode: true, payChannel: "NEWEBPAY" })).toBe("SANDBOX");
    expect(envOf({ testMode: false, payChannel: "NEWEBPAY_TEST" })).toBe("PRODUCTION");
    expect(envOf({ payChannel: "LINEPAY_TEST" })).toBe("SANDBOX");
    expect(envOf({ payChannel: "LINEPAY" })).toBe("PRODUCTION");
    expect(formalChannel({ payChannel: "LINEPAY_TEST" })).toBe("LINEPAY");
    expect(formalChannel({ channelCode: "NEWEBPAY", payChannel: "NEWEBPAY_TEST" })).toBe("NEWEBPAY");
  });
});
