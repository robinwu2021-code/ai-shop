# 本机美业 + Pocket 联调（issue #68）

在本机用 .61 数据副本起带美业（embedded）的后端，在模拟器上用 Pocket 验收
「班表保存 / 真实可约时段 / 不收款预约 / 回读 / 同键重放」。

| 文件 | 作用 |
|---|---|
| `seed.sh` | 可重复执行的种子：预约策略、一个房间、一个有资格的技师、班表、一个已发布服务，最后查一次真实时段。只走商户端接口，固定幂等键，只许连本机 |

## 种子覆盖什么、不覆盖什么

| 项 | 怎么保证 | 缺了怎么办 |
|---|---|---|
| 预约策略 | `GET store-policies`；10404 时 `POST store-policies/versions`（只接受 `PREPAID_SINGLE`） | 脚本自动补 |
| 房间 | `GET /biz/x/beauty/resource/list` 找 ACTIVE ROOM | 脚本自动补（`POST /biz/x/beauty/resource/create`，全周全天可用） |
| 会做的技师 | `GET /biz/personnel` 本店第一位在职技师（`TECH` 可指定）；`GET /biz/x/beauty/skill/list` 有该商品 | 人员要先建好，没有就报错退出；技能脚本自动补（`POST /biz/x/beauty/skill/update`） |
| 班表 | `GET /biz/x/beauty/schedule/get` 有规则 | 脚本自动补周一至周五 10:00–21:00（`POST /biz/x/beauty/schedule/update`） |
| 已发布服务 | `GET /biz/x/beauty/service/get?skuNo&storeNo` 返回 0 | 商品要在商品端建好、上架、审核通过；脚本报错退出 |

`ST2611247EB2YDAA8E`（Oscar Beauty QA 1124）在 .61 副本里五项都已齐，脚本跑两遍都只读不写。

## 跑法

```bash
TOKEN=<商户令牌> STORE=ST2611247EB2YDAA8E SKU=SK261124HBK83ACNDX ./seed.sh
```

令牌：`POST /biz/auth/otp/send {phone}` → 本机短信是桩，验证码在后端日志
`[sms-stub] otp to … = <code>`（需 `--logging.level.ai.neargo.shop.notify.port.StubSmsGateway=DEBUG`）
→ `POST /biz/auth/identities {grantType:PHONE_OTP, principal, credential, agreed:true}` → `POST /biz/auth/identities/enter {ticket, identityNo}`。

## 本机后端与 81 的差异（都只在本机）

数据库是 `.61` 七个库的副本（127.0.0.1:3451）。主库 `n_base`，`trade`/`product` 绑 `n_trade_full`，`industry` 绑 `n_industry`，`member-marketing` 绑 `n_member`。

| 差异 | 原因 |
|---|---|
| `SHOP_DEFAULT_MARKET=TW` | 缺省 CN；商品 SKU 是 TW，按 market 过滤后查不到 → 服务 10404 → 可约时段 10404 |
| `--shop.modules.product.datasource=trade61` | 不绑时商品走主库，`prd_service_definition` 在 `n_trade_full` |
| `--shop.sms.channel-ready-markets=CN,TW` | 台湾手机号 OTP 回 10515 |
| 主库 Flyway 指向空目录、baseline 99999 | 副本无历史表 |
| `commerce.enabled=true` + 本机 commerce key、`commerce_schema_history` 从 `.61 ai_shop_ume` 拷入 | STORE_V1 门店要求 |
| `shop.auth.token-store=db` | 需要 `AccountSessionVerifier` |
| invoice / secret Flyway 关闭 | 副本结构与迁移不符 |
| `shop.pay.datasource` 指向本机 `n_pay_local`（`.61 ai_shop_ume` 的 68 张 `stl_*`/`pay_*` + `sys_market`、`sys_pay_channel*`） | `ai_shop_ume` 在旧库黑名单 |
| `shop.member.guest.credential-key` 本机随机 | 临客登记回 40042 |
| `n_base` 补表：`usr_otp_test_phone`（空）、`mch_payment_merchant`、`mch_payout_account`、`sys_industry_plan_version`、`commerce_expiry_notice`；`mbr_*` 建成指向 `n_member` 的视图；`n_member.mbr_*.tenant_no` 加默认 `MAIN` | 见下面「后端发现」1、5 |

## 验收结果（2026-12-03，Pocket `a265f7f8` 模拟器 + 后端 v2 `da1dac226`）

| 项 | 结果 |
|---|---|
| 真实可约时段 | 通过：`availability/queries` 返回 48 个候选（complete）；Pocket 下单前按所选时段与价格调用它核对 |
| 不收款预约提交 | 通过：Pocket 代客预约（订金关）→ `appointments/previews` → `appointments`，CONFIRMED |
| 回读 | 通过：`GET appointments`、`GET appointment` 与 Pocket 列表/时间线一致；改约后新时间回读正确 |
| 同键重放 | 通过：同键同体返回同一 `appointmentNo`、不多建；同键换 `previewNo` 回 10409。Pocket 表单不变时重试沿用同键 |
| 班表保存 | **不通过**：10409「資料已被別人改過」。见发现 2 |
| 改约 | 「不指定技师」通过；带技师回 10400，见发现 3 |
| 取消 | 通过 |
| 签到 → 开工单 → 服务提交 → 账单 | 接口能走到签到、开工单；Pocket 走不通，后端在服务提交后的结账处断，见发现 4–6 |

## 后端 / Pocket 发现

1. **`.61 n_base` 缺代码按主库读的表**：`usr_otp_test_phone`（OTP 发送 10500）、`mch_payment_merchant`（`/biz/entities` 10500）、
   `sys_industry_plan_version`（进店 `CHECK_UNAVAILABLE`）、`mbr_member` 等（`/biz/members` 10500）、`ord_checkout_operation`（服务提交 10500）。
   这些表在 `.61` 上只在 `ai_shop_ume`（`mbr_*` 在 `n_member`）。主库为 `n_base` 的实例都会撞到。
2. **班表一保存就 10409**：`ScheduleServiceImpl.saveReservationRule` → `RsvResourceCreateStore.requireNoWork`，资源上只要有未释放的 booking unit（含已过期的、已来店未结账的）就拒绝。
   该技师有 11-30～12-01 遗留的 36 个 CONFIRMED unit 从未释放；Pocket 只看今天起 3 天，旧预约在 Pocket 里处理不到。
   Pocket 文案说「已排的預約不會自動移動」，与后端「有预约就不许改」矛盾，错误文案也误导。
3. **Pocket 改约带技师 → 10400**：`assignments` 只给 `{itemIndex, personnelNo}`，后端 `AppointmentAssignmentReq` 要 `requirementNo`。新建预约那条路从可约候选里取了 `requirementNo`，改约没有。
4. **免留联络方式的临客不能签到**：`CheckInReq.identityProof` 必填（`customerRef` 或 `guestNo + claimToken`），而临客预约没有 guestNo；Pocket 仍显示「簽到並開始」→ 10400。
5. **Pocket 开工单 `startAt=now()`（带秒）→ 10400**；对齐 5 分钟 → 10409；不传 `startAt` 才成功。
6. **服务提交的任务版本**：后端比对 `bty_service_task.version`，`GET work-order` 只给 `scopeRevision`/`bindingRevision`，Pocket 拿 `scopeRevision` 当版本 → 10409。改用 0 后又撞发现 1 的 `ord_checkout_operation`。
7. Pocket 预约网格是本地按班表算的，只在提交时、且草稿带 `expectedPrice` 时才调 `availability/queries` 核对；本次两笔代客预约一笔调了、一笔没调。
