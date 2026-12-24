import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { STORE_ORDERS_COPY, labelOf, valuesOf } from "../app/store-orders/copy";
import { traditionalCopy } from "./i18n/zh-tw";

// 门店订单三页显示的代码值：词条要与后端定义的取值一样多（D54，TDD-运营端门店订单与异常收款页面 §9）。
// 取值直接从后端源码读，后端加一个取值而这里没补词条，本测试就红；筛选项也取自词条，因此同时守住。
const BACKEND = join(import.meta.dirname, "../../backend");
const TRADE = "shop-core/src/main/java/ai/neargo/shop/trade";
const java = (path: string) => readFileSync(join(BACKEND, path), "utf8").replace(/\/\*[\s\S]*?\*\/|\/\/.*/g, "");
const all = (src: string, re: RegExp) => [...src.matchAll(re)].map((m) => m[1]);

/** 文件里 `NAME = "VALUE"` 形式的常量值；给了 `cls` 只看那个内部类 */
function constants(path: string, cls?: string): string[] {
  const src = java(path);
  const body = cls ? new RegExp(`class ${cls} \\{([\\s\\S]*?)private ${cls}\\(`).exec(src)?.[1] ?? "" : src;
  return all(body, /\b[A-Z][A-Z_]* = "([A-Z][A-Z_]*)"/g);
}
const enumValues = (path: string) =>
  all(/enum \w+ \{([^;}]*)/.exec(java(path))![1], /\b([A-Z][A-Z_]*)\b(?:\([^)]*\))?/g);
/** `Set.of("A", "B")` 常量的字面量 */
const setOf = (path: string, name: string) =>
  all(new RegExp(`${name} = Set\\.of\\(([^)]*)\\)`).exec(java(path))![1], /"([A-Z_]+)"/g);

const codes = `${TRADE}/payment/OrderPaymentCodes.java`;
const orderValues = `${TRADE}/order/StoreOrderValues.java`;
const refundService = `${TRADE}/service/impl/StoreOrderRefundServiceImpl.java`;
const abnormal = constants(codes, "AbnormalReason");

const BACKEND_VALUES: Record<string, string[]> = {
  payState: setOf(`${TRADE}/service/impl/OrderPageQueryServiceImpl.java`, "PAY_STATES"),
  orderStatus: enumValues(`${TRADE}/order/machine/order/OrderStatus.java`),
  orderKind: constants(orderValues, "Kind"),
  caller: constants(orderValues, "Caller"),
  fulfillment: constants("shop-base/src/main/java/ai/neargo/shop/common/Fulfillments.java"),
  // 同一个类里的 QR、LINK、STANDEE 是出码的出示形式，不是入口；现金没有收款尝试，由查询补上
  entry: [...constants(`${TRADE}/service/CollectionEntry.java`).filter((v) => !["QR", "LINK", "STANDEE"].includes(v)), "CASH"],
  method: [
    ...constants("shop-base/src/main/java/ai/neargo/shop/spi/pay/PaymentMethods.java"),
    .../METHODS = "([^"]+)"/.exec(java(`${TRADE}/payment/OfflineReceiptCodes.java`))![1].split("|"),
  ],
  purpose: constants(codes, "Purpose"),
  source: constants(codes, "Source"),
  paymentStatus: constants(codes, "Status"),
  reason: abnormal,
  reasonHelp: abnormal,
  attempt: constants(`${TRADE}/order/machine/collection/CollectionAttemptStatus.java`),
  // 列表只标在途与失败，退成的不标
  refundState: constants(`${TRADE}/payment/StoreRefundCodes.java`, "State").filter((v) => v !== "SUCCEEDED"),
  refundKind: [
    ...all(java(`${TRADE}/service/StoreOrderRefundService.java`), /case [^;]*?"([A-Z_]+)" ->/g),
    ...constants(`${TRADE}/service/StoreOrderRefundService.java`),
  ],
  return: [
    ...all(/static final String PREPARING[^;]*;/.exec(java(`${TRADE}/service/impl/StoreTerminalRefundServiceImpl.java`))![0], /"([A-Z_]+)"/g),
    ...all(/private static final String PENDING[^;]*;/.exec(java(refundService))![0], /"([A-Z_]+)"/g),
    ...constants(`${TRADE}/order/mapper/RefundObligationMapper.java`),
  ],
  unitState: enumValues(`${TRADE}/delivery/DeliveryUnitState.java`),
  notice: ["LATE", "DUPLICATE"],
  noticeResult: ["RETURNED", "IGNORED", "PENDING"],
  operatorType: constants(`${TRADE}/entity/OrdStatusLog.java`),
  afterSale: enumValues(`${TRADE}/order/machine/aftersale/AfterSaleStatus.java`),
  event: [
    ...enumValues(`${TRADE}/order/machine/order/OrderEvent.java`),
    ...enumValues(`${TRADE}/order/machine/aftersale/AfterSaleEvent.java`),
    // 不经状态机、直接写进状态记录的
    ...all(java(`${TRADE}/service/impl/FulfillmentChangeServiceImpl.java`), /setEvent\("([A-Z_]+)"\)/g),
    ...all(java(`${TRADE}/service/impl/IndustryChannelOrderCommitter.java`), /setEvent\("([A-Z_]+)"\)/g),
    ...all(java(`${TRADE}/service/impl/AfterSaleServiceImpl.java`), /REMIND_[A-Z]+ = "([A-Z_]+)"/g),
    ...all(java(`${TRADE}/order/projection/DineBatchPayStates.java`), /"(DINE_BATCH_[A-Z]+)"/g),
    ...all(java(`${TRADE}/order/transition/TradeStatusWriter.java`), /"(CORRECT_[A-Z]+)"/g),
  ],
};
const sorted = (v: string[]) => [...new Set(v)].sort();

describe("门店订单三页的代码值都有词条", () => {
  it.each(Object.keys(BACKEND_VALUES))("%s：词条与后端取值一一对应", (prefix) => {
    expect(BACKEND_VALUES[prefix].length, "没从后端源码读到取值，后端的写法变了").toBeGreaterThan(1);
    expect(sorted(valuesOf(STORE_ORDERS_COPY.zh, prefix))).toEqual(sorted(BACKEND_VALUES[prefix]));
  });

  it("多收付款通知的原因与结果取自同一个后端类", () => {
    expect(sorted(constants(`${TRADE}/entity/OrdPaymentExceptionNotice.java`)))
      .toEqual(sorted(["LATE", "DUPLICATE", "RETURNED", "IGNORED"]));
  });

  it("三种语言都不露出代码值；不认识的显示原值，空的显示「—」", () => {
    for (const c of [STORE_ORDERS_COPY.zh, traditionalCopy(STORE_ORDERS_COPY.zh), STORE_ORDERS_COPY.en]) {
      for (const prefix of Object.keys(BACKEND_VALUES)) {
        // 品牌名本来就是大写的（TWQR、JKOPAY）；带下划线的一定是代码值
        for (const v of valuesOf(c, prefix)) expect(labelOf(c, prefix, v)).not.toMatch(/[A-Z]_[A-Z]/);
      }
      expect(labelOf(c, "method", "SOMETHING_NEW")).toBe("SOMETHING_NEW");
      expect(labelOf(c, "method", null)).toBe("—");
    }
  });
});
