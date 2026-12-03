# TDD pocket 接口权限与作用域收口（P1）

状态：**已实现**（2026-12-02）
来源：[pocket接口链路与review](pocket接口链路与review.md) B 组 F9 / F10 / F11、C 组 F22 / F23
关联：[TDD-pocket接口路径对齐](TDD-pocket接口路径对齐.md)、[TDD-库存过账并发与线下销售防重](TDD-库存过账并发与线下销售防重.md)

---

## 0. 需求 → 设计

review 发现 pocket 在调的接口里有五处权限或作用域与同模块的邻居不一致。用户 2026-12-02 定：按推荐执行。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 会员详情、标签改名/停用、标签合并的门店范围与「会员列表不带门店」一致：新模型门店里，只要有一家门店没有 `biz:customer`，就回 10403 | `BizMemberController` 调 `queryScope.require(null)` |
| AC2 | 人群详情、删除人群按**该人群的门店范围**判：门店人群要求那家店有 `biz:customer`，主体人群与不带门店的列表同口径 | 同上，先查人群的 `scopeStoreNo` 再 `queryScope.require(scope)` |
| AC3 | 商品课税别**写**（`PUT …/pricing-policy`）改用 `biz:pricing:tax:update`，与商家税配置同码 | `BizGoodsPricingPolicyController` |
| AC4 | 商品课税别**读**（`GET …/pricing-policy`）保持 `biz:stock` | 不改，理由见 §1.2 |
| AC5 | 消息中心五个端点显式声明「商家账号登录即可」（`@perm.merchantAccount()`），行为不变 | `BizMessageController` |
| AC6 | 收款单查询、收银 PIN 找回的权限码不改，把理由写进文档 | 本文 §1.4 |

契约变化：
- `PUT /biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy` 的权限码从 `biz:stock` 换成 `biz:pricing:tax:update`。
  实际放行的人不变：方法里本来就只放主体属主（`GoodsPricingPolicyAccessPolicy.context(true)`），属主持有 `*`，
  而自定义角色勾不到这个码（`BizPerms.assignableCodes()` 排除）。
- 会员详情等五个端点：新模型主体里只管部分门店的员工从「能看、能改」变为 10403。纯旧模型主体不受影响，
  因为 `memberQueryTargets` 只返回新模型门店。

## 1. 方案

### 1.1 会员与人群：复用列表那道作用域检查

`GET /biz/members` 不带门店时调 `queryScope.require(null)`：调用人在主体下**每一家**新模型门店都要有访问权，
且在那家店持有 `biz:customer`。详情返回的是会员在各店的往来，标签和人群也都是主体级对象，口径应当相同。
目前这几处只检查当前门店的 `biz:customer`，只管一家店的员工就能看到全主体的会员往来，还能改或合并主体标签。

人群带门店范围（`scopeStoreNo`，创建时已按它调 `require`），所以详情和删除按人群自己的范围判，
不一刀切成主体级：店长自己建的门店人群仍然能看、能删。查不到的人群按主体级判（`require(null)`），
再交给原逻辑处理。

### 1.2 课税别读为什么不换码

预置角色里店长、店员持有 `biz:stock`，**没有** `biz:pricing:tax:read`（`BizPerms.ROLE_PERMS`）。
pocket 商品页用店员身份读课税别来显示（`RemoteGoods.taxClass`）。把读换成税配置码，店长和店员会 403，
商品页的课税别就不显示了。课税别是商品资料的一部分，「看商品」就该能看到，所以保持 `biz:stock`。
写本来就只给属主，换码只是让注解与真实规则一致。

### 1.3 消息中心

五个端点按当前登录人的 `receiverNo` 隔离，[BizEndpointPermTest](../../backend/shop-app/src/test/java/ai/neargo/shop/arch/BizEndpointPermTest.java)
把它们列在 PUBLIC（登录即可），理由是收到「新订单」通知的店员也要能打开消息。加 `@perm.merchantAccount()`
只把「登录即可」写到代码里：所有 B 端会话都是 MERCHANT 域，放行的人不变。端点仍留在 PUBLIC 表里。

### 1.4 不改的两处

| 端点 | 现有权限 | 不改的理由 |
|---|---|---|
| 收款单「立即查询结果」（`POST /biz/payment/orders/{payOrderNo}/query`，C 组 F22） | `PAY_ORDER_VIEW` | 向渠道查单并补账，只把渠道已发生的结果记进来，不发起、不退回任何钱；门店范围已按当前门店核对。店员（预置有 `PAY_ORDER_VIEW`、没有 `PAY_COLLECT`）收完款要靠它确认待确认的单，换成 `PAY_COLLECT` 会让店员卡在「待确认」 |
| 收银 PIN 找回（`/biz/auth/pos-pin/recovery/**`，C 组 F23） | `biz:order:view` | 找回的是**本人**的 PIN，挑战与重置都绑定当前登录人和令牌；能登录收银的人都持有 `biz:order:view`，换成管理码会让店员忘了 PIN 只能等店长。review 提的 `challengeId` 进访问日志，已在路径对齐里改为放 body |

## 2. 模块设计与计划

