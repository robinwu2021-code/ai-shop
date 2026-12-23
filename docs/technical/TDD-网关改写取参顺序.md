# TDD-网关改写取参顺序

状态：已实现、待合入（2026-12-22，分支 `claude/frosty-colden-9be8eb`，未合入 v2、未部署）
关联：[零售-任务清单](零售-任务清单.md) T6.8 · [零售-接口库表代码评审](零售-接口库表代码评审.md) A9 · [TDD-接口路径不带参数-全量](TDD-接口路径不带参数-全量.md) · [TDD-pocket接口路径对齐](TDD-pocket接口路径对齐.md) AC2
创建：2026-12-22

网关把固定 URL 改写成现有端点时，要把参数里的编号拼进路径。现在同一个编号可以从查询串、表单、请求体三处取，先到先得，两处给了不同的值也不报错。本篇把它改成一个编号只认一处，两处对不上就拒绝。只改 `backend/shop-gateway` 里的改写过滤器，不改业务代码和注解。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 查询（GET）的编号只认查询串 | `NoIdPathAliasFilter` 取参，见 §2.1 |
| AC2 | 写操作（POST、PUT）的请求体是 JSON 对象时，编号只认请求体顶层字段 | 同上 |
| AC3 | 编号放错位置直接回 400，不退到请求头，也不悄悄忽略 | 同上 |
| AC4 | 同名参数在查询串和请求体顶层都有、值不同，回 400；查询串里同一个编号给了两个不同的值，回 400 | 同上，见 §2.2 |
| AC5 | 请求体放不下编号的写操作（数组、原始字节、表单、空请求体）照旧认查询串，表单再认表单栏位 | 过渡口径，见 §1.3、§2.1 |
| AC6 | 不变的照旧：编号拼进路径后从查询串和请求体里去掉；B 端 `storeNo`、`entityNo` 都没传时取请求头；不在映射表里的路径不经过改写 | 原有逻辑不动 |
| AC7 | 动手前先核三端有没有调用依赖现在的顺序 | §1.3 |

孤立项：没有。错误码沿用 `10400 BAD_REQUEST`（HTTP 400），不新造。

## §1 现状与影响面

### 1.1 现在的顺序

`NoIdPathAliasFilter#doFilterInternal` 对模板里的每个 `{名}` 依次取，取到就停：

1. 查询串（自己拆 `getQueryString()`）。
2. 表单参数（`getParameter`，表单类请求的栏位在这里）。
3. JSON 请求体的顶层字段。从这里取到才把字段从请求体删掉。
4. B 端的 `storeNo`、`entityNo`：请求头 `X-Store-No`、`X-Entity-No`。

这个顺序不分方法，GET 和 POST 一样。POST 改写成 GET 的 6 行还有一条：请求体里剩下的字段变成查询参数时，查询串里已有同名的，用查询串的。

### 1.2 会出什么问题

**同一个编号两处给不同的值，不报错。** 例：

```
POST /biz/store-order/invoice-data/update?storeOrderNo=OS1
{"storeOrderNo":"OS2","buyerTaxId":"12345678"}
```

现在的结果：改写成 `PUT /biz/store-orders/OS1/invoice-data`，请求体原样往下传，里面还是 `OS2`；网关留给范围判定的请求体字段表（`BODY_FIELDS`）里也是 `OS2`。路径用一个值，请求体带另一个值，后面每一层各取各的。

**写操作的编号放在查询串也能用**，和「写操作用 POST + 请求体」的规范不符。调用方写错了位置不会被发现。

**查询类 POST 的其他参数也一样。** `POST /biz/store-order/terminal-payment/get?refresh=false`，请求体里 `"refresh":true`，现在用查询串的 `false`，请求体那份丢掉。

### 1.3 有没有接口能被利用

评审 A9 留了一句「有没有具体接口能被利用，没有核」。这次核了，**没有找到能越权的接口**，但有没有问题取决于每个控制器自己核不核：

| 核了什么 | 结论 |
|---|---|
| 网关范围判定 `BizAccessDecider#scopeValue` | 先取路径变量。改写后的路径变量和控制器的 `@PathVariable` 是同一个值，不受影响 |
| 门店准入（路径门店核对）、`@PreAuthorize` | 看到的都是改写后的路径，与控制器一致 |
| 映射表第 5 列的 7 行（请求体也声明了同名字段，路径和请求体都会被控制器读到） | 储值发卡方充值 3 行、门店单独进件 1 行：控制器自己比对路径和请求体，不一致回 400（储值的品牌分支没有往下核）。准入策略 1 行：只用路径的值。方案购买确认收款、现金退款 2 行：请求体的类型里没有 `entityNo`，多带的字段被忽略 |
| 其余行（请求体不声明这个字段） | 请求体里多出来的同名字段被忽略，或被严格解析的端点拒绝。不会用到它 |

