// 收款流水页发出去、还没弄清结果的退款。一家店存在一个键下，按订单（没有订单的按收款单）分条；
// 同店换人登录也看得到，免得同一笔被另一个人再退一次。
import { pendingCommand, REJECTED_CODES, rejectedWith } from "@ai-shop/core/pending-command";
import { uniCommandSlot } from "@shared/ports/pending-command";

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

/** @param cell 页面据此显示待确认的退款 */
export function pendingRefunds(cell: { value: PendingRefunds }, merchantNo: string, storeNo: string) {
  const box = uniCommandSlot<PendingRefunds>(() => `pay-refund:${merchantNo}:${storeNo}`);
  const without = (all: PendingRefunds, id: string) => Object.fromEntries(Object.entries(all).filter(([k]) => k !== id));
  cell.value = box.read() ?? {};

  /** @param id 订单号；没有订单的用收款单号 */
  return (id: string) => {
    let resent = false;
    const command = pendingCommand<PendingRefund>({
      get value() { return cell.value[id] ?? null; },
      set value(v) { cell.value = v ? { ...cell.value, [id]: v } : without(cell.value, id); },
    }, {
      read: () => box.read()?.[id] ?? null,
      write: (v) => box.write({ ...box.read(), [id]: v }),
      remove: () => {
        const rest = without(box.read() ?? {}, id);
        if (Object.keys(rest).length) box.write(rest);
        else box.remove(null);
      },
    }, {
      rejected: (e) => rejectedWith(resent ? REFUSED_AFTER_LOOKUP : [...REFUSED_AFTER_LOOKUP, ...REFUSED_BEFORE_LOOKUP])(e),
    });
    return {
      ...command,
      begin(build: () => PendingRefund) {
        resent = !!(command.restore() ?? cell.value[id]);
        return command.begin(build);
      },
    };
  };
}