| 文件 | 改动 |
|---|---|
| `shop-gateway/.../portal/biz/BizMemberController.java` | 详情、标签改名/停用、标签合并调 `queryScope.require(null)`；人群详情、删除按人群范围调 `require` |
| `shop-core/.../product/api/biz/BizGoodsPricingPolicyController.java` | PUT 改用 `PRICING_TAX_UPDATE` |
| `shop-core/.../message/api/biz/BizMessageController.java` | 五个端点加 `@PreAuthorize("@perm.merchantAccount()")` |
| `shop-app/src/test/.../arch/BizEndpointPermTest.java` | 课税别一行改码并注明 GET 仍是 `biz:stock`；消息中心注释补一句 |
| `shop-app/src/test/.../commercebridge/CommerceMerchantScopeFlowTest.java` | 新增：只管一家店的员工被拒，门店人群仍可看 |
| `shop-core/src/test/.../product/GoodsPricingPolicyApiTest.java` | 写用 `PRICING_TAX_UPDATE`，只有 `biz:stock` 的人写被拒 |
| `docs/technical/pocket接口链路与review.md` | F9 / F10 / F11 标已修，F22 / F23 标保持 |

计划：① 先写测试（作用域被拒、写换码）→ ② 改控制器 → ③ 跑 `CommerceMerchantScopeFlowTest`、`GoodsPricingPolicyApiTest`、
`BizEndpointPermTest`、`EndpointSnapshotTest`、`NoIdPathAliasFlowTest` → ④ 更新 review 文档 → ⑤ 提交，告诉 pocket。

## 5. 实现 → 需求

| AC | 测试 |
|---|---|
| AC1、AC2 | `CommerceMerchantScopeFlowTest#memberDetailTagsAndEntitySegmentsNeedEveryNewStore` |
| AC3、AC4 | `GoodsPricingPolicyApiTest`（写要 `PRICING_TAX_UPDATE`，读仍是 `STOCK`） |
| AC5 | `BizEndpointPermTest`（消息端点仍在 PUBLIC，扫描能看到注解） |
| AC6 | 无代码改动 |

结果：见 §6。

## 6. 实现记录

测试（本机 MySQL，2026-12-02；`CommerceMerchantScopeFlowTest` 需 `COMMERCE_MYSQL_*` 指向测试库 3499）：

| 用例 | 结果 |
|---|---|
| `CommerceMerchantScopeFlowTest`（含新用例） | 10/10 |
| `GoodsPricingPolicyApiTest`（先红：非属主只有 `biz:stock` 写时原来落到方法内 403，现在注解先拒） | 4/4 |
| `BizEndpointPermTest`、`EndpointSnapshotTest`、`NoIdPathAliasFlowTest` | 12/12、1/1、3/3 |
| `BizMemberSessionFlowTest`、`StoreScopedDailyRoutesFlowTest` | 5/5、29/29 |

`PaymentCollectionHttpMysqlTest` 的消息用例受环境开关限制在本机跳过（9 条 skipped），消息端点只由 `BizEndpointPermTest` 覆盖。

偏差：

| 设计 | 实际 | 为什么 |
|---|---|---|
| 推荐读写都换税配置码 | 只换写，读保持 `biz:stock` | 预置店长 / 店员没有 `biz:pricing:tax:read`，pocket 商品页读课税别会 403（§1.2） |
| 人群一律按主体级判 | 按人群自己的门店范围判 | 店长建的门店人群创建时已按门店判过，一刀切成主体级会让他删不掉自己的人群 |

新用例打出一个实现缺陷：主体人群的 `scopeStoreNo` 是 null，先 `map` 再 `findFirst` 会抛 NPE（10500），改为先 `findFirst` 再 `map`。

留待：`PUT /biz/members/{memberNo}`（改会员资料）、`POST /biz/member-segments` 覆盖已有人群时没核对原人群的门店范围，
与本期同类，影响只管部分门店的员工改主体级对象，另排。

## 7. 补充：待补证照主体的课税别（2026-12-03）

81 实测：1121 的主体是 `PENDING_LICENSE`，`GET/PUT …/pricing-policy` 都回 10403。原因是
`GoodsPricingPolicyAccessPolicy` 用顾客侧门店目录 `StoreDirectoryPort.cards` 核对门店归属，而它只收 ACTIVE 主体。
用户 2026-12-03 定：**允许店主设定**。

| AC | 内容 | 落点 |
|---|---|---|
| AC7 | 门店归属改按「门店属于哪个主体」核对（`MerchantQueryPort.entityOfStores`），不看主体生命周期；待补证照主体的店主能写、有 `biz:stock` 的员工能读。门店不在归属表里、或属于别的主体，仍 10403 | `GoodsPricingPolicyAccessPolicy` |

契约变化：只放宽归属核对。写仍只给属主（`owner()` + `biz:pricing:tax:update`），读仍是 `biz:stock`，权限码不变。

测试：`GoodsPricingPolicyApiTest#ownershipIgnoresEntityLifecycleButUnknownStoreIsRejected`，连同原 4 条共 5/5（2026-12-03）。
