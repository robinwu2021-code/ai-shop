# ai-shop × near-pay 收单 v2 联调 · 交接（2026-12-04）

接手先读本篇，再按需读文末「相关文档」。时间均为 UTC。
本篇不含任何口令、密钥、凭据明文。账号、密钥的位置见「配置」一节，取值在服务器上。

## 一、一句话现状

- **门店 1121 的 H5 扫码收款已在 near-pay 新收单链路打通**：蓝新付款 → near-pay 推送 → .81 验签 → 写入收款回执 → 发「收款成功」站内信。商户 App 实时播报的报错已修复，还没在 App 上实际看过播报效果。
- **商城单（C 端）**：
  - ai-shop 侧已改走 near-pay v2：发起、确认、退款、支付成功推送接收端都已完成并部署。推送的签名、回执、IGNORED 都已联调通过。
  - 但 .81 上 C 端下单链路在新分库下缺约 15 张表，下不了单。用户定：C 端先不处理。
- **B 端商户 App**：near-pay 已于 10:56 把 B 端收款接口按收单库重做好（v2 `6f7180df`），pocket 会话正在用 1121 店主账号联调。

## 二、环境

| 组件 | 位置 | 版本 / 说明 |
|---|---|---|
| ai-shop | .81 容器 `ai-shop-v2-beauty`，18190 | 包 `v2-46b47ec71-pay-608c8c749-beauty`：.81 原包 `46b47ec71` 加本次 4 个支付提交，cherry-pick 后构建。**v2 最新代码在 .81 启动失败**，见第六节 |
| near-pay | 166，Nacos 服务名 `near-pay` → 18083（容器 `nearpay-test`，测试环境） | 由 pay 会话维护，最新 `6f7180df` |
| 166 本机转发 | `127.0.0.1:18081/18082` → .81:18190 | 运营身份回调、商户 App（`tw.neargo.ai/shop-api/biz/*`）、near-pay 推送都走这里 |
| 数据库 | .61:3307 | 主库 `n_base`，交易库 `n_trade_full`，另有 `n_member`、`n_service`、`n_industry`、`n_common`、`n_job`；near-pay 收单库 `n_pay_acquiring` |

**门店 1121**：`ST2611210W463ZZ12A`，主体 `MUME88600253990002308`（UME 导入、未登记自然人）。
- 平台商户 `PM2026120414560001`，来源关联 `SLC065966F6B374334`（已核验）。
- 蓝新账户由 near-pay 侧开通，产品 `NEWEBPAY_CARD_ONETIME`。
- 收款码 `oscar-1121`，H5 入口 `https://twpay.umeshop.ai/s/oscar-1121`。

## 三、今天做了什么（按时间）

1. **.81 打开门店同步**：`--shop.nearpay.store-sync.enabled=true`，PAY 回落地址改为 166:18083，env 里的 false 也改成 true。门店 1121 同步进收单库；near-pay 修了门店认领表查错库的问题。
2. **建档与核验**：主体是未登记自然人，没有统编，走不了「申请支付服务」。按用户批准，用测试超管做运营端「UME 迁移建档」，建出 PM 号，并核验来源关联。
   - 说明：B 端「申请支付服务」必须填 `legalName` 和 `registrationNo`，调 `source-links/apply`（realm=MERCHANT），不经 `entity-profiles`。非 UME 的未登记自然人目前两条路都走不通。
3. **权限**：运营配置角色 `NP_IT_CONFIG` 补了门店全量同步功能点 `ACT__MERCHANT_STORE_NEARPAY_SYNC`，在 `n_base.sys_role_point` 新增一行。来源核验权限它本来就有。
   - 运营端「设置角色功能点」接口在新库下报 10500（插入缺 `tenant_no`），未修。
4. **重放 11 月卡住的门店同步**：11 条投递全部送达，按 `JdbcOutboxStore.operate` 的语句执行，并补了审计。
5. **打开商户收款推送接收端**：`shop.payment-collections.enabled=true`。近付以 PRODUCTION 环境推送，`X-Source-App: CHECKOUT`。
6. **收款播报与站内信拆分**：TDD-收款播报与站内信拆分。
   - 站内信经通知模块发，带 `biz_type=PAYMENT`。
   - 播报直接按门店读 `payment_collection_receipt`，帧去掉 `messageNo`、改带 `receiptNo / amountMinor / currency`。
