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
- **餐饮除外**：餐饮商家端的查询也用 POST，参数放 body（用户另定）。地址以[餐饮-接口网址对照](餐饮-接口网址对照.md)为准，见 [TDD-餐饮接口网址收口](TDD-餐饮接口网址收口.md)。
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

## 附二 · URL 命名四条规则（2026-12-22 用户定）

§0 定了「路径不带参数、查询 GET、写操作 POST」，这里定地址怎么起名。与 [java.md §4.1](../../.claude/skills/ai-shop-dev-standards/references/java.md) 同文。零售商户端每个接口按这四条算出的目标地址见 [零售接口改名对照](零售-接口改名对照.md)；现有控制器的路径这次不改，第三阶段照那张表改。

<!-- url-naming:begin 这一段在 java.md §4.1 与「TDD-接口路径不带参数-全量」附二 两处同文，闸门逐字比对；改一处必须同时改另一处 -->

**形状**：`/<端>/<资源>[/<子资源>]/<动作或视图>`。前提不变：URL 固定、路径不带参数，查询用 GET + 查询串，写操作用 POST + JSON 请求体。下面四条都是规则，新写的接口必须满足；每一条都能从「方法 + 地址」直接判，闸门 `scripts/check-url-naming.py` 逐条判，词表与名单只在 `scripts/url_naming.py` 一处。

| 规则 | 判定标准 | 对 | 错 |
|---|---|---|---|
| ① 一个资源只用一个前缀，段名一律单数 | 端前缀之后的每一段都是单数；连字符词组只看最后一个词 | `GET /biz/store-order/list` | `GET /biz/store-orders`；已有 `/biz/store` 又开 `/biz/stores` |
| ② 动作词一套 | 路径至少三段。POST 的最后一段是动作词；GET 的最后一段是 `list`、`get`，或只有一份的视图名；同义词不准用 | `POST /biz/coupon/cancel`、`GET /biz/coupon/get` | `POST /biz/coupon`、`POST /biz/coupon/void`、`GET /biz/coupon/detail` |
| ③ 大前缀按业务拆开 | `/biz/store`、`/biz/brand`、`/biz/chain`、`/biz/entity` 下只放它自己的东西；`/biz/payment`、`/biz/management` 不准再加 | `POST /biz/member/create`、`GET /biz/pay-link/list` | `POST /biz/store/member/create`、`GET /biz/payment/link/list` |
| ④ 路径最多 5 段 | 按 `/` 数，端前缀算一段，动作词算一段 | `POST /biz/auth/pos-pin-recovery/verify`（4 段） | `POST /biz/auth/pos-pin/recovery/challenge/verify`（6 段） |

**① 资源名怎么定单数**

- 用功能清单里的业务名词，小写加连字符，最多三个词：`store-order`、`pay-link`、`mall-offline-order`。
- 每一段取单数，集合也是：列表写 `/biz/coupon/list`，不写 `/biz/coupons`。连字符词组只看最后一个词：`store-orders` 改成 `store-order`；`sales-catalog` 的 `sales` 不在最后，不动。
- 本身以 s 结尾或不可数的词不算复数：`goods`、`sms`、`logistics`、`stats`、`hours`、`sales`、`pos`、`status`、`address`、`access`。名单是 `INVARIANT`，新词被误判成复数时加进去。
- 一个资源只有一个名字。单复数并存的（`/biz/store` 与 `/biz/stores`）收成单数那一个；同一个东西不起第二个名字（有了 `/biz/member` 就不再开 `/biz/customer`）。
- 新旧两套模型并存时，新模型另起一个名字，它的全部动作都在这一个前缀下（`/biz/unified-activity/list`、`/get`、`/update`、`/status/update`、`/publish`），不借旧前缀，不靠查询串分流。
- 同一种东西在两个作用域各有一套时，名字带作用域：`store-activity` 与 `brand-activity`。只有一套时不带。

**② 六个标准动作词**

