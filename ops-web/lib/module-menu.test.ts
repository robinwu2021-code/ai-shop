import { expect, it } from "vitest";
import { moduleMenu } from "./module-menu";

it("保留采购商城，未交付销售渠道时连同空分组一起移除", () => {
  const mall = { key: "mall", label: "采购", href: "/mall", icon: "", modules: [] };
  const sales = { ...mall, key: "sales", href: "/channels", children: [
    { href: "/old", perm: "system:commerce:read", label: "账户" },
    { href: "/ops/x/commerce", label: "销售渠道" },
  ] };
  expect(moduleMenu([mall, sales], [])).toEqual([mall]);
  expect(moduleMenu([mall, sales], ["sales-channel"])).toEqual([mall, sales]);
});
