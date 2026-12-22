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

## 5. 本仓库 `checkout-h5` 切到立牌建单（2026-12-22，零售任务 T1.6）

> 档位 1：只动 H5 调哪个端点。后端端点、库表、权限、i18n 词条都没动。依据：`零售-任务清单.md` T1.6、`零售-功能接口库表对齐.md` Q6。

### 5.1 新旧两条链对照

静态码页是 `/q/:code`（`checkout-h5/src/views/code.ts`）。读码信息、付款、查结果三步两条链相同，只有「建单」这一步不同。

| 步骤 | 旧（改之前） | 新（改之后） |
|---|---|---|
| 读码 | `GET /checkout/v1/codes/{code}` → near-pay | 不变 |
| 建单 | `POST /checkout/v1/codes/{code}/orders`，体 `{ amountMinor }` → near-pay `AcqCheckoutService.orderByCode` | `POST /public/standee/order`，体 `{ code, amountMinor, requestNo }` → ai-shop `StandeeOrderController` → `StandeeOrderService.order` |
| 建单返回 | `{ payOrderNo, token, expireAt }` | 同样三个字段，H5 后续不用改 |
| 付款、查结果 | `GET /checkout/v1/sessions/{token}`、`POST …/pay`、`GET …/result` → near-pay | 不变，用新端点返回的 `token` 与 `payOrderNo` |
| ai-shop 落表 | 无，没有门店订单 | `ord_store_order`（`order_kind=QUICK_PAY`、操作员 `STANDEE`）、`ord_terminal_payment`（`entry=COLLECT_STANDEE`）；付清后 `ord_payment` 按支付单号记一次并结清订单 |
| near-pay 落表 | `CHECKOUT_QR` 支付单 `acq_pay_order` + 会话 `acq_checkout_session`，不关联业务单 | 经 `/internal/pay/v1/biz/standee-codes/resolve` 认门店，再经门店收款接口建支付单与会话，关联门店订单号 |
| 重复提交 | H5 不带请求号，near-pay 每次给一个新的，断网后重试就是两张支付单 | 同一 `code + requestNo` 是同一张订单、同一笔收款 |

### 5.2 H5 的改动

| 文件 | 改动 |
|---|---|
| `checkout-h5/src/api.ts` | 去掉 `orderByCode`，加 `standeeOrder`（`POST /public/standee/order`）与 `newRequestNo`；状态 200 但业务码不是 0、或返回里没有令牌，都按失败处理（ai-shop 入参校验回 200 + 业务码；分流没配好会拿到静态页） |
| `checkout-h5/src/views/code.ts` | 建单改调 `standeeOrder`；请求号按金额记在这一次页面里；新台币带角分的先在页面拦掉 |
| `checkout-h5/mock.ts`、`vite.config.ts` | 本机假接口与代理加 `/public/standee`（代理目标 `STANDEE_API`，默认 `http://localhost:8080`，`Host` 原样带） |
| `checkout-h5/src/app.test.ts` | 静态码的用例改成新端点，补请求号、410、业务码非 0、新台币整数元五条 |

规则：

- 请求号 `qr-` 加 32 位十六进制随机数。同一次页面里同一金额重试用同一个；重新打开页面、返回后再输，是新的一笔。没付的旧单由 `QuickPayAutoCancelJob` 取消。
- 建单回 410（这个请求号的单已取消）：留在本页显示后端给的话，再点换新请求号。回 404：显示「这个收款码已停用」。其它错误显示后端给的话，没有就显示网络提示。
- ai-shop 不可用时不收款，不回退到 near-pay 的旧建单（与 §2 一致）。
- 新台币只收整数元：`StoreOrderCollectionService.quickOrder` 会拒带角分的金额，旧链不拒。H5 先拦，提示「请输入正确的金额」。
- `/q/:code` 不分整店码与桌码，全部走新端点（near-pay 的解析接口两种码都认）。`orderByCode` 在 H5 里没有别的调用方，所以删掉；near-pay 的 `/checkout/v1/codes/{code}/orders` 本身没动。
- 没有带顾客备注 `note`：这版 H5 页面上没有备注输入框。

### 5.3 上线顺序与回退

1. ai-shop 先有 `POST /public/standee/order`，并且它连的 near-pay 有 `/internal/pay/v1/biz/standee-codes/resolve` 和 `presentAs=STANDEE`。
2. 付款页域名的 Nginx 把 `/public/standee/order` 转给 ai-shop，`Host` 原样带（付款会话只认顾客打开的域名）。每个域名、每个前缀都要配。
3. 最后发 H5。H5 先发会让立牌收不了款：请求落到 near-pay 或静态站点，回 404 时页面提示「这个收款码已停用」，回静态页时提示网络不好。

回退：重新发上一版 H5 静态包即可，它调的 near-pay 旧端点还在。后端与 Nginx 不用回退。

### 5.4 发现

- **现网付款页不是本仓库这份。** 12-17 发到 166 的是 near-pay 仓库的 `checkout-h5`（main `e81cb9dd`），那一版已经调 `/public/standee/order`（见[部署与沙箱验收](./reference/扫码刷卡-部署与沙箱验收-2026-12-17.md)）。本仓库这份只在本机预览和界面清单里用，这次改动让两份一致。
- **near-pay 的 `v2` 分支没有立牌这一段。** 本机 near-pay 仓库 `v2` 落后 `origin/main` 237 个提交：`v2` 的 `checkout-h5/src/api.ts` 仍调 `/codes/{code}/orders`，后端也没有 `standee-codes/resolve`。从 near-pay `v2` 发付款页，立牌会回到只建支付单；从 `v2` 发后端，ai-shop 的立牌建单会失败。near-pay 侧要先把 main 的立牌改动合进 `v2`，这不在本任务范围。

### 5.5 验证

| 项 | 结果 |
|---|---|
| `npm run check -w ai-shop-checkout-h5`（类型、单测、构建、体积） | 通过，25 条单测，首屏 gzip 8.2 KB |
| 浏览器 + 本机假接口：`/q/QR-DEMO` 输 12.5 → 下一步 | 发出 `POST /public/standee/order`，回 200，进入 `/c/demo-cn` 付款页；没有再调 `/codes/…/orders` |
| 后端 `StandeeOrderControllerTest`（5 条）、`StoreOrderMysqlTest#od6StandeePaymentLandsAsOneOrder`（1 条，真 MySQL，near-pay 用替身） | 6 条通过、0 跳过。后者断言同一请求号只有一行 `ord_store_order`（`QUICK_PAY`、`STANDEE`）和一行 `ord_terminal_payment`（`COLLECT_STANDEE`）。后端代码没改，这是对现有行为的确认 |
| 浏览器 → 真 ai-shop → 真 near-pay 整条链 | **没做**。本机没有在跑的 ai-shop v2 与带立牌接口的 near-pay |
| 现网「立牌收款是否都有门店订单」 | 不在范围，要现场环境查 |