7. **订单支付改走 near-pay v2**：TDD-订单支付改走near-pay收单v2，开关 `shop.pay.acquiring.mode=v2`，.81 已切换。
   - 发起：`/v2/payments` + `/v2/payments/start`，蓝新 MPG 转 FormPost。
   - 确认：按 outOrderNo 调 `/v2/payments/query`，渠道按 `platformProduct` 比对。
   - 退款：`/v1/refunds`。
   - 商城单推送接收端：`POST /internal/payment-results/orders`。验签沿用收款推送那套；回查一致才 `markPaid`；回执状态为 APPLIED / DUPLICATE / IGNORED，回查不符回 409，回查失败回 503，验签失败回 401。
8. **合并修复会话的分支** `claude/v2-biz-10500-fixes`，即 TDD-B端接口新分库10500修复：
   - `/biz/schedules` 缺参改回 10400；
   - `/biz/merchant/payment` 无支付商户时返回「未开通」占位；
   - 发票通道改为两步直接开通，删掉申请相关端点。
9. **修预推送闸门的重复端点**（#78）：生成器把权限码相同的同一端点合成一行；重新生成过期生成物。

## 三之二、子任务与子会话

| 子任务 | 由谁做 | 状态 | 代码 / 文档 |
|---|---|---|---|
| 修 v2 三处读旧表的 B 端接口（排班缺参、支付商户号、发票通道） | 子会话「修 v2 三处读旧表的 B 端接口」，分支 `claude/v2-biz-10500-fixes` | **已完成，已并入 v2**（`fba638b21`）。**未部署到 .81**：.81 现在的包不含这些改动，要上 .81 就按第六节 cherry-pick 后重新打包 | [TDD-B端接口新分库10500修复](../../technical/TDD-B端接口新分库10500修复.md) |
| ↳ Pocket 跟进发票接口改动 | pocket 会话 | 未做：申请类端点已删，改为 `POST /biz/invoice-channel-accounts` 建账户，再 `…/{accountNo}/credentials` 提交凭据 | 调用点清单见该 TDD §2.0-D3 |
| ↳ 发票模块 MySQL 测试 | — | 需要本机 MySQL 环境（`COMMERCE_MYSQL_URL`）。子会话报告 67/67 通过，本会话合并后没有复跑 | — |
| 券改走会员营销库 `ent_*` | 未开始（有待启动的会话卡片） | issue #75，须先由用户确认券迁移 TDD 的 §2.0 | `docs/technical/TDD-券迁移-旧券链改走权益服务.md` |
| 本地进件写路径退役 | 未开始 | issue #76 | — |
| 美业结账缺表 | 未开始 | issue #77 | — |
| 预推送重复端点 | **已完成**（本会话） | issue #78 已关闭，修复见 `4f44aba7d` | — |
| 预推送 23 条守卫失败 | 未开始 | issue #79 | — |
| near-pay 侧：B 端收款按收单库重做、商城单推送签名、G6、G7 | pay 会话（near-pay 仓库） | 已部署到 166，最新 `6f7180df`（10:56Z） | near-pay 仓库 `docs/database/v2/支付成功推送ai-shop方案-2026-12-04.md` |
| B 端商户 App 联调 | pocket 会话，使用门店 1121 店主账号 | 进行中 | — |

## 四、配置（.81，均已备份）

- `run.sh` 命令行：`--shop.nearpay.store-sync.enabled=true --shop.pay.acquiring.mode=v2`，PAY 回落 `http://192.168.3.166:18083`。仓库副本 `deploy/ume/v2-166-release/beauty81/run.sh` 已同步。
- `conf/retail-v2-notification.env`：门店同步、收款推送两组开关已改为 true；新增 `SHOP_PAY_INTERNAL_CALLER_CREDENTIALS_MALL`。
  - 该凭据在服务器上随机生成、未外传。near-pay 关闭开放模式时需要它的 SHA-256，pay 会话已拿到。