顺带看到一处同类问题，不在本篇范围，没有改：`BizAccessDecider#scopeValue` 取不在路径里的资源号时也是先查询参数、后请求体。控制器本身就是固定 URL 的接口不经过改写，这次的规则管不到。记在 §2.5。

### 1.4 三端调用方

核法：把映射表 935 行与三端的请求逐条对上，看每个调用把模板里的编号放在哪。Pocket 读的是 `/Users/workingowl/work/pocket` 主干 `b5c6dacd`（只读）。

| 端 | 请求总数 | 落在映射表的 | 结果 |
|---|---|---|---|
| Pocket | 449 处构造请求，其中 41 处路径不是字面量（走包装函数，逐个读了包装函数和调用处） | 129 处字面量调用 | GET 44 处编号都在查询串。写操作 85 处，84 处编号在 JSON 对象请求体，1 处在查询串；包装函数的调用处另有 1 处在查询串（下表） |
| 运营端 `ops-web` | 620 处，其中 20 处路径是模板字串（旧的带编号路径，不经过改写） | 209 处 | GET 编号都在查询串。写操作 3 处编号在查询串（下表），其余在请求体 |
| H5 `checkout-h5` | 6 个接口 | 0 | 调的是 `/checkout/v1`（near-pay）和 `/public/standee`，改写过滤器只挂在 `/biz`、`/ops`、`/mp`，不经过 |

没有调用把查询的编号放在请求体。没有调用在两处带同一个编号。Pocket 的 `POST /biz/merchant/payment/refresh` 在查询串和请求体各带一份 `storeNo`，值相同，而且 `storeNo` 不是这一行的路径编号，不受影响。

**写操作把编号放在查询串的 5 处**，都是请求体放不下编号：

| 端 | 调用 | 请求体 | 查询串里的编号 | 位置 |
|---|---|---|---|---|
| Pocket | `PUT /biz/inventory/count/lines` | JSON 数组（盘点行） | `countNo` | `StockDocumentsApi.kt:101` |
| Pocket | `POST /biz/store/mall/offline/order/evidence/content` | 图片原始字节 | `storeNo`、`orderNo` | `RemoteMallRepository.kt:132` |
| 运营端 | `POST /ops/category-spec` | JSON 数组（规格绑定） | `categoryNo` | `lib/api/https/product.ts:147` |
| 运营端 | `POST /ops/biz-mall/offline/order/evidence/content` | 图片原始字节 | `orderNo` | `lib/api/https/commerce.ts:102` |
| 运营端 | `POST /ops/merchant-plan-purchase/evidence/content` | 图片原始字节 | `entityNo`、`orderNo` | `lib/api/https/merchant.ts:27` |

Pocket 的两个表单上传（`/biz/entity/files`、`/biz/store/photos`）把编号放在表单栏位，这两个地址不在映射表里，不经过改写。映射表里的上传转发行（`/biz/pay/v2/…/files`）三端主干都没有在调。

**这 5 处如果按「写操作只认请求体」硬改，会全部回 400。** 把编号挪进请求体要改这 5 个端点的请求体结构（数组外面包一层对象、图片改成表单上传），那是改业务端点，不在网关。所以本次分两步：

- **这次做**：请求体是 JSON 对象的写操作只认请求体。请求体不是 JSON 对象的，请求体里没有顶层字段可放，仍认查询串。这种请求只有一处能放编号，不存在两处不一致。
- **之后做**（要业务端点和两端配合，见 §2.5）：这 5 个端点改成能在请求体里带编号，再把这条过渡口径去掉。

### 1.5 不受影响

不在映射表里的路径（过滤器原样放行）；控制器已经是固定 URL 的接口；H5；库表、权限码、i18n、配置项；映射表的内容与格式。`b-app`、`c-app` 不在三端之列，没有核。

## §2 方案

### 契约变更

- 端点：映射表里的 935 个固定 URL 取参规则收紧，见 §2.3 的对照。地址、方法、请求体和应答的结构不变。
- 错误码：不新增，沿用 `10400`。
- 库表、权限码、i18n、配置项：没有。

### 2.1 一个编号只认一处

按请求的样子定哪一处算数：

| 请求 | 编号认哪里 | 另一处也带了 |
|---|---|---|
| GET | 查询串 | 请求体顶层同名字段：值相同放行，值不同 400；只有请求体带，400 |
| 写操作，请求体是 JSON 对象 | 请求体顶层字段（取到后照旧从请求体删掉，第 5 列的字段保留） | 查询串同名参数：值相同放行，值不同 400；只有查询串带，400 |
| 写操作，请求体不是 JSON 对象（数组、原始字节、空）| 查询串 | 请求体里没有顶层字段，无从比较 |
| 写操作，表单（`multipart`、`x-www-form-urlencoded`）| 查询串；查询串没有再认表单栏位 | 查询串有时不读表单：读了会把上传的字节流消费掉，转发类端点要原样转 |

