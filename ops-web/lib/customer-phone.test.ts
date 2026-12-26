import { expect, it } from "vitest";
import { orderMock } from "@/lib/api/mocks/order";
import { isCustomerPhone } from "./customer-phone";

it.each(["13800138000", "0912345678", "+886912345678", "886912345678", "+8613800138000"])("%s 能代客下单", (v) => {
  expect(isCustomerPhone(v)).toBe(true);
});
it.each(["", undefined, "1380013800", "00000000000", "912345678", "+886", "明天"])("%s 不是完整手机号", (v) => {
  expect(isCustomerPhone(v)).toBe(false);
});
it("台湾号码过得了顾客这一关，停在下一条「没选商品」", async () => {
  const order = { userNo: "", phone: "0912345678", merchantNo: "M903", fulfillType: "STORE_PICKUP", payMode: "ONLINE",
    items: [], reason: "电话来订" } as unknown as Parameters<typeof orderMock.createProxyOrder>[0];
  await expect(orderMock.createProxyOrder(order)).rejects.toThrow(/至少要选一个商品/);
});