- 备份文件名（都在 `/data0/app/ai-shop-v2-beauty/` 下）：
  - `run.sh.before-storesync-20261204T050109Z`、`run.sh.before-acquiring-v2-*`
  - `conf/retail-v2-notification.env.before-storesync-*`、`before-paycollect-*`、`before-mallcred-*`
  - `release-ref.before-*`
- 回退：`release-ref` 改回 `46b47ec71`，`run.sh` 去掉 `--shop.pay.acquiring.mode=v2`，执行 `run.sh restart`。

## 五、未完成 / 待办

| 事项 | 状态 | 去处 |
|---|---|---|
| B 端商户 App 联调（发起收款、收款码、订单、退款、BIZ_COLLECT 推送挂门店零售单） | near-pay 已就绪，pocket 在测 | pocket 会话；ai-shop 侧问题找本会话 |
| ai-shop 权限码同步：删 `pay:approval-flow:view`、`pay:approval:dispatch`，加 4 个 `*:approve` | near-pay 新版审批带来的，**未做** | 按 near-pay 子会话说明另做 |
| C 端商城下单链路缺约 15 张表 | 用户定先不处理 | 盘点见「相关文档」 |
| 真实商城单入账联调 | 依赖 C 端下单链路 | — |
| 美业结账缺 `ord_industry_order_source`；美业单在 v2 模式下发起会失败 | issue #77 | — |
| 券读写旧表 `pmt_coupon` | issue #75 | — |
| 本地进件写路径与 `mch_payment_merchant` 退役 | issue #76 | — |
| 预推送 23 条守卫失败 | issue #79 | v2 正常推送仍需 `--no-verify` |
| v2 最新代码在 .81 启动失败：`bookingMappers.PersonnelSkillMapper` bean 名冲突，来自 `c237eb98e`（美业预约引擎迁移） | 未提 issue | 美业负责人；修好前 .81 只能用 cherry-pick 包 |
| .81 部署子会话的 B 端修复（排班、支付商户号占位、发票直接开通） | 已合入 v2，未部署 | 部署前要先通知 Pocket：发票申请端点会消失 |
| near-pay 缺口：查单不带渠道交易号与成功时间（G2）；没有退款查询（G1） | 绕开中 | pay 会话 |
| 5 个依赖旧收款表的 MySQL 集成测试被 `@Disabled` | 待按新方式重写 | TDD-收款播报与站内信拆分 §6 |
| 0 元单在 v2 模式下会被 near-pay 拒（金额须大于 0） | 待定 | TDD-订单支付改走near-pay收单v2 §6 |
| 运营端「设置角色功能点」接口 10500（缺 `tenant_no`） | 未修 | — |

## 六、怎么连、怎么查

- 服务器经 UME 跳板机访问。临时 ssh 配置不进仓库，见本机项目记忆中的「near-pay 联调现状 12-04」。
- .61 MySQL：用 mysql9 容器的 root，只做只读查询；写操作须用户批准，并先备份。
- 运营端自动化登录：`scripts/automation/_ticket.py`。私钥在用户的 env 目录；要用带 `cryptography` 的 Python 运行。测试超管 `ST-V2TEST-ADMIN` 的使用须用户逐次批准。
- 打 .81 包：
  1. 在 `46b47ec71` 基础上 cherry-pick 需要的提交；
  2. `mvn -o -pl shop-app -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded`；
  3. 上传到 `releases/shop-app-v2-<ref>-beauty.jar`，改 `release-ref`，执行 `run.sh restart`。起不来就改回 `release-ref`。

## 七、相关文档

- [TDD-订单支付改走near-pay收单v2](../../technical/TDD-订单支付改走near-pay收单v2.md)
- [TDD-收款播报与站内信拆分](../../technical/TDD-收款播报与站内信拆分.md)
- [TDD-B端接口新分库10500修复](../../technical/TDD-B端接口新分库10500修复.md)
- [C端商城下单链路-新分库缺表盘点](../../technical/C端商城下单链路-新分库缺表盘点-2026-12-04.md)
- [oscar-pay-sync-2026-12-04](../oscar-pay-sync-2026-12-04/README.md)：同日另一会话的直接写库方案，已被本篇的路线取代
- 联调方案（Claude Docs）：ai-shop × near-pay 支付联调方案（Oscar 单店全流程）
