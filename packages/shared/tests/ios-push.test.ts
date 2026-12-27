import { afterEach, expect, it, vi } from "vitest";
import { getPushDevice, initPush } from "../src/ports/push";

afterEach(() => {
  vi.unstubAllGlobals();
  Reflect.deleteProperty(globalThis, "__onPushClick");
});

it("iOS reads the native Getui client ID", async () => {
  const importClass = vi.fn(() => ({ clientId: () => "ios-cid" }));
  vi.stubGlobal("plus", { ios: { importClass } });
  expect(await getPushDevice()).toEqual({ platform: "APP_IOS", provider: "GETUI", clientId: "ios-cid" });
  expect(importClass).toHaveBeenCalledWith("GeTuiSdk");
});

it("works without a native bridge and still handles link callbacks", async () => {
  vi.stubGlobal("plus", undefined);
  expect(await getPushDevice()).toBeNull();
  const navigate = vi.fn();
  initPush(navigate);
  Reflect.get(globalThis, "__onPushClick")("/pages/orders/index");
  expect(navigate).toHaveBeenCalledWith("/pages/orders/index");
});
