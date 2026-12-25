// 运单走到第几步。**只此一份** —— 步骤条、摘要行与运营端都读它。
//
// 两处各写一个三分支的下场在这个仓库里已经见过几次：一处改了另一处没改，
// 而界面上两句话互相矛盾（步骤条停在「运输中」、摘要行写「派送中」），没有任何报错。

/** 判步骤只看这两样。各端的运单类型字段名不同（运营端叫 traces），传进来时对上即可 */
interface TraceLike {
  status: string;
  nodes?: readonly { text?: string | null }[] | null;
}

interface ExpressOrderLike {
  status: string;
  fulfillment?: string | null;
  logisticsSync?: { status?: string | null } | null;
  trace?: TraceLike | null;
}

/** 四档步骤。顺序固定 —— 统一状态就这四个，EXCEPTION 不占一档（它可能之后又派送成功） */
export const TRACE_STEPS = ["picked", "transit", "delivering", "signed"] as const;

export type TraceStepKey = (typeof TRACE_STEPS)[number];

/**
 * 走到第几步（0–3）。
 *
 * <p><b>派送中靠高级状态码区分</b>：统一状态把「运输中」与「派送中」并成一档，
 * 而收件人最想知道的恰好是「是不是今天能到」。拿不到状态码时退回第 1 步，不猜。
 */
export function traceStepIndex(trace: TraceLike): number {
  const st = trace.status;
  if (st === "DELIVERED") return 3;
  // 后端 2026-10-09 起给出「派件中」这一档（TDD-物流模块 批 3）：有它就不必再猜节点文字
  if (st === "DELIVERING") return 2;
  if (st === "CREATED") return 0;
  if (st === "PICKED_UP") return 0;
  const delivering = (trace.nodes || []).some(
    (n) => (n.text || "").includes("派件") || (n.text || "").includes("派送"),
  );
  return delivering ? 2 : 1;
}

/** 当前这一步的词条键（`trace.step.*`）。摘要行用它，步骤条用 {@link traceStepIndex} */
export function traceStepKey(trace: TraceLike): TraceStepKey {
  return TRACE_STEPS[traceStepIndex(trace)]!;
}

/**
 * 异常件不走步骤条：它不在那条线上，硬塞进去会让人以为还在正常运输。
 * 已取消同理 —— 那条线已经断了。
 */
export function traceHasSteps(trace: Pick<TraceLike, "status">): boolean {
  return trace.status !== "CREATED" && trace.status !== "EXCEPTION" && trace.status !== "CANCELLED";
}

/** 摘要必须保留未揽收、异常和作废事实，不能投影成正常运输阶段。 */
export function traceStatusKey(trace: TraceLike): string {
  if (trace.status === "CREATED") return "trace.awaitingPickup";
  if (trace.status === "EXCEPTION") return "trace.exception";
  if (trace.status === "CANCELLED") return "trace.cancelled";
  return `trace.step.${traceStepKey(trace)}`;
}

/** 快递履约中的订单主状态位。交易终态优先，旧运单签收不能冒充交易完成。 */
export function expressOrderStatusKey(order: ExpressOrderLike): string | null {
  if (order.status !== "FULFILLING" || order.fulfillment !== "EXPRESS") return null;
  const status = order.logisticsSync?.status ?? order.trace?.status;
  if (!status) return null;
  if (status === "PENDING") return "order.syncPending";
  if (status === "DELIVERED") return "order.signedPendingReview";
  if (status === "CREATED" || status === "PICKED_UP" || status === "IN_TRANSIT"
      || status === "DELIVERING" || status === "EXCEPTION" || status === "CANCELLED") {
    return traceStatusKey({ status, nodes: order.trace?.nodes ?? [] });
  }
  return null;
}
