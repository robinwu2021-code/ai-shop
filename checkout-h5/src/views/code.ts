import { api, ApiError, newRequestNo } from "../api";
import type { Ctx } from "../app";
import { h } from "../dom";
import { formatMoney, parseAmount } from "../money";
import { payeeBlock } from "./pay";

/**
 * 04 静态码输金额（原型 s04）：只提示单笔上限；日累计是风控额度，不展示。
 * 建单走 ai-shop 的立牌端点：先有门店订单再收款（TDD-门店立牌先建单后收款 §5）。
 */
export async function renderCode(ctx: Ctx, qrCode: string): Promise<void> {
  const c = await api.code(qrCode);
  ctx.setMarket(c.market);
  ctx.root.ownerDocument.title = ctx.t("title.code");
  const limit = formatMoney(c.singleLimitMinor, c.currency, c.currencyScale, ctx.lang);
  const status = h("p", { class: "muted", role: "status" });
  if (limit === null || c.currencyScale == null) {
    status.textContent = ctx.t("error.amountUnavailable");
    ctx.root.replaceChildren(h("section", { class: "card", "data-view": "code" }, payeeBlock(ctx, c), status));
    return;
  }
  const scale = c.currencyScale;
  const input = h("input", { class: "amount-input", inputmode: scale === 0 ? "numeric" : "decimal",
    autocomplete: "off", "aria-label": ctx.t("code.amount"), dir: "ltr", "data-testid": "amount-input" });
  const next = h("button", { class: "primary", type: "button" }, ctx.t("code.next"));
  // 请求号按金额记在这一次页面里：失败重试是同一张单；重新打开页面是新的一笔（没付的旧单由后端到期取消）
  const requests = new Map<number, string>();
  next.addEventListener("click", async () => {
    const parsed = parseAmount(input.value, scale);
    // 新台币只收整数元：建单那边会拒（StoreOrderCollectionService.quickOrder），这里先拦，免得顾客看到一句笼统的报错
    const minor = parsed !== null && c.currency === "TWD" && parsed % 10 ** scale !== 0 ? null : parsed;
    if (minor === null || minor > c.singleLimitMinor) {
      status.textContent = minor === null ? ctx.t("code.invalid") : ctx.t("code.overLimit", { amount: limit });
      status.classList.add("error");
      input.setAttribute("aria-invalid", "true");
      return;
    }
    status.classList.remove("error");
    input.removeAttribute("aria-invalid");
    next.disabled = true;
    const requestNo = requests.get(minor) ?? newRequestNo(ctx.win);
    requests.set(minor, requestNo);
    try {
      const issued = await api.standeeOrder(qrCode, minor, requestNo);
      ctx.rememberToken(issued.payOrderNo, issued.token);
      ctx.go("/c/" + encodeURIComponent(issued.token));
      return;
    } catch (e) {
      // 410：这个请求号对应的单已取消，再点要建新单
      if (e instanceof ApiError && e.status === 410) requests.delete(minor);
      status.textContent = e instanceof ApiError && e.status === 404 ? ctx.t("code.disabled")
        : e instanceof ApiError && e.message ? e.message : ctx.t("error.network");
      status.classList.add("error");
    }
    next.disabled = false;
  });
  ctx.root.replaceChildren(h("section", { class: "card", "data-view": "code" },
    payeeBlock(ctx, c),
    h("label", { class: "field" }, h("span", { class: "muted" }, ctx.t("code.amount")), input),
    h("p", { class: "muted small", "data-testid": "limit" }, ctx.t("code.single", { amount: limit })),
    status),
  h("footer", { class: "dock" }, next));
}
