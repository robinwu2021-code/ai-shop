// 收款流水页发出去、还没弄清结果的退款。一家店存在一个键下，按订单（没有订单的按收款单）分条；
// 同店换人登录也看得到，免得同一笔被另一个人再退一次。
import { REJECTED_CODES } from "@ai-shop/core/pending-command";
import { pendingEntries } from "./pending-entries";

export interface PendingRefund {
  /** 从哪一笔收款点的退款 */
  payOrderNo: string;
  /** 有值＝按门店订单退，为空＝退这笔收款 */
  storeOrderNo: string | null;
  amountMinor: number;
  currency: string;
  reason: string;
  /** 退款号，后端按它认同一次退款 */
  key: string;
}
export type PendingRefunds = Record<string, PendingRefund>;

/**
 * 后端先查退款号有没有用过，没用过才判这些。所以不论第几次发，收到它们就说明这个号没有退过款：
 * 收款单状态不对、超过可退（两条路径共用）、渠道与目录规则的八种拒绝、订单状态不对、储值只能整笔退。
 */
const REFUSED_AFTER_LOOKUP = [70085, 70086, 70200, 70201, 70202, 70203, 70204, 70205, 70206, 70207, 20024, 80310];
/**
 * 这些在查退款号之前就判：参数、权限、岗位、单号不存在、须从订单退、门店无权、收款单不存在、没有操作人。
 * 只说明这一次没执行；前一次结果不明的话，它可能早就退成了，不能清。冲突（10409）除外：那是这个号已经用过。
 */
const REFUSED_BEFORE_LOOKUP = [...REJECTED_CODES.filter((code) => code !== 10409), 70006, 20036, 70082, 70083, 70087];

/** @param cell 页面据此显示待确认的退款。返回的函数收订单号；没有订单的用收款单号 */
export function pendingRefunds(cell: { value: PendingRefunds }, merchantNo: string, storeNo: string) {
  return pendingEntries(cell, `pay-refund:${merchantNo}:${storeNo}`,
    { afterLookup: REFUSED_AFTER_LOOKUP, beforeLookup: REFUSED_BEFORE_LOOKUP });
}
