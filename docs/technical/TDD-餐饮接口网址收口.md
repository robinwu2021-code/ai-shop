# TDD-餐饮接口网址收口

状态：已实现（代码与自动化测试；没部署，Pocket 还没换）
关联：[新旧网址对照](餐饮-接口网址对照.md) · [TDD-接口路径不带参数-全量](TDD-接口路径不带参数-全量.md) · [TDD-pocket接口路径对齐](TDD-pocket接口路径对齐.md)
创建：2026-12-23

## §0 对账一 · 需求 → 设计

用户规则：餐饮接口一律 POST 加固定路径，编号（包括 `storeNo`）放 body，不放路径。

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 商家端每个带编号的地址，都有一个 POST 固定地址 | 网关别名表 `biz-noid-aliases.tsv`；已有正式接口的直接用 |
| AC2 | 不带编号但不是 POST 的，同样有 POST 固定地址 | 同上 |
| AC3 | 旧地址照常可用；新旧地址返回、权限码、幂等、门店范围、操作日志一致 | 改写在鉴权之前，后面看到的是同一个接口 |
| AC4 | 编号缺失、没登录、没权限、别家门店，新地址都拒绝，且与旧地址同一个错 | `NoIdPathAliasFilter` 与原接口 |
| AC5 | 查询条件放 body，列表条件（报表选多家店）不丢 | `NoIdPathAliasFilter` |
| AC6 | 新旧对照表齐全，写明字段与谁在用，没人用的标建议删除 | [餐饮-接口网址对照](餐饮-接口网址对照.md) |

**不做**：顾客端 `/mp/x/food`；语音与提醒的 4 个地址归另一个任务，只列在对照表；旧地址这次都不删。

## §1 现状与影响面

- 扫描 `food-web` 全部控制器：商家端 280 个接口，带编号的 126 个，不带编号但不是 POST 的 8 个，合计 134 个。
- 其中 23 个在控制器里已有正式的 POST 接口，24 个已有合规的 POST 别名，4 个归别的任务，剩 83 个这次补。
- 除 Pocket 外没有别的调用方（`ops-web`、`b-app`、`c-app`、两个餐饮 H5 仓库、后端内部都查过）。
- 不动表结构，没有新权限码，没有新错误码。

**与全量 TDD 的差别**：那一篇规定「查询用 GET 加查询串」。餐饮按用户后来定的规则，查询也用 POST。
餐饮的正式地址以对照表为准，API 清单的生成器也读它；其他模块不变。

## §2 方案

83 个新地址加进网关别名表，每行把固定地址改写到现有接口。鉴权、门店准入、幂等、操作日志看到的都是原来的接口，不改控制器，也就不会和正在改餐饮代码的其他任务冲突。

### 规则

- body 里的编号参数名沿用原接口的名字，如 `configNo`、`skuNo`。`storeNo` 不传取 `X-Store-No`。
- 查询类接口：body 里其余字段变成原接口的查询条件，应答加 `Cache-Control: no-store`。
- 列表条件用逗号拼成一个查询参数。元素本身带逗号、是对象或空值、或查询串里又给了同名参数，回 400。
  以前这种列表会被直接丢掉，查出来的是没筛过的结果。
- 餐饮旧的 GET 固定地址、复数或带 `store/` 的固定地址保留，Pocket 换完再删。

### 命名

对象用单数，动作放最后，沿用 java.md §4.1 的动作词，没有新增。已在用的 `task/fire`、`queue-ticket/call` 这类动作保留原名。

### 换到正式接口时要注意的差异

这几条的新地址是控制器里早就有的正式接口，与旧地址不完全一样：

| 新地址 | 与旧地址的差别 |
|---|---|
| `check/get`、`check/list` | 结帐中的单如实返回 `SETTLING`；旧地址把它显示成 `OPEN` |
| `table/list` | 多了有没有桌码 `hasTableCode`、先付推算的占用 `prepayDining` |
| `store-policy/get` | 只给当前生效的规则，不能按日期查 |
| `course/list`、`course/create`、`course/status/update` | 有「接单」或「核销」之一即可；旧地址只认「接单」 |

### 模块设计（计划改动）

| 文件 | 改什么 |
|---|---|
| `shop-gateway` `gateway/biz-noid-aliases.tsv` | 加 83 行 |
| `shop-gateway` `NoIdPathAliasFilter` | 查询类 POST 支持列表条件 |
| `backend/scripts/gen-api-catalog.py` | 餐饮的正式地址读对照表 |
| `NoIdPathAliasFilterTest` | 列表条件；对照表与代码对账 |
| `FoodFixedUrlNativeIT`（新） | 新旧地址逐条比对，跑真实 MySQL |
| `docs/technical/餐饮-接口网址对照.md`（新） | 对照表 |

## §5 对账三 · 实现 → 需求

2026-12-23 在本机跑，`FoodFixedUrlNativeIT` 用一次性 MySQL 库与真实库存服务。

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC2、AC6 | `NoIdPathAliasFilterTest#every_dining_path_has_a_fixed_post_address`、`#every_alias_lands_on_a_real_endpoint` | 通过，134 行全对上 |
| AC3 查询 | `FoodFixedUrlNativeIT#everyQueryAnswersTheSameOnBothAddresses`：每条查询新旧各请求一次，整份返回比对 | 通过，断言其中 22 条返回成功（不是拿报错比报错） |
| AC3 正式接口 | `FoodFixedUrlNativeIT#queriesWithTheirOwnPostAddressMatchTheOldOnes`：7 条查询 | 通过 |
| AC3 幂等 | `FoodFixedUrlNativeIT#oneKeyIsSharedByBothAddresses`：同一个键先新后旧，结果相同，只写一次 | 通过 |
| AC4 | `FoodFixedUrlNativeIT#everyAddressRejectsTheSameWay`、`#missingNumberIsRejected`：没登录、只有看单权限、别家门店、缺编号 | 通过 |
| AC5 | `NoIdPathAliasFilterTest#post_query_passes_lists_of_plain_values_on` | 通过；改之前这条失败 |
| 其他模块不受影响 | `NoIdPathAliasFlowTest` 6 条、`PocketRoutesAdmissionTest` | 通过 |

## §6 对账二 · 设计 → 实现

实际改动与 §2 一致。另外重新生成了 `60-API到数据库`、`API清单`，这两份此前已落后于代码，差异里有一部分不是这次造成的。
控制器没有改，网关接口清单与权限矩阵重跑后没有变化。

### 没做的

- 经营报表的 6 个地址要另开报表库，本机没跑通整条链；只用单元测试验了改写与列表条件。
- 没有删任何旧地址。对照表里 74 个标「建议删除」，要另行确认。
- 控制器注解里仍是旧地址，改成正式地址属于全量 TDD 的第三阶段。
