# TDD-接口路径不带参数（全量）

状态：第一、二阶段已实现（12-22 合入本地 v2，未部署；Pocket 在自己仓库的分支上，未合并）· 第三阶段待开工
关联：[09-API设计 §0.6](design/数据库设计/n_base/09-API设计.md) · [TDD-pocket接口路径对齐](TDD-pocket接口路径对齐.md)（第一期，本篇扩到全部端点）· [TDD-美业接口路径不放编号](TDD-美业接口路径不放编号.md) · [API 清单](API清单/README.md)
创建：2026-12-22

## 0. 规范（2026-12-22 用户定）

**URL 是固定的，路径里不出现任何参数。查询用 GET，参数放 `?` 后面；写操作用 POST，参数放 JSON body。**

| 场景 | 写法 | 例子 |
|---|---|---|
| 查一条、查列表 | `GET 固定 URL?参数` | `GET /biz/after-sale?afterSaleNo=AS1` |
| 新建、修改、动作 | `POST 固定 URL` + JSON body | `POST /biz/after-sale/approve` `{"afterSaleNo":"AS1", …}` |
| 原来的 `PUT /…/{编号}` | `POST …/update` | `POST /biz/x/food/menu/update` |
| 原来的 `DELETE /…/{编号}` | `POST …/delete` | `POST /biz/invoice-setup/store-item/delete` |
| 原来的 `/{编号}:动作` | 动作单独成段 | `POST /biz/x/food/batch/cancel` |
| 上传文件（multipart） | `POST 固定 URL?参数` + 文件 | `POST /biz/pay/v2/onboarding/files?onboardingNo=…` |

- 编号前的集合名改单数；参数名用全称（`onboardingNo`、`jobName`），不用 `no`、`id`、`code`、`name`。
- B 端 `storeNo`、`entityNo` 不传时取 `X-Store-No`、`X-Entity-No`；运营端、C 端必须传。
- 12-14 的「查询也一律 POST」作废。那一批已上线的 `POST …/get` 保留可用，新代码不再用这种写法。
- **不改的外部契约**：支付与物流回调、`/open`、`/pay-ops`、`/checkout/v1`、`/terminal`、`/device/print`、`/internal`、`/api/inventory`、短链 `/s/`、`/l/`。地址登记在第三方、印在纸上，或是服务之间已约定的契约。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 三端每个带路径参数的端点都有固定 URL，且互不撞名、不遮住现有端点 | 映射表 `biz-noid-aliases.tsv` 944 行 |
| AC2 | 运营端、C 端与 B 端走同一套改写 | `NoIdPathAliasFilter`，挂 `/biz`、`/ops`、`/mp` |
| AC3 | 新旧 URL 的认证、门店准入、权限码、业务结果相同 | 改写在安全链之前，后面看到的是现有端点 |
| AC4 | 参数从 body 取走后，其余内容不变：小数不丢尾零；现有请求体自己也声明的字段不删 | 过滤器；映射表第 5 列 |
| AC5 | 转发类端点不受影响：查询串不残留编号，上传流不被提前消费 | 过滤器 |
| AC6 | 旧 URL 照常可用，直到第三阶段收尾 | 控制器没有改 |
| AC7 | 运营端、Pocket 只调用固定 URL | 第二阶段 |
| AC8 | 控制器注解里也没有路径参数，映射表清空，闸门基线归零 | 第三阶段 |

## 1. 规模（2026-12-22，v2 合入最新代码后重新扫描）

全仓 2736 个端点，自家三端带路径参数的 985 个：118 个的固定 URL 此前已上线，867 个本次补上：851 个登记进映射表，餐饮 10 个写操作与运营端 1 个查询控制器里已有正式的固定 URL、直接用它，美业 C 端预约 5 个没有客户端在调，控制器直接改成了固定 URL，没有旧路径。

| 后端模块 | 映射行 | 控制器 |
|---|---:|---:|
| shop-gateway | 285 | 80 |
| shop-core | 246 | 65 |
| 餐饮 food-web | 140 | 44 |
| 渠道对接 commerce-web | 65 | 21 |
| 平台商城 commerce-starter | 60 | 8 |
| 打印 print-web | 44 | 11 |
| shop-merchant | 43 | 10 |
| 发票 invoice-domain | 38 | 11 |
| 库存 shop-inventory | 21 | 7 |
| 美业 beauty-web | 2 | 2 |