两处都没有时，B 端的 `storeNo`、`entityNo` 照旧取请求头。放错位置的请求不走这一步，直接 400：否则路径用请求头的门店，查询串里那个值还留在参数里，又是各取各的。

「查询串」指 URL 里 `?` 后面的部分。非表单请求的参数表只有查询串，过滤器两个都看，结果一样（测试桩常常只设参数不设查询串）。

### 2.2 同名不一致一律拒绝

改写的请求，下面两种回 400：

- 查询串和请求体顶层有同名参数，值不同。**不限于路径里的编号**，例如 §1.2 的 `refresh`。请求体的字段按文本比较，`{"page":1}` 与 `?page=1` 算相同；只比标量字段，对象和数组不比。
- 查询串里同一个路径编号出现多次，值不同。只管路径编号，别的参数重复出现可能是多值筛选。

查询类 POST 把请求体字段变成查询参数时，原来「查询串已有同名的用查询串的」那条不再需要：能走到这一步的，两处的值一定相同。

### 2.3 对外行为对照

| 请求 | 改前 | 改后 |
|---|---|---|
| GET，编号在查询串 | 改写 | 不变 |
| GET，编号只在 JSON 请求体 | 改写（用请求体的值） | 400 |
| 写操作，编号在 JSON 对象请求体 | 改写，编号从请求体删掉 | 不变 |
| 写操作，请求体是 JSON 对象，编号只在查询串 | 改写（用查询串的值） | 400 |
| 写操作，两处都带，值相同 | 改写，请求体里那份**留着**往下传 | 改写，请求体里那份照规矩删掉 |
| 写操作，两处都带，值不同 | 改写，用查询串的值，请求体里另一个值往下传 | 400 |
| 任意改写的请求，非编号参数两处同名、值不同 | 各层各取各的 | 400 |
| 查询串里同一个编号给了两个不同的值 | 用第一个 | 400 |
| 写操作，请求体是数组、原始字节、空，编号在查询串 | 改写 | 不变 |
| 写操作，表单，编号在查询串或表单栏位 | 改写 | 不变 |
| B 端两处都没带 `storeNo`、`entityNo` | 取请求头 | 不变 |
| 不在映射表里的路径 | 原样放行 | 不变 |

三端主干现有的调用没有落在「改后 400」的行里（§1.4）。

### 2.4 模块设计

| 动作 | 文件 | 改什么 |
|---|---|---|
| 改 | `backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/NoIdPathAliasFilter.java` | 取参按 §2.1；加 §2.2 的两条拒绝；类注释改成新口径 |
| 改 | `backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv` | 只改表头注释里「POST 取 JSON body（也认查询串）」一句，数据行不动 |
| 改 | `backend/shop-app/src/test/java/ai/neargo/shop/gateway/biz/NoIdPathAliasFilterTest.java` | 新增取参规则的用例，见 §5 |
| 改 | `docs/technical/TDD-pocket接口路径对齐.md` | AC2 那一行加一句指到本篇 |
| 改 | `docs/technical/零售-任务清单.md` | T6.8 行的状态 |

规则只写在过滤器一处。不加配置开关：规则放宽没有业务意义，出问题按 §2.6 回退。

### 2.5 之后要做的（不在本次）

| 事 | 谁配合 | 说明 |
|---|---|---|
| 5 个端点改成请求体能带编号，去掉 §2.1 第三行的过渡口径 | 库存、商城、商品、商户的业务端点 + Pocket + 运营端 | 数组体改成 `{"编号":…,"lines":[…]}` 这样的对象；图片上传改表单或在票据接口里绑定编号。改之前这 5 处不能动 |
| `BizAccessDecider#scopeValue` 取非路径资源号时先查询参数、后请求体 | 网关 | 同类问题。本身是固定 URL 的接口不经过改写，这次的规则管不到 |
| 表单上传的查询串与表单栏位同名不一致 | 网关 | 查询串有值时不读表单（读了会消费字节流），所以比不了。现在没有调用方这样用 |

### 2.6 回退

只有一个类的逻辑变了，回退就是还原 `NoIdPathAliasFilter.java` 这一个文件，没有数据和配置要跟着动。

## §5 对账三 · 实现 → 需求（测试）

用例都在 `NoIdPathAliasFilterTest`（`backend/shop-app/src/test/java/ai/neargo/shop/gateway/biz/`）。

