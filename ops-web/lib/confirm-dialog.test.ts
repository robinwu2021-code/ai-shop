// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, createElement as h } from "react";
import { createRoot, type Root } from "react-dom/client";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { notify, useToasts } from "@/lib/notify";

let root: Root;
let host: HTMLDivElement;
let ui: ReturnType<typeof useConfirm>;
function Harness() { ui = useConfirm(); return h("div", null, ui.dialog); }

beforeEach(async () => {
  (globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  useToasts.setState({ toasts: [] });
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  await act(async () => root.render(h(Harness)));
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); document.body.innerHTML = ""; });

const box = () => document.querySelector('[role="dialog"]');
const reason = () => box()?.querySelector('[role="alert"]')?.textContent;
const buttons = () => [...box()!.querySelectorAll("button")];
const ok = async () => act(async () => { buttons().at(-1)!.click(); });
const cancel = async () => act(async () => { buttons()[0].click(); });
const ask = async (action: () => Promise<unknown>) => act(async () => { void ui.confirm({ title: "停用", action }); });

describe("useConfirm 动作失败", () => {
  it("弹窗留在原地并说出原因；重试成功后关闭", async () => {
    const action = vi.fn().mockRejectedValueOnce(new Error("该接口正在使用")).mockResolvedValueOnce(undefined);
    await ask(action);
    await ok();
    expect(reason()).toBe("该接口正在使用");
    await ok();
    expect(action).toHaveBeenCalledTimes(2);
    expect(box()).toBeNull();
  });

  it("重试期间不留着上一次的原因", async () => {
    let fail!: (e: Error) => void;
    const action = vi.fn().mockRejectedValueOnce(new Error("第一次")).mockImplementationOnce(() => new Promise((_, reject) => { fail = reject; }));
    await ask(action);
    await ok();
    await ok();
    expect(reason()).toBeUndefined();
    await act(async () => fail(new Error("第二次")));
    expect(reason()).toBe("第二次");
  });

  it("调用方已经 toast 过同一句时只留弹窗里这一份，别的提示不动", async () => {
    notify.error("别处的错误");
    await ask(async () => { notify.error("余额不足"); throw new Error("余额不足"); });
    await ok();
    expect(reason()).toBe("余额不足");
    expect(useToasts.getState().toasts.map((x) => x.message)).toEqual(["别处的错误"]);
  });

  it("取消后再开一个，不带着上一次的原因", async () => {
    await ask(() => Promise.reject(new Error("旧原因")));
    await ok();
    await cancel();
    await ask(async () => undefined);
    expect(box()).not.toBeNull();
    expect(reason()).toBeUndefined();
  });

  it("动作里已把弹窗收掉时不改提示，也不把原因带进下一个弹窗", async () => {
    await ask(async () => { ui.dismiss(); notify.error("版本冲突"); throw new Error("版本冲突"); });
    await ok();
    expect(box()).toBeNull();
    expect(useToasts.getState().toasts).toHaveLength(1);
    await ask(async () => undefined);
    expect(reason()).toBeUndefined();
  });
});
