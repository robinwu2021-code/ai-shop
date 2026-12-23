/**
 * 零售订单的一条优惠怎么写（TDD-试算与报价统一 §6.10）。取值与后端 `OrderVO.DiscountLine` 的 `kind` 一致。
 * 会员价是行上的单品优惠，与特价、买赠同一层，不是整单优惠；它的 `name` 是会员等级名。
 *
 * 放在类型文件之外：运营端的订单接口还不带逐项优惠，`lib/types` 里的导出会被接口文档生成器当成契约字段。
 */
const KNOWN_KINDS: readonly string[] = ["ACTIVITY", "MEMBER_PRICE", "COUPON", "MANUAL"];

/**
 * 「会员价 · 金卡」。没有名字时只写种类；认不得的种类写「其他优惠 (原值)」。
 * 每条都有文字，调用方逐条显示、各写各的金额，不要按种类过滤或合并。
 */
export function orderDiscountText(
  t: (key: string) => string,
  line: { kind: string; name?: string | null },
): string {
  const kind = KNOWN_KINDS.includes(line.kind)
    ? t(`orderDiscountKind.${line.kind}`)
    : `${t("orderDiscountKind.OTHER")} (${line.kind})`;
  const name = line.name?.trim();
  return name ? `${kind} · ${name}` : kind;
}
