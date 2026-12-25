import { existsSync, readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { ACTION_DETAIL, STORE_ORDERS_COPY, cardText, channelLabel, labelOf, labelsOf, logText, valuesOf } from "../app/store-orders/copy";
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

// ---- 失败码（ord_terminal_payment / ord_terminal_refund.fail_code、ord_refund_obligation.error_code）
// 三个来源：写库的几个类里的字面量；被拒时记下的 ErrorCode 名；near-pay 或渠道给的原因码（开放集合，词条里没有的带「其他」前缀）。
const ERROR_CODES = all(java("shop-base/src/main/java/ai/neargo/shop/common/ErrorCode.java"), /\b([A-Z][A-Z_]+)\(\d+, "/g);
const terminalPayment = `${TRADE}/service/impl/StoreTerminalPaymentServiceImpl.java`;
const terminalRefund = `${TRADE}/service/impl/StoreTerminalRefundServiceImpl.java`;
const attemptsImpl = `${TRADE}/service/impl/CollectionAttemptsImpl.java`;
const GATEWAY = "shop-gateway/src/main/java/ai/neargo/shop";
/** 会把 BizException 的码记成失败码的几条路上的类 */
const REJECTING = [terminalPayment, terminalRefund, attemptsImpl, refundService,
  `${TRADE}/service/impl/StoreOrderSettlementServiceImpl.java`, `${GATEWAY}/paybridge/StoreOrderCollectionService.java`,
  `${GATEWAY}/paybridge/port/StoreOrderCollectionRefunds.java`, `${GATEWAY}/payclient/PayRefusals.java`,
  `${GATEWAY}/payclient/port/AcquiringStoreTerminalPaymentPort.java`, `${GATEWAY}/payclient/port/AcquiringStoreTerminalRefundPort.java`];
const settle = java(terminalPayment).split("private Outcome settle(")[1].split("private SequenceNumbers")[0];
const FAIL_LITERALS = [
  ...[terminalPayment, attemptsImpl].flatMap((f) => all(java(f), /transition\([^;]*?"([A-Z_]+)"[^;]*?\);/g)),
  ...all(/String mismatch =[^;]*;/.exec(settle)![0], /\? "([A-Z_]+)"/g),
  ...all(/String exception =[^;]*;/.exec(settle)![0], /"([A-Z]+(?:_[A-Z]+)*)"/g),
  ...[terminalPayment, attemptsImpl, terminalRefund].flatMap((f) => all(java(f), /\b(?:[A-Z]+_)+[A-Z]+ = "([A-Z_]+)"/g)),
  ...all(java(terminalRefund), /set\("fail_code", "([A-Z_]+)"\)/g),
  // near-pay 没给原因时记的是它的退款状态
  ...all(java(terminalRefund), /"([A-Z]+)", FAILED\b(?! =)/g),
  ...all(java(refundService), /r\.failCode\(\) : "([A-Z_]+)"/g),
  ...all(java(`${TRADE}/payment/StoreRefundCodes.java`), /MANUAL_CONFIRM = "([A-Z_]+)"/g),
  ...all(java(`${TRADE}/port/StoredValueTenderPortImpl.java`), /REJECTED = "([A-Z_]+)"/g),
];
const FAIL_ERRORS = [
  ...REJECTING.flatMap((f) => all(java(f), /ErrorCode\.([A-Z][A-Z_]+)\b/g)),
  // near-pay 与本仓库用同一份 ErrorCode，支付类的都可能回来；进件与开放接口验签那两组不在收款、退款路上
  ...ERROR_CODES.filter((c) => c.startsWith("PAY_") && !/^PAY_(ONBOARDING|OPEN)_/.test(c)),
  "FORBIDDEN", "UNAUTHORIZED", "INTERNAL_ERROR",
];

// ---- 支付渠道（pay_channel）。near-pay 的渠道码取自它的 `*Channel.java` 的 CODE，不在本仓库；
// 本机有 near-pay 源码时用 NEAR_PAY_DIR 指过去，下面有一条测试比对。
const NEAR_PAY_CHANNELS = ["NEWEBPAY", "LINEPAY", "JKOPAY", "PIPAY", "ICASHPAY", "PAYBY", "MOCKPAY"];
const SEEDS = "shop-app/src/main/resources/db/migration";
const seededChannels = readdirSync(join(BACKEND, SEEDS))
  .map((f) => readFileSync(join(BACKEND, SEEDS, f), "utf8"))
  .flatMap((sql) => all(sql, /INTO sys_pay_channel\b([^;]*);/g))
  .flatMap((rows) => all(rows, /\(\d+, ?'([A-Z_]+)'/g));

// ---- 操作纪录的代号
const LOG_ACTION = "shop-base/src/main/java/ai/neargo/shop/spi/trade/OrderLogAction.java";
/** TDD §2.10 的代号表：代号 → 参数名 */
const ACTION_TABLE = new Map(
  [...readFileSync(join(BACKEND, "../docs/technical/TDD-线上单当面收款与备注取消.md"), "utf8")
    .split("#### 代号表")[1].split(/\n#{2,3} /)[0].matchAll(/^\| `([A-Z_]+)` \|.*\| ([^|]+) \|$/gm)]
    .map((m) => [m[1], m[2] === "—" ? [] : m[2].trim().split("、")]),
);

const BACKEND_VALUES: Record<string, string[]> = {
  payState: setOf(`${TRADE}/service/impl/OrderPageQueryServiceImpl.java`, "PAY_STATES"),
  orderStatus: enumValues(`${TRADE}/order/machine/order/OrderStatus.java`),
  orderKind: constants(orderValues, "Kind"),
  caller: constants(orderValues, "Caller"),
  fulfillment: constants("shop-base/src/main/java/ai/neargo/shop/common/Fulfillments.java"),
  // 同一个类里的 QR、LINK、STANDEE 是出码的出示形式，SYSTEM（与 STANDEE）是发起人不是员工时的标记，都不是入口；
  // 现金没有收款尝试，由查询补上
  entry: [...constants(`${TRADE}/service/CollectionEntry.java`).filter((v) => !["QR", "LINK", "STANDEE", "SYSTEM"].includes(v)), "CASH"],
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
  fail: [...FAIL_LITERALS, ...FAIL_ERRORS],
  channel: [...NEAR_PAY_CHANNELS, ...constants("shop-base/src/main/java/ai/neargo/shop/common/PayChannels.java"), ...seededChannels, "STORED_VALUE"],
  cardBrand: /\{@code brand\} ([A-Z/]+)/.exec(readFileSync(join(BACKEND, "shop-base/src/main/java/ai/neargo/shop/spi/settle/StoreTerminalPaymentPort.java"), "utf8"))![1].split("/"),
  action: all(java(LOG_ACTION), /^\s{4}([A-Z][A-Z_]+)\((?:"|null)/gm),
  logKind: constants(codes, "RefundKind"),
  // 干预前后的状态是对外的词（已付款＝库里的待履约）；WAIT_OFFLINE_PAY 在那边写成引用
  viewStatus: [...constants(`${TRADE}/order/policy/LegacyOrderStatusView.java`), "WAIT_OFFLINE_PAY"],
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
const LANGS = [STORE_ORDERS_COPY.zh, traditionalCopy(STORE_ORDERS_COPY.zh), STORE_ORDERS_COPY.en];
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

  it("三种语言都不露出代码值；不认识的带「其他」前缀显示原代码，空的显示「—」", () => {
    for (const c of LANGS) {
      for (const prefix of Object.keys(BACKEND_VALUES)) {
        // 品牌名本来就是大写的（TWQR、JKOPAY）；带下划线的一定是代码值
        for (const v of valuesOf(c, prefix)) expect(labelOf(c, prefix, v)).not.toMatch(/[A-Z]_[A-Z]/);
      }
      expect(labelOf(c, "method", null)).toBe("—");
    }
    expect(LANGS.map((c) => labelOf(c, "fail", "REFUND:1163"))).toEqual(["其他：REFUND:1163", "其他：REFUND:1163", "Other: REFUND:1163"]);
  });
});

describe("支付渠道", () => {
  it("产品码归到渠道，测试渠道标出来，不认识的带前缀", () => {
    const [zh, , en] = LANGS;
    expect(channelLabel(zh, "NEWEBPAY")).toBe("蓝新");
    // 终端收款写的是产品码（AcquiringStoreTerminalPaymentPort 取 platformProduct）
    expect(channelLabel(zh, "NEWEBPAY_POS_CARD_ONETIME")).toBe("蓝新");
    expect(channelLabel(zh, "NEWEBPAY_TEST")).toBe("蓝新（测试）");
    expect(channelLabel(en, "LINEPAY_TEST_ONLINE")).toBe("LINE Pay (test)");
    expect(channelLabel(zh, "NEWCHANNEL_X")).toBe("其他：NEWCHANNEL_X");
    expect(channelLabel(zh, null)).toBe("—");
  });

  const dir = process.env.NEAR_PAY_DIR;
  it.skipIf(!dir || !existsSync(dir))("near-pay 的渠道码都在（要 NEAR_PAY_DIR）", () => {
    const root = join(dir!, "backend/pay/pay-channel/src/main/java/ai/neargo/shop/pay/channel");
    const found = readdirSync(root, { recursive: true, encoding: "utf8" }).filter((f) => f.endsWith("Channel.java"))
      .flatMap((f) => all(readFileSync(join(root, f), "utf8"), /String CODE = "([A-Z]+)"/g));
    expect(sorted(found)).toEqual(sorted(NEAR_PAY_CHANNELS));
  });
});

describe("状态记录按代号翻译（TDD-线上单当面收款与备注取消 §2.10）", () => {
  it("代号表里每个代号都有词条，用到的参数都在表里", () => {
    expect(ACTION_TABLE.size).toBeGreaterThan(90);
    expect(sorted(valuesOf(STORE_ORDERS_COPY.zh, "action"))).toEqual(sorted([...ACTION_TABLE.keys()]));
    for (const c of LANGS) {
      for (const [code, params] of ACTION_TABLE) {
        const text = (c as Record<string, string>)[`action_${code}`];
        const used = [...all(text, /\{(\w+)\}/g), ...(ACTION_DETAIL[code] ? [ACTION_DETAIL[code]] : [])];
        // source 与 sourceCode 说的是同一件事，用代号那个才翻得了
        const wanted = params.includes("sourceCode") ? params.filter((p) => p !== "source") : params;
        expect(sorted(used), code).toEqual(sorted(wanted));
      }
    }
  });

  it("参数填进句子，参数里的代号也翻译，人写的原话照原样", () => {
    const [zh, tw, en] = LANGS;
    const changed = { action: "FULFILLMENT_METHOD_CHANGED", params: { from: "EXPRESS", to: "STORE_PICKUP", reason: "顾客要自取" }, label: "旧句子" };
    expect(logText(zh, changed)).toBe("配送方式由「快递」改为「到店自取」：顾客要自取");
    expect(logText(tw, changed)).toBe("配送方式由「快遞」改為「到店自取」：顾客要自取");
    expect(logText(en, changed)).toBe("Delivery method changed from Express to Store pickup: 顾客要自取");
    expect(logText(zh, { action: "ORDER_STATUS_INTERVENED", params: { from: "PAID", to: "COMPLETED", remark: "已线下交付" } }))
      .toBe("平台人工处理（已付款 → 已完成）：已线下交付");
    expect(logText(en, { action: "RECEIPT_AUTO_ON_SIGNED", params: { source: "微信", sourceCode: "wx-follow" } })).toContain("(WeChat)");
    expect(logText(en, { action: "RECEIPT_AUTO_ON_SIGNED", params: { source: "来源未标明" } })).toContain("(source not stated)");
    expect(logText(zh, { action: "RECEIPT_AUTO_AFTER_SIGNED", params: { days: "7" } })).toBe("签收满 7 天，自动确认收货");
    expect(logText(en, { action: "STORE_PAYMENT_REFUNDED", params: { source: "ONLINE", kind: "REFUND" }, label: "ONLINE_REFUND" })).toBe("Refund: Paid online · Refund");
  });

  it("没有的参数不留占位符", () => {
    const [zh] = LANGS;
    expect(logText(zh, { action: "ORDER_CANCELLED_BY_BUYER", params: {} })).toBe("顾客取消订单");
    expect(logText(zh, { action: "WAYBILL_CHANGED", params: { waybillNo: "SF2" } })).toBe("商家改快递单号：— → SF2");
    expect(logText(zh, { action: "SHIPPED" })).toBe("商家发货");
  });

  it("旧行没有代号、代号不认识时显示原文；原文也没有时不留空", () => {
    for (const c of LANGS) {
      expect(logText(c, { action: null, label: "商家发货：SF1" })).toBe("商家发货：SF1");
      expect(logText(c, { label: "付清" })).toBe("付清");
      expect(logText(c, { action: "SOMETHING_NEW", label: "新操作" })).toBe("新操作");
      expect(logText(c, { action: "SOMETHING_NEW" })).toContain("SOMETHING_NEW");
      expect(logText(c, {})).toBe("");
    }
  });
});

it("卡组织出文案，没给的只显示末四码", () => {
  const [zh] = LANGS;
  expect(cardText(zh, "UNIONPAY", "4242")).toBe("银联 ···· 4242");
  expect(cardText(zh, null, "4242")).toBe("···· 4242");
  expect(cardText(zh, "VISA", null)).toBeNull();
});

it("连成一句时相同的只说一次", () => {
  const [zh] = LANGS;
  expect(labelsOf(zh, [["method", "CASH"], ["entry", "CASH"]])).toBe("现金");
  expect(labelsOf(zh, [["method", null]])).toBe("—");
});
