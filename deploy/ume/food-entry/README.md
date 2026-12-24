# 给首店开通餐饮入口（`END_FNB`）

> 状态：步骤已写好、本机走通 · 2026-12-24 · **正式环境没有执行，执行要用户另外批准**

App 看 `GET /biz/stores/{storeNo}/features` 决定餐饮入口显不显示。门店没有 `END_FNB`，餐饮的五项（点餐、菜单、桌台、出品、报表）都不会出现。

## 1 用哪种办法

**首店用本目录的脚本**：在 `n_base` 给这家店加一行授权。不动方案，不影响其他店，不用改配置，不用重启，执行完马上生效。

**后端包要先认得 `END_FNB`**（[任务清单](../../../docs/technical/餐饮-任务清单.md) 1.14）。没有这一改的包，入口会出现，点进去整页「沒有使用權限」。

运营端本来有「单独赠送」的功能（`POST /ops/stores/{storeNo}/subscription/grants`），现在用不了：

- v2 的后端包已经去掉内置商城，这个接口只是转给 platstore。
- 按现有记录，.81 还没有接上 platstore（12-17 的记录，之后没有再核对），接口会回 503。
- 接上 platstore 是整个平台的切换，不该为了开一家餐饮店去做。

美业首店 1124 不能照抄。它的 `END_SERVICE` 是旧包时代写下的一行旧格式授权（状态 `NORMAL`，对着一段订阅期）；当时调的是哪个接口，没有找到记录。

## 2 执行前核对（只读）

库是 `n_base`。`<门店号>` 换成首店的编号。

```sql
SELECT store_no, status, business_type_code, commerce_model, deleted FROM mch_store WHERE tenant_no='MAIN' AND store_no='<门店号>';
SELECT id, state, period_no, start_at, end_at, deleted FROM mch_store_end_grant WHERE store_no='<门店号>' AND entitlement_code='END_FNB';
SELECT * FROM mch_store_end_grant_revision WHERE store_no='<门店号>' AND entitlement_code='END_FNB';
```

第一条应是 `ACTIVE`、`FOOD`、`STORE_V1`、`0`；后两条应没有行。不是这样就先不要执行：

| 查到 | 说明 |
|---|---|
| `commerce_model` 不是 `STORE_V1` | 旧模型的店不看授权，加了也没用。先看 `/features` 有没有餐饮；没有就要先换成新模型，另外处理 |
| 经营类型不是 `FOOD` | 店建错了行业，先改店 |
| 已有 `END_FNB` 的行 | 已经开过，或商城已接管，看 §4、§5 |

再备份这家店的授权：导出 `mch_store_end_grant` 里 `store_no='<门店号>'` 的行。

## 3 开通

在能连正式库的机器上执行。两个变量要和脚本在同一次连接里：

```bash
mysql --default-character-set=utf8mb4 --init-command="SET @store_no='<门店号>', @operator='<执行人>'" n_base < 01-open.sql
```

- 输出 `opened`：加了一行。
- 输出 `nothing changed, see README`：条件不符，一行都没加，回 §2 看是哪一条。

脚本只锁这家店的一行，不改表结构。没有设到期日，免得营业中途失效。执行记录写回本文 §8。

## 4 怎么确认

1. 再跑 §2 第二条：一行，`state=ACTIVE`，`end_at` 为空。
2. 用老板的帐号在 App 里选这家店，餐饮入口出现；或看 `/features`，`group=FNB` 有五项，`status` 都是 `AVAILABLE`。
3. 店员只看到自己岗位用得到的，其余是 `NO_PERMISSION`，这是正常的。
4. 用老板的帐号点进「點餐」，看得到桌台。开通前就试过的手机，最多要等 5 分钟，或关掉 App 重开。
5. 换一家没开通的餐饮店看，应该没有变化。

**入口出现不等于能点单**。后端的 `SHOP_FOOD_ENABLED` 与各项开关、餐饮的表、门店的收款方案与菜单要另外就绪，见[上线开关清单](../../../docs/technical/餐饮-上线开关清单.md)。先把这些开好，再执行本脚本，免得店员看得到却用不了。

## 5 怎么撤回

```bash
mysql --default-character-set=utf8mb4 --init-command="SET @store_no='<门店号>', @operator='<执行人>'" n_base < 02-close.sql
```

输出 `closed`，入口马上消失。授权行留着作记录，之后可以再开。

撤回只是藏起入口，**不会挡住餐饮接口**：已经打开的页面还能继续下单、收款。要停止营业，用后端的餐饮开关。

以后商城正式给这家店开通同一项时，会自动接手这一行；那之后本目录两个脚本都不再起作用，要到商城那边改。

## 6 以后接上 platstore，怎么用运营端开

给第二家店、或把餐饮放进方案时再做。

**先加部署配置**，后端与 platstore 两边都要有，内容相同。后端是 `shop.commerce.mall.accepted-deployments`，platstore 是 `platstore.catalog.accepted-deployments`。在现有列表末尾加一项，**不要覆盖原有几项**：

```yaml
- deployment-no: ume-biz-fnb
  name: 餐飲功能
  code: END_FNB
  entitlement-code: END_FNB
  allowed-business-types: [FOOD]
  client-id: biz-app
  route-policy-ref: commerce-route-v1:BIZ
  acceptance-ref: <真实的验收记录编号>
```

字段填错或验收记录为空，服务起不来。两边都要重启。

| 步 | 在哪 | 做什么 | 权限 |
|---|---|---|---|
| 1 | 运营端 · 业务端 | 选部署 `ume-biz-fnb`，登记 `END_FNB`：范围门店、经营类型 `FOOD`、已验收、启用 | `commerce:catalog:read`、`commerce:catalog:edit` |
| 2 | 运营端 · 商城 · 门店来源 | 给这家店赠送 `END_FNB`，填天数（1 到 36500）与原因 | `commerce:subscription:grant` |
| 3 | 同上 | 撤回：选那条赠送记录，填原因 | `commerce:subscription:revoke` |

platstore 的正式实例现在关着目录编辑，第 1 步之前要先打开；它自己的状态见 platstore 仓库 `deploy/formal/README.md`。这条路没有在本机走过。

## 7 要不要 `END_APP_POS`

**后端收款不需要。** 餐饮结帐、收现金、扫码、刷卡的接口都不查它，只有 `/biz/stores/{storeNo}/pos/access` 查。

App 把「刷卡」「分期与红利」两页挂在这一项上（功能码 `SOFTPOS`），没有就不显示。所以首店要不要开，看 Pocket 的实测：桌边结帐能刷卡、不用进这两页，就不开。真的要开，另外写一份，本目录的脚本不包含。

## 8 验过与没验的

2026-12-24，本机 MySQL 9.7，真后端，`FoodEntryGrantNativeIT` 与 mysql 客户端各走一遍：

- 开通前没有餐饮入口；开通后五项都可用；撤回后消失；撤回后能再开。
- 重复执行只有一行。门店不存在、不是餐饮店、没填行业的旧模型店，都不加。
- 商城没接上时照样有效（与 .81 的现状相同）。
- App（模拟器，两家 `STORE_V1` 的店）：开通的店能开台、点菜、收现金；没开通的店没有入口，直接换会话也被拒。
- 商城之后正式开通：接手原来那行，不会两行并存，撤回脚本也不会误删。

没验：

- 接上 platstore 后读这一行：只读了代码，它会采用后端送过去的授权。
- 真机上的手机画面。
- 正式库现在的状态，执行前照 §2 查。

执行记录：无。
