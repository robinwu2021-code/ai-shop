import { expect, it } from "vitest";
import { allowsLink, allowsPermission, businessModules } from "../src/business-modules";

it("旧接口、未知代码以及不完整的桥接不能开放业务", () => {
  for (const input of [null, "food", ["future", "food-commerce", "retail-commerce"]]) {
    expect(businessModules(input)).toEqual([]);
  }
  expect(businessModules(["sales-channel", "food-commerce", "food", "food"])).toEqual([
    "food", "sales-channel", "food-commerce",
  ]);
});

it("历史链接、编码路径和专属权限都服从打包范围", () => {
  for (const path of ["/pages/food/order?id=1", "/biz/x/food", "/b/#/pages/food/menu",
    "/pages/%66ood/list", "/pages/home/../food/list"]) {
    expect(allowsLink([], path)).toBe(false);
    expect(allowsLink(["food"], path)).toBe(true);
  }
  expect(allowsLink([], "/mp/x/beauty/orders")).toBe(false);
  expect(allowsLink([], "/ops/x/commerce/config")).toBe(false);
  expect(allowsLink(["food"], "/pages/food-commerce/orders")).toBe(false);
  for (const path of ["/pages/food-license/index", "/mall", "/commerce/orders", "/pages/orders?type=food"]) {
    expect(allowsLink([], path)).toBe(true);
  }
  expect(allowsPermission([], "system:commerce:read")).toBe(false);
  expect(allowsPermission([], "commerce:platform:orders:read")).toBe(true);
  expect(allowsPermission([], "biz:booking:view")).toBe(false);
  expect(allowsPermission(["beauty"], "biz:service:task:self")).toBe(true);
});
