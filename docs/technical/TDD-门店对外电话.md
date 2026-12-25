# TDD-门店对外电话

状态：已实现，未部署（用户 2026-12-25「加对外电话」）
档位：1（加一列、一个商家接口，顾客接口加字段）
关联：[TDD-美业顾客网页预约](TDD-美业顾客网页预约.md) 的 G6 · [TDD-门店联系与独立平台主体](TDD-门店联系与独立平台主体.md)
创建：2026-12-25 · 最后更新：2026-12-25

顾客预约页多处写「請聯絡門店」，却给不出电话。门店现有的 `contact_phone` 是联系人的号码，可能是私人手机，不能对外。所以单独加一个由店主自己填的对外电话。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 店主能填、改、清掉对外电话，不影响联系人、基本资料、营业时间 | `POST /biz/store/settings/public-phone`，自己一节版本 `PUBLIC_PHONE` |
| AC2 | 没填就是没有，任何时候都不拿联系人电话、寄件电话或登录手机顶替 | `StoreDirectoryPortImpl#card` 只读 `public_phone`，空白当没填；迁移不带旧值 |
| AC3 | 顾客在门店页与自己的预约里看得到 | `PublicStoreVO.phone`、`MyBookingVO.storePhone` |
| AC4 | 店主有地方填 | Pocket「門店設定」 |

不做：b-app 填写页、运营端、零售门户与小票显示、点餐网站页面。

## §1 现状

- `mch_store` 只有 `contact_phone`、`ship_sender_phone` 两个号码，都不能对外。
- 门店设定已经按节存：每节比较自己的版本，互不覆盖。新字段照这个做法加一节，不塞进 `CONTACT`：那样旧端存联系人时会缺字段。
- 正式的 `mch_store` 在 `n_base`，迁移放 `db/n_base`，不放已停用的 `db/migration`。

## §2 设计

**库表**：`n_base.mch_store` 加 `public_phone VARCHAR(32) NULL`，脚本 `V11__mch_store_public_phone.sql`，手工执行。

| 接口 | 变化 |
|---|---|
| `POST /biz/store/settings/public-phone`（新） | 送 `expectedVersion`、`publicPhone`，返回与其他几节相同。权限 `biz:store:admin`。空串是清掉；最多 32 字，只收数字与 `+ - ( ) . #` 和空格，不合回 10400；版本过期回 10409 |
| `GET /biz/store/settings` | `sectionVersions` 加 `PUBLIC_PHONE`，`allowedActions` 加 `EDIT_PUBLIC_PHONE`，`profile` 加 `publicPhone` |
| `GET /biz/store` | 加 `publicPhone` |
| `GET /mp/x/beauty/store/get`、`service/list`、`service/get` | `store` 加 `phone`，没填为空 |
| `GET /mp/x/beauty/appointment/list`、`get` | `booking` 加 `storePhone`，没填不带 |

**模块**：`shop-merchant`（实体、门店设定、门店名片）、`shop-gateway`（接口）、`commerce-spring-boot-starter`（放行路径）、`shop-base`（`StoreCard`、`ServiceCatalogFactsPort.Store` 加字段）、`shop-core`（带出）、美业 `beauty-api`、`beauty-core`；Pocket `feature/store`。

**上线顺序**：**先跑 V11，再换包**。新包读门店时会带上这一列，没有列的话所有读门店的地方都会报错。旧包不认得这一列，先加没有影响。美业独立部署时，宿主与美业一起换。本机连旧库开发的，也要先跑这一份。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC2 | `StorePublicPhoneFlowTest`（走真实接口，本机 MySQL） |
| AC1 权限与路径 | `BizEndpointPermTest`、`StoreOpeningRoutePolicyTest` |
| AC3 | `PublicCatalogIT`、`CustomerBookingIT` |
| AC4 | Pocket `StoreSettingsTest#publicPhoneIsSavedAndCleared`、`#remotePublicPhoneSendsTheVersionItRead` |

2026-12-25 本机都通过。V11 在一次性 MySQL 上按正式库的建表语句实际执行过。

**没验证的**：没有在 Pocket 真机或模拟器上看过画面。`StoreSettingsMysqlTest`、`AccessMysqlFixture`、`PaymentCollectionMysqlFixture` 只补了列，用到它们的测试要另外的 MySQL 环境变量，没有跑。`CoreIndustryNeutralTest` 是红的，列出的 11 个文件都不是这次改的。

## §6 偏差说明

- Pocket 原来的「電話」显示的是联系人号码，改名「聯絡電話（只有店裡看得到）」，免得与对外电话混淆。