| 客户端 | 要切换的调用 | 说明 |
|---|---:|---|
| 运营端 ops-web | 234 | 其中 21 个的端点不在本仓库，见 O-3 |
| Pocket | 47 | 主要在餐饮 33 处 |
| H5 收银台 | 0 | 只调 `/checkout/v1`，外部契约 |

b-app、c-app 已不在用（前端只有 Pocket、H5、运营端），不切换。旧 URL 仍可用，它们不会因此坏掉。

## 2. 方案

分三个阶段，每个阶段单独可上线，随时能停。

```
第一阶段  网关一张表：固定 URL ──改写──▶ 现有端点        新旧都能用
第二阶段  运营端、Pocket 改调固定 URL                    旧 URL 逐步没有流量
第三阶段  控制器正式写固定 URL，旧 URL ──改写──▶ 新端点   最后删旧 URL
```

**为什么不直接改控制器**：门店准入（`ShopStoreMemberRoutes`、`CommerceRoutePolicy`）、权限动作表（`biz-p0-legacy.tsv` 与库里的 `V763`）、转发白名单都按路径匹配。同时改近千个端点和这些规则，漏一条就是 70006 或放行错误；而且餐饮、美业、零售的控制器正有别的会话在改。先用一张表让全部新 URL 可用，客户端不必等后端改完。

### 改写规则

映射表一行：`方法 新路径 现有端点模板 [现有方法] [body 里保留的字段]`。参数依次取查询串、表单、JSON body；取不到或形状不对回 400，不往下传。

第 5 列登记 7 条：现有请求体自己也声明了同名字段（如 `POST /ops/merchant-plan-purchase/confirm` 的 `entityNo`），取到后要留在 body 里。漏登记会把字段静默清空，`kept_fields_match_the_real_request_bodies` 用处理方法的真实签名逐行核对。

### 契约变更

- 端点：新增 856 个固定 URL（映射表 851、美业 5），逐条见映射表与 [API 清单](API清单/README.md)。旧 URL 不变。
- 库表、权限码、i18n、配置：第一、二阶段没有。第三阶段要把 `V763` 登记的路径换成新路径（数据迁移，不改表结构）。

## 3. 任务清单

| # | 任务 | 依赖 | 状态 |
|---|---|---|---|
| **第一阶段 · 底座** | | | |
| A-1 | 过滤器支持三端、`PUT`/`DELETE` 改 `POST`、保留字段、小数原样 | — | 完成 |
| A-2 | 生成 851 行映射，含糊参数名改全称 | A-1 | 完成 |
| A-3 | 转发类端点：查询串去编号，上传流不提前消费 | A-1 | 完成 |
| A-4 | 规范、闸门提示、接口清单生成器改口径 | A-2 | 完成 |
| **第二阶段 · 客户端**（两路并行） | | | |
| B-1 | 运营端 212 处改调固定 URL，类型检查与单测 | A-2 | 完成 |
| B-2 | Pocket 80 处改调固定 URL，单测 | A-2 | 完成 |
| B-3 | 后端先上 .81，再发运营端与 Pocket | A、B-1、B-2 合入 | 待办 |
| **第三阶段 · 控制器**（按模块并行） | | | |
| C-1 | 底座：旧 URL → 新 URL 的反向改写；body 取参的公用写法；准入规则新旧等价的测试 | A | 待办 |
| C-2 | shop-gateway（285） | C-1 | 待办 |
| C-3 | shop-core（246） | C-1 | 待办 |
| C-4 | 餐饮（140） | C-1，且餐饮会话收工 | 待办 |
| C-4a | 三个旧 GET 固定 URL（`/biz/x/food/check`、`/store/checks`、`/store/tables`）别名到旧端点：旧端点会把结帐中写成未结、且不含先付单。Pocket 已不用；改控制器时直接换成新口径或删掉，别照搬 | C-4 | 待办 |
| C-5 | 渠道对接、平台商城（125） | C-1 | 待办 |
| C-6 | 打印、发票、库存（103） | C-1 | 待办 |
| C-7 | shop-merchant、美业（45） | C-1，且美业会话合入 | 待办 |
| C-8 | 权限动作表与 `V763` 数据换新路径 | C-2、C-3 | 待办 |
| C-9 | 看旧 URL 的访问日志，没有流量后删反向改写，闸门基线归零 | B-3、C-2～C-8 | 待办 |
| **其他** | | | |
| O-1 | 固定 URL 但仍用 `PUT`/`DELETE` 的端点改 `POST` | C-1 | 待办 |
| O-2 | 已上线的 `POST …/get` 查询改回 `GET ?`，等 Pocket 切换后删 | B-2 | 待办 |
| O-3 | 运营端调的 20 个路径在本仓库没有端点：16 个（应付、进项发票、结算批次、打款、费率通道、对账差异、积分流水、退款分账回退）随内嵌支付域在 `778f7bc4a` 移除，4 个（会员卡 3、门店模板 1）从来没有后端。先定：由支付服务承接，还是下线页面 | — | 待确认 |

