/**
 * 传输层说的话要跟着界面语言走，而且不能把系统的 errMsg 端给用户。
 *
 * 此前两件事都不成立：请求不带 Accept-Language，后端一律回简体；断网时弹出来的是
 * `request:fail net::ERR_INTERNET_DISCONNECTED`，登录失效写死中文。
 * 三条出口（request / uploadFile / downloadBinary）各走各的 uni 调用，所以三条都要钉。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Lang } from "@shared/types";

type Options = {
  header: Record<string, string>;
  success: (res: { statusCode: number; data: unknown }) => void;
  fail: (err: { errMsg: string }) => void;
};
let sent: Options[] = [];
let warn: ReturnType<typeof vi.spyOn>;

beforeEach(() => {
  sent = [];
  vi.resetModules();
  warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  vi.stubGlobal("uni", {
    getStorageSync: () => "",
    removeStorageSync: () => {},
    request: (o: Options) => { sent.push(o); },
    uploadFile: (o: Options) => { sent.push(o); },
  });
});
afterEach(() => {
  warn.mockRestore();
  vi.unstubAllGlobals();
});

async function setup(lang: Lang) {
  const { setCurrentLang } = await import("@shared/utils/locale");
  setCurrentLang(lang);
  const { http } = await import("@shared/net/http-client");
  const exits: Record<string, () => Promise<unknown>> = {
    request: () => http.get("/mp/x"),
    uploadFile: () => http.uploadFile("/biz/upload/image", "/tmp/a.png"),
    downloadBinary: () => http.downloadBinary("/biz/export"),
  };
  return { setCurrentLang, http, exits };
}
const EXITS = ["request", "uploadFile", "downloadBinary"];
const messageOf = (p: Promise<unknown>) => p.then(() => "", (e: Error) => e.message);
const HAN = /[\u4e00-\u9fff]/;

describe("请求带当前界面语言", () => {
  it.each(EXITS)("%s 带 Accept-Language，切语言后下一个请求就跟上", async (exit) => {
    const { exits, setCurrentLang } = await setup("en");
    void exits[exit]!().catch(() => null);
    setCurrentLang("ar");
    void exits[exit]!().catch(() => null);
    expect(sent.map((o) => o.header["Accept-Language"])).toEqual(["en", "ar"]);
  });
});

describe("失败时说人话，而且是界面上那门语言", () => {
  it.each(EXITS)("%s 断网：不出现 errMsg 原文，原文进日志", async (exit) => {
    const raw = "request:fail net::ERR_INTERNET_DISCONNECTED";
    const seen = new Set<string>();
    for (const lang of ["zh-CN", "en", "ar"] as const) {
      const { exits, setCurrentLang } = await setup(lang);
      setCurrentLang(lang);
      const message = messageOf(exits[exit]!());
      sent.at(-1)!.fail({ errMsg: raw });
      const text = await message;
      expect(text).not.toContain("fail");
      expect(HAN.test(text)).toBe(lang === "zh-CN");
      seen.add(text);
    }
    expect(seen.size, "三门语言应是三句不同的话").toBe(3);
    expect(JSON.stringify(warn.mock.calls)).toContain(raw);
  });

  it.each(EXITS)("%s 登录失效与坏响应：英文界面看不到中文，错误码不变", async (exit) => {
    const { exits } = await setup("en");
    for (const [res, code] of [
      [{ statusCode: 401, data: "{}" }, 401],
      [{ statusCode: 502, data: "<html>Bad Gateway</html>" }, -1],
    ] as const) {
      const failure = exits[exit]!().then(() => null, (e: { code: number; message: string }) => e);
      const data = exit === "downloadBinary" ? new TextEncoder().encode(res.data).buffer : res.data;
      sent.at(-1)!.success({ statusCode: res.statusCode, data });
      const e = await failure;
      expect(e?.code).toBe(code);
      expect(e?.message).toBeTruthy();
      expect(HAN.test(e!.message)).toBe(false);
    }
  });

  it("后端给了 msg 就用后端的", async () => {
    const { exits } = await setup("en");
    const message = messageOf(exits.request!());
    sent[0]!.success({ statusCode: 200, data: { code: 10001, msg: "Out of stock" } });
    expect(await message).toBe("Out of stock");
  });

  it("413 按传的是什么来说，且跟着界面语言", async () => {
    const { http } = await setup("en");
    const texts = [];
    for (const what of [undefined, "image", "avatar", "cert", "zip"] as const) {
      const message = messageOf(http.uploadFile("/x", "/tmp/a", undefined, what));
      sent.at(-1)!.success({ statusCode: 413, data: "" });
      texts.push(await message);
    }
    expect(new Set(texts).size).toBe(5);
    expect(texts.some((s) => HAN.test(s))).toBe(false);
  });
});
