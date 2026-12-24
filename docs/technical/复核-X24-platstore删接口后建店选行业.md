# 复核 X24：platstore 删了接口，建店会不会选不到行业

结论：**不会，可以关掉。** 但 platstore `d79dd97` 不能单独换上去，那会坏别的地方，见 §3。
复核：2026-12-24，后端 `766addc8b4`，platstore `d79dd97`。对应任务清单 R5。

## 1 建店时行业从哪来

| 步 | 走哪里 | platstore 没给结果时 |
|---|---|---|
| 打开建店页 | `GET /biz/merchant/store-setup` → `PlatstoreFoundation#businessTypes` → platstore `queries/business-types` | 用上次成功的结果；没有就用**本地行业字典** `sys_dict_item` |
| 列行业与子行业 | 本地行业字典，只留经营类型已发布的 | 一样是本地 |
| 提交建店 | `MerchantStoreCreation#prepare` → platstore `queries/store-setup-types` | 记一条警告，放行 |
| 店建好以后 | `PlatstoreStores#created` → platstore `stores/{店}/provision` | 记一条警告，店照样在 |

`StoreProvisioningFacade`、`InitializeStoreCommand` 是 platstore 内部的类，后端从来不引用。真正影响后端的是它同时删掉的 7 个 HTTP 地址：

`queries/business-types`、`queries/store-setup-types`、`queries/store-context`、`queries/subscription-facts`、`queries/paid-stores`、`stores/{店}/provision`、`stores/{店}/relink`。

## 2 为什么不会空

- 把 `d79dd97` 真的启动起来逐个调过：7 个地址都回 404，回文里没有 `msg`。后端把这种回应当成「商城没给结果」，走上表右边那一列。
- 这条退路是 `3bf17e6e3f`（12-17）加的，报问题的那版后端 `ff603d70db` 里已经有。
- 正式库的字典里有 3 个行业、34 个子行业（见 `deploy/ume/v2-166-release/README.md`）。
- 补了测试 `PlatstoreRemovedQueriesTest`，用真实的 404 回文：行业照样列得出，店照样建得成。

**联调时看到的「空」是怎么来的，没有查到。** 代码里只有两种情况会空：platstore 答了、但答的是空列表（它那边没有发布方案），或本机的行业字典没有数据。两种都和删接口无关。再遇到时，先看 `store-setup` 的回文和这两处数据。

## 3 单独换上 `d79dd97` 会坏什么

配套的后端改动在分支 `claude/v2-1-mall-port-23f620`（`9b4cd5650d`、`a4f4c2b58f`），**没有合进 `v2`**，落后 1500 多个提交。只换 platstore，不换后端：

| 坏什么 | 原因 |
|---|---|
| 门店的方案与订阅查不到 | `store-context` 没了。门店首页仍能打开，只剩本地已授权的功能 |
| 买方案单走不完 | 新版 platstore 要回头调后端的 `entitlement/*`，`v2` 没有这几个 |
| 门店换主体失败 | `relink`、`subscription-facts` 没了 |

所以规矩照旧：**platstore 与后端要一起换。** 按 platstore 的部署文档，`.80` 上跑的是更早的 `daa4f7f`，`.81` 还没有接过去；这是文档写的，我没有连上去看。

## 4 开第一家店要留意的

`.81` 的启动脚本开着 `plan-confirmation`：新店建好是「待开业」，要等方案单完成，或由运营端手动通过才会开业。platstore 没接通时方案单走不了，**要由运营在「商户 → 门店」里手动通过**（`/ops/stores/{店}/operational-review/decide`；接了审批中心的话在审批中心通过）。

这与 X24 无关，但会挡开店，请记进开店步骤。