| 做什么 | 词 | 方法 | 例子 |
|---|---|---|---|
| 列表 | `list` | GET | `GET /biz/coupon/list?status=…` |
| 详情（按编号查一条） | `get` | GET | `GET /biz/coupon/get?couponNo=…` |
| 新建 | `create` | POST | `POST /biz/coupon/create` |
| 修改（含保存、设置；原来的 PUT、PATCH） | `update` | POST | `POST /biz/coupon/update` |
| 删除（原来的 DELETE） | `delete` | POST | `POST /biz/coupon/delete` |
| 作废（单据、申请不再有效，记录留着） | `cancel` | POST | `POST /biz/coupon/cancel` |

- 只有一份的东西（设置、概况、看板）查的时候不加 `get`：`GET /biz/store/setting`；改它是 `POST /biz/store/setting/update`。
- 同义词一律换成标准词。封闭名单（`SYNONYMS`），列在里面的词不准出现在最后一段：

| 标准写法 | 不准用的同义词 |
|---|---|
| `cancel` | `void`、`cancellation`、`invalidate`、`abort` |
| `delete` | `remove`、`del`、`destroy`、`erase` |
| `update` | `save`、`edit`、`modify`、`set`、`change`、`patch`、`put` |
| `get` | `detail`、`details`、`info`、`show`、`view`、`fetch` |
| `list` | `search`、`query`、`page`、`all`、`find` |
| `status/update` | `toggle`、`enable`、`disable`、`enabled`、`disabled`、`active`、`deactivate` |

**② 动作词表之外的动作**

| 情况 | 怎么写 | 例子 |
|---|---|---|
| 有自己业务含义的动作：`approve`、`reject`、`submit`、`publish`、`confirm`、`withdraw`、`refund`、`issue`、`verify`、`preview`、`transfer`（换桌、换台）、`split`（一道菜按份拆给别桌）、`fire`（叫起，让厨房开始做这一轮）等 | 登记在业务动词表 `VERBS` 里的直接用。动词原形，一个动作一个词 | `POST /biz/after-sale/approve` |
| `close` | 保留，与 `open` 成对（开关时段、关班）。不拿它表示作废或删除 | `POST /biz/appointment-slot/close` |
| `revoke` | 保留：收回已经发出去的授权、凭证、邀请。作废单据仍是 `cancel` | `POST /biz/space/grant/revoke` |
| `toggle`、`enable`、`disable` | 不用。启停是改状态，写 `…/status/update`，目标状态放请求体 | `POST /biz/pay-qr-code/status/update` |
| `status` | 是子资源，不是动作。查是 `GET …/status`，改是 `POST …/status/update` | `GET /biz/store/status` |
| 名词化的动作：`rejections`、`issuances`、`submissions`、`decisions` | 换回动词 | `POST /biz/period/decide` |
| 批量 | 动作词前加一段 `batch` | `POST /biz/member/batch/tag` |
| 有则改、无则建的保存 | `update` | `POST /biz/notify/setting/update` |
| 试算、预览、校验（不落库） | `preview`、`quote`、`check`、`verify`，方法仍是 POST | `POST /biz/store-order/refund/preview` |

新动作不在 `VERBS` 里时：先看六个标准词或表里已有的词能不能用；确实是新含义，在 `VERBS` 加一个词（动词原形），与用它的接口同一个提交。

**③ 前缀怎么拆，新前缀叫什么**

