# TDD-脱敏按用途配置

> 状态：已实现（2026-12-25），已合入 v2，未部署
> 关联需求：用户 2026-12-25 口头需求，无 PRD；公共组件提取第 2 批（T6、T7）
> 档位：1（新增配置项）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 脱敏可配置，按用途分开 | `MaskScope` 四类，各一个配置键 |
| AC2 | 界面、接口、小票默认显示完整手机号、姓名、邮箱 | `DISPLAY` 默认关 |
| AC3 | 日志、审计、发送记录默认仍遮 | `LOG` 默认开 |
| AC4 | 入库的已遮列默认仍遮，读出来仍是尾四位 | `STORED` 默认开；不为显示去解密原号 |
| AC5 | 身份验证完成前返回的提示默认仍遮 | `UNVERIFIED` 默认开 |
| AC6 | 判断只在一处，静态调用也生效，默认值一行能改 | `Masks` 判断，默认值写在 `MaskScope` 枚举里 |
| AC7 | 值再短也不漏原文 | 统一走 `Masks`：手机号不足 8 位按尾四位遮，四位及以下全遮 |

## §1 现状与影响面

- `Masks` 自称唯一口径，实际另有约 10 份手写，其中两处短值直接返回原文。
- 会变的：B 端会员、优惠券、储值、美业顾客列表的手机号，会员码的称呼，配送交接单的收件人与电话，运营端商家详情的联系电话、建员工时的收件邮箱。字段名与结构不变，只变值。
- 不受影响：只存了尾号的数据仍只能显示尾号；帐号类（银行帐号、商户号、员工帐号、设备标识）的显示仍留尾四位；密钥、机器人地址一直遮，不归这组开关管。发送记录里的收件标识（含 openId、推送设备标识）随 `LOG`。

## §2 方案

### 契约变更

端点、库表、权限码、i18n：无。接口字段的值见 §1。配置项：

| 键 | 环境变量 | 默认 | 管什么 |
|---|---|---|---|
| `shop.privacy.mask.display` | `SHOP_PRIVACY_MASK_DISPLAY` | `false` | 已登录、有权限的人看到的界面与接口返回，小票 |
| `shop.privacy.mask.log` | `SHOP_PRIVACY_MASK_LOG` | `true` | 日志、审计文案、帐号变更记录、通知发送记录 |
| `shop.privacy.mask.stored` | `SHOP_PRIVACY_MASK_STORED` | `true` | 写进库的已遮列：结算帐号、收款帐号、发票投递收件邮箱 |
| `shop.privacy.mask.unverified` | `SHOP_PRIVACY_MASK_UNVERIFIED` | `true` | 看的人没有通过登录或权限判断：二次验证与找回的提示、免登录物流链接、企业微信群消息 |

只接受 `true` / `false`，留空用默认值，写错启动失败。每个进程各自读配置，改了要重启，只影响之后产生的内容；已写进库、已生成的小票不回改。

关掉 `stored` 会把完整银行帐号明文写进 `settle_account_masked`、`account_masked`（原号另有加密列），一般不要关。
关掉 `log` 后，发送记录按收件人搜索时按完整值匹配，搜不到之前遮过的旧记录。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-base/.../common/MaskScope.java` | 四类用途、配置键、默认值 |
| 新增 | `shop-base/.../common/MaskEnvironment.java` | 启动最早期读配置并装进 `Masks`，做法同 `BusinessZoneEnvironment` |
| 修改 | `shop-base/.../common/Masks.java` | 补 `name`；各方法加用途参数，关掉时返回原文 |
| 修改 | `shop-core`、`shop-merchant`、`shop-gateway`、`shop-notify`、`invoice-domain`、`shop-base-auth` | 调用处写明用途，删除手写副本 |

### 关键接口

`Masks.phone / email / name(raw)` 等同 `DISPLAY`；`(raw, MaskScope)` 指明用途，**写日志、审计、入库必须指明**。
`Masks.tail(raw)` 一直遮，`tail(raw, scope)` 才看配置。

按权限决定遮不遮的地方（如美业 `DisplayNames.maskedName`：没有顾客资料权限的人只看首字）不是展示偏好，不要改成走 `DISPLAY`。

### 已定：不随 `DISPLAY` 变

商家订单里，自送与快递以外的履约方式（如自提），收件人电话只给尾四位，要联系走平台客服（用户 2026-12-25 确认保持）。这是业务规则，写在 `MerchantOrderServiceImpl.receiverFor`，不看脱敏配置。

### 保持现状、待用户决定

- 团购成团前不显示门牌、他人的取货资料。
- 免登录物流链接：持链接即可看，电话仍遮。

## §5 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC6 | `MasksTest#eachScopeIsSwitchedOnItsOwn`、`MasksTest#environmentInstallsConfiguredValues`、`MasksTest#invalidValueStopsStartup` |
| AC2–AC5 默认值 | `MasksTest#defaultsShowOnlyDisplay` |
| AC2 | `OrderPrintFactRecorderTest#handoverFollowsDisplaySetting`、`BizMemberSessionFlowTest` |
| AC3 | `StaffContactAuditTest`、`TestIdentityServiceTest#auditTargetIsMasked`、`NotifyLogFlowTest` |
| AC4 | `PayoutAccountServiceTest#maskedColumnFollowsStoredSetting` |
| AC5 | `PosPinRecoveryTicketTest` |
| AC7 | `MasksTest`、`StaffContactAuditTest`、`OpsStoreLoginControllerTest` |
