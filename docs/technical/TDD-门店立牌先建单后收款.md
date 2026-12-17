# TDD · 门店立牌先建单后收款（2026-12-16）

> 状态：**已部署并通过固定码沙箱验收**（2026-12-17，[部署与测试记录](./reference/扫码刷卡-部署与沙箱验收-2026-12-17.md)）。依据：nearpay 仓 `docs/pay/订单领域开发方案-2026-12-16.md` 第 4 期。
> 以前顾客扫立牌由 near-pay 直接建支付单，ai-shop 没有订单。现在先建一张快捷支付单，再收款。

## 1. 接口

```
POST /public/standee/order           { code, amountMinor, requestNo, note? }
POST /public/standee/{code}/orders   { amountMinor, requestNo, note? }
→ { payOrderNo, token, expireAt }     付款页拿 token 继续走 near-pay 的付款会话
```

- 没有登录。门店只认立牌码对应的那家，不信请求里的门店；币种、单笔上限也从 near-pay 读。
- 和付款页同域名，Nginx 把 `{前缀}/public/standee/` 转过来，`Host` 必须原样带：付款会话只认顾客打开的域名。
- 限流：同一 IP 每分钟 30 次，同一张码每分钟 120 次。限流存储故障时按现有限流器的口径处理。
- 错误用真实 HTTP 状态：404 码不存在或已停用、410 这张单已取消、429 太频繁、400 金额不对或超限。

## 2. 规则

### 2026-12-17 与 NearPay H5 e81cb9dd 兼容

1. 新增 POST /public/standee/order，JSON 体在原字段上增加必填 code（主分支约束为 1 到 64 位，12 月 17 日现场兼容包允许 1 到 128 位，字符为字母、数字、下划线或短横线）。保留原路径接口。
2. 两者共享域名、IP 与码限流、请求号幂等、错误映射和返回结构。不改表、不改权限。先验证新旧接口，再切代理和付款页。
3. 验收覆盖相同输入、非法码、限流、旧路径回归。回退先撤付款页，保留旧静态资源和原接口。

| 情况 | 结果 |
|---|---|
| 连点、断网重试（`requestNo` 相同） | 同一张订单、同一笔收款，回同一个付款单号 |
| 付过了又点一次 | 回原付款单，页面带顾客去看结果，不会再收一次 |
| 金额超过单笔上限 | 建单前就拒绝，不留没用的单 |
| 今日已达上限 | near-pay 拒绝；订单留着，由 `QuickPayAutoCancelJob` 取消 |
| 没付 | `QuickPayAutoCancelJob` 取消；取消后再用同一个 `requestNo` 回 410 |
| ai-shop 不可用 | **不收款**，付款页提示重试（2026-12-16 定），不回退到 near-pay 直接建单 |

- 订单：`order_kind=QUICK_PAY`，操作员记 `STANDEE`。收款尝试的入口是 `COLLECT_STANDEE`，订单列表按入口筛选时可用。
- 收到钱之后的入账、播报、退款都走门店订单现有流程，没有新增。

## 3. 停用

`PUT /biz/payment/qr-code/disabled { qrCode, voidUnpaid? }`（权限 `mch:pay:qr`，默认只有老板有）

- 停用后扫不开，不能恢复。已打开的付款页还能付完。
- `voidUnpaid=true`：同时作废这张码还没付的单，已打开的付款页立即不能付。

## 4. 测试

- `StoreOrderMysqlTest.od6StandeePaymentLandsAsOneOrder`（真 MySQL，near-pay 用替身）
- `StandeeOrderControllerTest`：状态码、限流、域名透传
- near-pay 侧：`AcqInternalPaymentHttpTest`
- 没做：两个服务连起来跑、真机扫码、真实渠道扣款