## 4. 执行方案

1. 第一阶段串行做完、提交到 `feat/url-no-path-params`，它是后面所有分支的起点。
2. 第二阶段两路并行，各自独立工作树：运营端在本仓库，Pocket 在自己的仓库，互不碰文件。
3. **上线顺序不能反**：后端先上，客户端后发。旧后端不认识固定 URL，先发客户端会 404。
4. 第三阶段在第一、二阶段合入 v2 之后开工，C-2～C-7 按模块并行，一个控制器同一时间只有一个会话在改。每个模块做完：删掉自己的映射行、旧 URL 移到反向表、跑模块测试与准入等价测试。
5. 回退：第一阶段回退等于删掉新增行；第二阶段回退客户端版本即可，旧 URL 一直在。

## 5. 测试

| AC | 测试 |
|---|---|
| AC1 | `NoIdPathAliasFilterTest#every_alias_lands_on_a_real_endpoint`、`#shipped_table_loads_and_rejects_duplicates` |
| AC2 | `#ops_and_mp_paths_are_rewritten_too_but_scope_headers_are_biz_only`、`#delete_becomes_post_and_verb_suffix_is_supported` |
| AC3 | `NoIdPathAliasFlowTest#new_paths_behave_like_old_ones_on_a_new_model_store` |
| AC4 | `#fields_the_existing_body_declares_are_kept`、`#numbers_survive_the_body_rewrite`、`NoIdPathAliasFlowTest#kept_fields_match_the_real_request_bodies` |
| AC5 | `#forwarded_query_drops_the_number_and_uploads_are_not_consumed` |
| AC7 | 运营端、Pocket 的单测 |

## 6. 实现记录

2026-12-22，第一、二阶段完成，未部署，也没有连真实后端联调。

| 范围 | 分支 | 验证 |
|---|---|---|
| 后端、运营端 | 本仓库 `feat/url-no-path-params` | 别名测试 22 条全过；每一行映射新旧 URL 各请求一次，结果相同；运营端 1503 条单测与类型检查通过；212 处调用逐条对上映射表 |
| Pocket | pocket 仓库 `url-no-path-params` | 14 个模块 1378 条单测通过，release 编译通过；373 个接口除 `/terminal/pay/v1` 的 10 个外部契约外都能在后端找到 |

与方案不同的地方：

- **已有正式固定 URL 的不另造。** 初版映射表给 11 个端点多造了 `/update`、`/detail`（如已有 `cart/archive` 又造了 `cart/archive/update`），已删，客户端直接调控制器里的那一个。生成器学会了配对 `xxxByPath` 与 `xxxByBody`。
- **对账脚本要认识固定 URL。** 控制器在第三阶段之前仍是旧路径，`scripts/lib/noid-paths.mjs` 按映射表把客户端的固定 URL 换回现有端点再比；表里没有的照旧判成缺口。第三阶段做完后删掉它。
- **Pocket 离线队列不用迁移。** 队列里存的是单据内容与防重键，不存 URL，升级前排队的任务直接走新 URL。
- **编号只接受 64 位以内的 `[A-Za-z0-9_.:-]`。** 查过全部旧端点，没有一个声明过更长的编号。

仍带变量、有意保留的：

- Pocket 的 `/biz/store/snapshots/{种类}`：四种固定资源，不是编号。
- 运营端的支付中心（`/pay-ops/v2`）与审批（`/ops/opskit/v1`）：分别是 near-pay 与 OpsKit 的外部契约，本仓库只透传。

## 附 · 零售商户端的 O-1、O-2 落地（2026-12-22）

零售商户端 38 个接口的合规写法（PUT、DELETE、PATCH 的 POST 写法，POST 查询的 GET 写法，活动新模型的独立地址）见 [TDD-零售接口方法合规](TDD-零售接口方法合规.md)。旧写法保留，客户端切换后再删。
