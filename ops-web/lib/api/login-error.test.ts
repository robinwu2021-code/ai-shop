import { describe, expect, it } from "vitest";
import { ApiError } from "./error";
import { loginErrorMessage } from "./login-error";
import { translate } from "../i18n";

const t = (key: string) => translate("zh", key);

describe("登录失败的提示", () => {
  it("密码错（后端 10401）说用户名或密码错误，不说「登录已失效」", () => {
    expect(loginErrorMessage(new ApiError(10401, "未登录"), "login", t)).toBe("用户名或密码错误，请重新输入");
  });
  it("第二因子 10401 说验证码不对", () => {
    expect(loginErrorMessage(new ApiError(10401, "x"), "verify", t)).toContain("验证码不正确");
  });
  it("被防撞库锁定说多久后再试", () => {
    expect(loginErrorMessage(new ApiError(10429, "x"), "login", t)).toContain("15 分钟");
  });
  it("网关 502 说服务不可用，并点明不是密码问题", () => {
    const msg = loginErrorMessage(new ApiError(502, "服务器错误"), "login", t);
    expect(msg).toContain("暂时不可用");
    expect(msg).toContain("不是账号或密码的问题");
  });
  it("网络断开与其他 5xx 各有说法", () => {
    expect(loginErrorMessage(new ApiError(-1, "x"), "login", t)).toContain("连不上登录服务");
    expect(loginErrorMessage(new ApiError(500, "x"), "login", t)).toContain("登录服务出错");
  });
  it("其他业务错误保留后端文案", () => {
    expect(loginErrorMessage(new ApiError(10400, "用户名不能为空"), "login", t)).toBe("用户名不能为空");
  });
});