| AC | 测试方法 | 核什么 |
|---|---|---|
| AC1、AC3 | `query_takes_the_number_only_from_the_query_string` | GET 编号在查询串改写；只在请求体 400；有请求头也不退过去；两处相同放行 |
| AC2、AC3 | `write_with_a_json_object_body_takes_the_number_only_from_the_body` | 写操作编号只在查询串 400；有请求头也不退过去；两处相同时认请求体、从请求体删掉、查询串里那份不往下传 |
| AC4 | `same_name_with_different_values_in_two_places_is_rejected` | §1.2 的原样请求 400；GET 两处不同 400；请求体保留的编号两处不同 400；非编号参数 `refresh` 两处不同 400、相同只留一份；查询串里同一个编号两个值 400 |
| AC5 | `write_whose_body_cannot_hold_the_number_still_takes_it_from_the_query_string` | 数组体、图片字节、空请求体认查询串；表单认表单栏位 |
| AC6 | `write_takes_number_from_body_and_removes_it`、`scope_numbers_fall_back_to_headers`、`number_in_path_is_not_listed_as_a_parameter_any_more`、`forwarded_query_drops_the_number_and_uploads_are_not_consumed`、`other_paths_and_methods_pass_through` | 原有用例不改，照旧通过；最后一个补了一段：不在表里的路径两处不一致也原样放行 |

**先失败。** 新用例写完、过滤器没改时跑：

```
[ERROR] Tests run: 20, Failures: 4, Errors: 0, Skipped: 0
  NoIdPathAliasFilterTest.query_takes_the_number_only_from_the_query_string:256 expected: <400> but was: <200>
  NoIdPathAliasFilterTest.same_name_with_different_values_in_two_places_is_rejected:298 expected: <400> but was: <200>
  NoIdPathAliasFilterTest.write_with_a_json_object_body_takes_the_number_only_from_the_body:274 expected: <400> but was: <200>
  NoIdPathAliasFilterTest.every_alias_lands_on_a_real_endpoint:393 expected: <[]> but was: <[POST /mp/x/food/return/cancel]>
```

前三条是这次要改的行为；第四条是 v2 上已有的红（餐饮的一行映射指到不存在的端点），与本次无关。AC5 的用例在改前就通过，它守的是「这次不能改坏的」。

**改后与基线逐条对比。** 同一条命令在改动前后各跑一次：

```
cd backend && mvn -o -q -pl shop-app -am test -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='NoIdPathAliasFilterTest,NoIdPathAliasFlowTest,BizNoIdPathAliasTest,RetailMethodPairsFlowTest,StoreScopedDailyRoutesFlowTest,ManagementScopedPermTest,PayBizPassThroughTest,PayOpsPassThroughTest,ArchitectureTest'
```

| | 用例数 | 通过 | 失败 | 跳过 |
|---|---|---|---|---|
| 基线（改动前） | 108 | 104 | 3 | 1 |
| 改后 | 112 | 108 | 3 | 1 |

逐条比对的差异只有新增的 4 条用例，都通过。失败的 3 条前后是同一批：`ArchitectureTest.implsMustLiveInDedicatedPackage`、`ArchitectureTest.serviceMustBeInterface`、`NoIdPathAliasFilterTest.every_alias_lands_on_a_real_endpoint`。

**没有验证的。** 没有起服务用真实容器发请求，取参规则只在过滤器单元测试和 MockMvc 流程测试里跑过。餐饮插件里的 `MpBusinessReturnApiTest` 有 1 处打到映射表（写操作、编号在请求体，属于行为不变的一类），没有跑。Pocket 与运营端是读代码核的，没有实机联调。

闸门：`check-generated-docs.mjs --check`（带 `POCKET_DIR`）、`check-url-naming.py --check`、`check-no-id-paths.py --check` 三道通过。

## §6 对账二 · 设计 → 实现

```
 .../shop/gateway/biz/NoIdPathAliasFilterTest.java  | 124 +++++++++++++-
 .../shop/gateway/biz/NoIdPathAliasFilter.java      |  88 +++++++---
 .../main/resources/gateway/biz-noid-aliases.tsv    |   2 +-
 docs/technical/README.md                           |   1 +
 docs/technical/TDD-pocket接口路径对齐.md              |   2 +-
 docs/technical/TDD-网关改写取参顺序.md                | 本篇
 docs/technical/零售-任务清单.md                       |   2 +-
```

与 §2.4 逐行对得上。多出的 `docs/technical/README.md` 是文档索引，由 `node scripts/gen-doc-index.mjs` 生成。没有动业务模块的代码和注解。

偏差说明：没有。任务清单里另有三处提到 T6.8 的汇总表（「等接口改造上线」两处、剩余任务总表一处）没有改，那几行别的会话也在动，留给合并时一起收。
