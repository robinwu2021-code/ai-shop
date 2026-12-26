// 回到页面顶部。
//
// 为什么不能直接用 `uni.pageScrollTo`：桌面 H5 下 sh-scaffold 的应用框是自己滚的
// （见该组件里那段注释），滚动条不在 window 上，`pageScrollTo` 会静默无效 ——
// 「提交被驳回 → 滚回顶部看错误提示」这种交互会在 PC 上悄悄失灵，而手机上一切正常，
// 属于最难被发现的那类差异。这里两边都招呼一遍。
export function scrollToTop(duration = 200): void {
  scrollToY(0, duration);
}

/** 滚到页面上的某个位置（px）。商品详情的锚点用 —— 同一个理由，两边都招呼 */
export function scrollToY(top: number, duration = 200): void {
  uni.pageScrollTo({ scrollTop: top, duration });
  // #ifdef H5
  // 滚动盒是框**内层**的 .sh-scaffold（框自己不滚，见 sh-scaffold 的样式注释）
  document.querySelector(".sh-frame > .sh-scaffold")?.scrollTo({ top, behavior: "smooth" });
  // #endif
}

declare const UniViewJSBridge: { publishHandler(name: string, args: object): void };

/** 与 uni 的默认触底距离一致 */
const BOTTOM_DISTANCE = 50;

/**
 * 宽屏 H5 的触底。uni 只听 document 的滚动，而宽屏下滚的是内层 —— `onReachBottom` 永远不来。
 * 这里替它派发同一个事件，页面照常写 `onReachBottom`。窄屏时内层不滚，这里一次都不会触发。
 *
 * 停在底部时只派一次，列表变长（多出不止一行字）或离开再回来才再派：否则取失败后每滚一下就重发一次请求。
 */
export function relayInnerReachBottom(el: HTMLElement): void {
  let firedAt = 0;
  el.addEventListener("scroll", () => {
    if (el.scrollTop + el.clientHeight + BOTTOM_DISTANCE < el.scrollHeight) {
      firedAt = 0;
    } else if (Math.abs(el.scrollHeight - firedAt) > BOTTOM_DISTANCE) {
      firedAt = el.scrollHeight;
      // 不带页面编号，uni 就派给当前页。别带：从网址直接进页签页时，它会与首页同号，事件跑到首页去
      UniViewJSBridge.publishHandler("onReachBottom", {});
    }
  }, { passive: true });
}