- 门店号、品牌号、连锁号、主体号是作用域。B 端从 `X-Store-No`、`X-Entity-No` 这类请求头或请求体取，不当路径层级。
- `/biz/store`、`/biz/brand`、`/biz/chain`、`/biz/entity` 下面只放它自己的东西（资料、设置、状态、订阅、准入）。允许的下一段登记在 `SCOPE_PREFIXES`，别的业务挂到自己的前缀。
- `/biz/payment`、`/biz/management` 整个退役，不准再加任何东西。
- 新前缀叫 `/biz/<业务名词>`，按功能清单的功能模块取名：
  - 已有同业务前缀的并进去：库存同步 `/biz/inventory/stock-sync`，班次现金 `/biz/shift/cash`，登录名册 `/biz/staff/roster`。
  - 没有的平铺在 `/biz` 下：`/biz/member`、`/biz/offline-sale`、`/biz/snapshot`。
  - 从 `/biz/payment` 拆出来的以 `pay-` 开头：`pay-order`、`pay-link`、`pay-refund`、`pay-qr-code`、`pay-setting`。
  - 向平台采购的以 `mall-` 开头：`mall-order`、`mall-offline-order`、`mall-quote`。
  - 一个前缀下混了给不同角色用的功能模块时再分：门店日常储值 `/biz/stored-value`，品牌与管理空间的治理 `/biz/stored-value-governance`。
- 零售的完整拆分表在 `docs/technical/零售-接口改名对照.md` §3。

**④ 5 段怎么数**

- 按 `/` 切。端前缀（`biz`、`mp`、`ops`）算一段，动作词算一段，查询串不算。`/biz/store-order/refund/create` 是 4 段。
- 行业前缀 `x/<行业>` 两段合算一段：`/biz/x/food/menu/item/update` 是 5 段。
- 版本段（`v2`）不算：`/biz/pay/v2/onboarding/draft/submit` 是 5 段。
- 超了就把相邻的资源段用连字符并成一段：`pos-pin/recovery/challenge` 并成 `pos-pin-recovery`，`fee-scope/adjustment` 并成 `fee-scope-adjustment`。动作词不丢，层级不搬进查询串。

**规则冲突时先保哪条**（上面的赢）

1. 外部契约不改，四条都不管它。
2. 不撞名：两个不同的接口不落到同一个「方法 + 地址」。
3. ④ 最多 5 段。
4. ① 单数、一个前缀。
5. ② 动作词。
6. ③ 前缀按业务。

④、①、② 实际上都要同时满足，让步的总是资源层级的切法；③ 排最后，业务挂哪个前缀可以为前面几条让路。常见的三种冲突：

| 冲突 | 解法 |
|---|---|
| 加动作词或拆前缀后超过 5 段（②、③ 对 ④） | 并资源段，不丢动作词：`/biz/auth/pos-pin/recovery/challenge/verify` 写成 `/biz/auth/pos-pin-recovery/verify` |
| 取单数后两个接口同名（① 对不撞名）：`GET /biz/coupons` 与 `GET /biz/coupon` | 用动作词分开：`/biz/coupon/list` 与 `/biz/coupon/get`。还撞就给其中一个资源名加限定词 |
| 拆前缀后和已有资源同名（③ 对 ①） | 是同一个东西就并成一个前缀；不是，带作用域或业务限定词另起名（`store-activity`） |

**管哪些地址**

- 自家前缀 `/biz`、`/mp`、`/ops`、`/common`、`/public` 下不带 `{…}` 的地址，加映射表 `biz-noid-aliases.tsv` 给出的固定 URL。
- 外部契约四条都不管：回调与 webhook、`/open`、`/pay-ops`、`/internal`、`/terminal`、`/device`、`/api`、`/checkout/v1`、`/ops/opskit`、`/public/standee`、短链。名单是 `EXTERNAL`。
- 现有的违反登记在 `known-url-naming.txt`，四条规则各管各的，只准变短。第三阶段改控制器路径时照对照清单改，改一条用 `--shrink` 删一行。
- 运营端 `/ops` 现在整体是复数写法（2026-08-28 的约定）。要不要按 ① 改单数待用户定；定之前闸门只拦新增。
- 闸门从地址上看不出来的一条：按编号查详情要以 `get` 结尾（`GET /biz/print/job?jobNo=…` 应写成 `/biz/print/job/get`）。这一条靠评审和对照清单。

```bash
python3 scripts/check-url-naming.py --check                             # pre-push 跑的就是它
python3 scripts/check-url-naming.py --explain 'POST /biz/stores/toggle' # 一个地址违反哪几条、该怎么写
```

<!-- url-naming:end -->
