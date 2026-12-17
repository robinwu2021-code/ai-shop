# API 清单（三端 · 供审核）

> 2026-08-06 由 `npm run gen:api-index` 生成，**请勿手改**。
> 三个来源合成：契约（前端生成的 OpenAPI，形状真源）× 后端实现扫描 × 前端调用扫描。
> 完整入参/出参 schema 见三份 OpenAPI；这里是给人审的总表。

图例：**后端** ✅ 已实现 / ⬜ 未实现 ｜ **前端** ✅ 在调 / ⬜ 未接

对照：[响应格式规范](响应格式规范.md) ｜ [三端与后端对照](三端与后端对照.md) ｜ [后端验收清单](后端验收清单.md) ｜ [项目词典](../requirements/项目词典.md)

**合计 1292 个接口**：后端已实现 941（73%）· 前端在调 1105

---

## C 端 `/mp/**` · c-app（消费者）

共 **136** 个接口 ｜ 后端已实现 **131**（96%）｜ 前端在调 **136**

### after-sale（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/after-sale` | 我的售后单 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/after-sale/{afterSaleNo}/cancel` | 撤销售后申请 | — | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/mp/after-sale/{afterSaleNo}/escalate` | 上升平台裁决 | — | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/mp/after-sale/{afterSaleNo}/ship` | 填退货运单号 | — | `AfterSale` | 🔒 | ✅ | ✅ |
| GET | `/mp/after-sale/reasons` | 售后原因清单 | — | `数组` | — | ✅ | ✅ |

### card（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/card/mine` | 我的卡包 | — | `数组` | 🔒 | ⬜ | ✅ |

### cart（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/cart` | 购物车 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/cart/add` | 加入购物车 | `CartAddReq` | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/cart/remove` | 移除商品 | `CartRemoveReq` | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/cart/update` | 修改数量 | `CartUpdateReq` | `数组` | 🔒 | ✅ | ✅ |

### community（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/community` | 全部已开通社区（附近为空时的出路） | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/community/{communityNo}` | 按号取一个社区 | — | `Community` | — | ✅ | ✅ |
| GET | `/mp/community/nearby` | 附近社区与自提点 | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/community/regions` | 有已开通社区的区域清单 | — | `数组` | — | ✅ | ✅ |

### config（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/config/bootstrap` | 冷启动配置 | — | `BootstrapConfig` | — | ✅ | ✅ |

### coupon（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/coupon` | 优惠券列表 | — | `数组` | — | ✅ | ✅ |
| POST | `/mp/coupon/{couponNo}/receive` | 领取优惠券 | — | `Coupon` | 🔒 | ✅ | ✅ |
| POST | `/mp/coupon/best` | 最优券试算（含不可用原因） | — | `CouponBestResult` | 🔒 | ✅ | ✅ |
| GET | `/mp/coupon/mine` | 我领到的券 | — | `数组` | 🔒 | ✅ | ✅ |

### entitlement-service-orders（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/entitlement-service-orders` | My pending service confirmations | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/mp/entitlement-service-orders/{orderNo}` | My service confirmation | — | `StoredValueService` | 🔒 | ⬜ | ✅ |

### favorite（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/favorite/goods` | 我的收藏 · 商品 | — | `object` | 🔒 | ✅ | ✅ |
| POST | `/mp/favorite/goods/{goodsNo}` | 收藏 / 取消收藏商品 | — | `object` | 🔒 | ✅ | ✅ |
| GET | `/mp/favorite/store` | 我的收藏 · 店铺 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/favorite/store/{merchantNo}` | 收藏 / 取消收藏店铺 | — | `object` | 🔒 | ✅ | ✅ |

### fission（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/fission` | 邀请有礼 | — | `MyFission` | 🔒 | ✅ | ✅ |

### goods（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/goods` | 商品列表 | — | `object` | — | ✅ | ✅ |
| GET | `/mp/goods/{goodsNo}` | 商品详情（可带 communityNo 与 latE6/lngE6 判送达） | — | `Goods` | — | ✅ | ✅ |
| GET | `/mp/goods/{goodsNo}/batch` | 商品的社区集单信息（截单、提货、已订份数） | — | `GoodsBatch` | — | ✅ | ✅ |
| GET | `/mp/goods/{goodsNo}/group` | 商品的拼团信息（开团价、正在拼的团） | — | `GoodsGroup` | — | ✅ | ✅ |
| GET | `/mp/goods/{goodsNo}/question` | 商品问答 | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/goods/promoted` | 推荐商品（运营位） | — | `数组` | — | ✅ | ✅ |

### group-buy（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/group-buy` | 商家团列表 | — | `数组` | — | ✅ | ✅ |
| POST | `/mp/group-buy` | 发起商家团 | `CreateGroupBuyReq` | `GroupBuy` | 🔒 | ✅ | ✅ |
| GET | `/mp/group-buy/{groupNo}` | 商家团详情 | — | `GroupBuy` | — | ✅ | ✅ |
| GET | `/mp/group-buy/{groupNo}/orders` | 本团待取订单 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/group-buy/{groupNo}/receive` | 批次签收 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/group-buy/{groupNo}/verify` | 发起人核销 | — | `Order` | 🔒 | ✅ | ✅ |
| GET | `/mp/group-buy/hosted` | 我发起的团 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/mp/group-buy/mine` | 我的拼团（参加过的团） | — | `数组` | 🔒 | ✅ | ✅ |

### group-request（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/group-request` | 求团列表 | — | `数组` | — | ✅ | ✅ |
| POST | `/mp/group-request` | 发起求团 | `CreateRequestReq` | `GroupRequest` | 🔒 | ✅ | ✅ |
| GET | `/mp/group-request/{requestNo}` | 求团详情 | — | `GroupRequest` | — | ✅ | ✅ |
| POST | `/mp/group-request/{requestNo}/choose` | 发起人选定报价（锁价） | `ChooseQuoteReq` | `GroupRequest` | 🔒 | ✅ | ✅ |
| POST | `/mp/group-request/{requestNo}/confirm` | 二次确认下单 | — | `GroupRequest` | 🔒 | ✅ | ✅ |
| POST | `/mp/group-request/{requestNo}/interest` | +1 / 取消（意向，非订单） | — | `GroupRequest` | 🔒 | ✅ | ✅ |

### invoice（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/invoice/apply` | 申请开票 | — | `InvoiceRequest` | 🔒 | ✅ | ✅ |
| GET | `/mp/invoice/mine` | 我的开票申请 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/mp/invoice/order/{orderNo}` | 某单的开票状态 | — | `InvoiceRequest` | 🔒 | ✅ | ✅ |

### invoice-carrier（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/invoice-carrier` | 我的常用发票载具 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/invoice-carrier` | 保存常用发票载具 | `SaveInvoiceCarrierReq` | `InvoiceCarrier` | 🔒 | ✅ | ✅ |
| POST | `/mp/invoice-carrier/{carrierNo}/delete` | 删除常用发票载具 | — | — | 🔒 | ✅ | ✅ |

### location（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/location/resolve` | 一个坐标解析出「我在哪」与归属链 | — | `LocationContext` | — | ✅ | ✅ |

### member-code（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/member-code` | 签发本人统一会员码 | — | `MemberCodeView` | 🔒 | ✅ | ✅ |

### member-reach（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/member-reach/{reachNo}/opened` | 点推送进店 | — | `ReachOpened` | 🔒 | ✅ | ✅ |

### merchant（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/merchant` | 商家列表/搜索 | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/merchant/{merchantNo}` | 商家详情 | — | `Merchant` | — | ✅ | ✅ |
| GET | `/mp/merchant/{merchantNo}/acode` | 商家小程序码 | — | `StoreAcode` | — | ✅ | ✅ |
| GET | `/mp/merchant/promoted` | 推荐门店（运营位） | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/merchant/visited` | 我买过的商家 | — | `数组` | 🔒 | ✅ | ✅ |

### message（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/message` | 消息列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/message/{messageNo}/read` | 标记已读 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/message/read-all` | 全部已读 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/message/subscribe` | 订阅消息授权上报（同意与拒绝都报：后端记额度 + 防反复弹窗） | — | — | 🔒 | ✅ | ✅ |
| GET | `/mp/message/unread-count` | 未读数（角标用，只给一个数） | — | `number` | 🔒 | ✅ | ✅ |

### my-coupons（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/my-coupons` | 商家发给我的券（含到店码） | — | `数组` | 🔒 | ✅ | ✅ |

### my-memberships（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/my-memberships` | 我是哪几家店的会员 | — | `数组` | 🔒 | ✅ | ✅ |
| PUT | `/mp/my-memberships/{entityNo}/reach` | 关掉/打开某家店的消息 | — | — | 🔒 | ✅ | ✅ |

### order（16）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/order` | 下单（幂等） | `CreateOrderReqBody` | `Order` | 🔒 | ✅ | ✅ |
| GET | `/mp/order` | 订单列表 | — | `object` | 🔒 | ✅ | ✅ |
| GET | `/mp/order/{orderNo}` | 订单详情 | — | `Order` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/{orderNo}/after-sale` | 申请售后 | `AfterSaleReq` | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/{orderNo}/cancel` | 取消订单 | — | `Order` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/{orderNo}/confirm-receipt` | 本人确认收货 | — | `Order` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/{orderNo}/pay` | 支付 | — | `PayInit` | 🔒 | ✅ | ✅ |
| GET | `/mp/order/{orderNo}/pay-method` | 可用支付方式 | — | `PayMethodList` | 🔒 | ✅ | ✅ |
| GET | `/mp/order/{orderNo}/pay-result` | 支付结果 | — | `Order` | 🔒 | ✅ | ✅ |
| GET | `/mp/order/{orderNo}/points-earning` | 订单赠送积分进度 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/mp/order/{orderNo}/points-state` | 本人订单积分接线阶段 | — | `PointsOrderState` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/{orderNo}/reorder` | 一键再来一单 | — | `ReorderResult` | 🔒 | ✅ | ✅ |
| GET | `/mp/order/{orderNo}/trace` | 物流页（查看物流） | — | `ShipmentTrace` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/capability` | 结算页能力提示（开票/支付方式/额度） | — | `CheckoutCapability` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/points-quote` | 按门店的积分抵扣报价 | — | `OrderPointsQuote` | 🔒 | ✅ | ✅ |
| POST | `/mp/order/preview` | 订单预览（金额以后端为准） | — | `OrderPreview` | 🔒 | ✅ | ✅ |

### orders（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/orders/{orderNo}/entitlement-authorizations` | Confirm frozen service and wallet | `StoredValueAuthorizeRequest` | `StoredValueAuthorization` | 🔒 | ✅ | ✅ |

### place（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/place/search` | 按名字找地方（本地优先，地图是补充） | — | `数组` | — | ✅ | ✅ |

### points（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/points/accounts` | 本人按类型积分账户 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/mp/points/entries` | 本人按类型积分流水 | — | `BuyerPointsEntryPage` | 🔒 | ⬜ | ✅ |

### push-token（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/push-token` | 绑定 App 推送设备（登录后） | — | — | 🔒 | ✅ | ✅ |
| POST | `/mp/push-token/unregister` | 解绑推送设备（登出前，共用设备换人必须解） | — | — | 🔒 | ✅ | ✅ |

### question（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/question` | 提问 | — | `Question` | 🔒 | ✅ | ✅ |

### regions（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/regions` | 行政区划（省市区三级，地址簿用） | — | `数组` | — | ✅ | ✅ |

### review（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/review` | 评价列表 | — | `数组` | — | ✅ | ✅ |
| POST | `/mp/review` | 发表评价 | `CreateReviewReq` | `Review` | 🔒 | ✅ | ✅ |
| POST | `/mp/review/{reviewNo}/like` | 点赞/取消 | — | `Review` | 🔒 | ✅ | ✅ |

### sales-invoice（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/sales-invoice` | 我的发票（各商家开给我的） | — | `BuyerInvoicePage` | 🔒 | ✅ | ✅ |
| GET | `/mp/sales-invoice/{invoiceNo}` | 我的发票详情 | — | `BuyerInvoice` | 🔒 | ✅ | ✅ |
| PUT | `/mp/sales-invoice/choice` | 给自己的订单选发票开法 | `InvoiceChoiceReq` | `数组` | 🔒 | ✅ | ✅ |

### store（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/store/{no}` | 门店门户 | — | `StoreHome` | — | ✅ | ✅ |
| GET | `/mp/store/{no}/acode` | 门店小程序码（海报用） | — | `StoreCodeImage` | — | ✅ | ✅ |
| POST | `/mp/store/{no}/enter` | 进店 | `StoreEnterReq` | `object` | 🔒 | ✅ | ✅ |
| GET | `/mp/store/{no}/frequent` | 常买清单 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/mp/store/{no}/goods` | 门户商品（本店在售） | — | `object` | — | ✅ | ✅ |
| GET | `/mp/store/by-code` | 扫码进店 | — | `StoreHome` | — | ✅ | ✅ |
| GET | `/mp/store/mine` | 我的店：买过的 + 近期逛过的门店 | — | `数组` | — | ✅ | ✅ |
| GET | `/mp/store/nearby` | 附近的门店（去掉我的店） | — | `object` | — | ✅ | ✅ |

### stored-value（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/stored-value/issuer-records` | Owned issuer history | — | `StoredValueIssuerRecordsPage` | 🔒 | ✅ | ✅ |
| GET | `/mp/stored-value/issuers` | Owned funded wallets | — | `StoredValueIssuersPage` | 🔒 | ✅ | ✅ |
| GET | `/mp/stored-value/notification-capability` | 储值消费微信通知能力 | — | `StoredValueNotificationCapability` | 🔒 | ✅ | ✅ |
| GET | `/mp/stored-value/records/locate` | Locate owned wallet by durable document | — | `StoredValueIssuer` | 🔒 | ✅ | ✅ |
| GET | `/mp/stored-value/store/{storeNo}/records` | 本人门店储值与核销记录 | — | `StoredValueRecordsPage` | 🔒 | ✅ | ✅ |
| GET | `/mp/stored-value/stores` | 本人有储值记录的门店 | — | `StoredValueStoresPage` | 🔒 | ✅ | ✅ |

### track（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/track` | 免登录看件（令牌即授权） | — | `TrackView` | — | ✅ | ✅ |
| GET | `/mp/track/mine` | 小程序侧看件(本人) | — | `TrackView` | 🔒 | ✅ | ✅ |
| GET | `/mp/track/mini-link` | 看件页跳小程序的 URL Link | — | `object` | — | ✅ | ✅ |

### upload（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/mp/upload/image` | 上传售后/评价凭证图，返回公开 URL | — | `object` | 🔒 | ✅ | ✅ |

### user（20）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/mp/user/active-address` | 当前生效位置（可能为空，新用户就是这个状态） | — | `Address` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/active-address/{addressId}` | 切换生效位置（不动默认收货地址） | — | `Address` | 🔒 | ✅ | ✅ |
| GET | `/mp/user/address` | 地址列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/address` | 新增/编辑地址 | `SaveAddressReq` | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/address/{addressId}/archive` | 删除地址（软删除） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/address/{addressId}/default` | 设为默认地址 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/avatar` | 上传头像并落到账号上 | — | `User` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/community` | 绑定社区自提点 | `BindCommunityReq` | `User` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/deregister` | 注销账号（匿名化 + 解绑凭证，交易记录留存） | — | — | 🔒 | ✅ | ✅ |
| POST | `/mp/user/login` | 登录建户 | `LoginReqBody` | `LoginResp` | — | ✅ | ✅ |
| POST | `/mp/user/login/phone` | 手机号授权注册或登录 | `WxPhoneLoginReq` | `WxPhoneLoginResp` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/logout` | 登出（作废服务端会话） | — | — | 🔒 | ✅ | ✅ |
| POST | `/mp/user/otp/send` | 发送验证码 | — | — | 🔒 | ✅ | ✅ |
| POST | `/mp/user/password` | 设置 / 修改登录密码 | `SetPasswordReq` | — | 🔒 | ✅ | ✅ |
| GET | `/mp/user/password` | 密码状态（设过没有 / 现在能不能设） | — | `PasswordState` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/phone/bind` | 绑定手机号（验证码） | `BindPhoneReq` | `User` | 🔒 | ✅ | ✅ |
| GET | `/mp/user/phone/capable` | 一键授权当前可不可用（游客可读） | — | `PhoneCapable` | — | ✅ | ✅ |
| POST | `/mp/user/phone/wx` | 微信一键授权绑定手机号 | `WxPhoneReq` | `User` | 🔒 | ✅ | ✅ |
| GET | `/mp/user/profile` | 我的资料 | — | `User` | 🔒 | ✅ | ✅ |
| POST | `/mp/user/profile` | 改昵称 / 头像 | `UpdateProfileReq` | `User` | 🔒 | ✅ | ✅ |

## B 端 `/biz/**` · b-app（商家）

共 **512** 个接口 ｜ 后端已实现 **398**（78%）｜ 前端在调 **510**

### activities（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/activities` | 活动列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/activities` | 建 / 改活动（敞口在这一步算清） | — | `StoreActivity` | 🔒 | ✅ | ✅ |
| GET | `/biz/activities/{activityNo}` | 活动详情 | — | `StoreActivity` | 🔒 | ✅ | ✅ |
| PUT | `/biz/activities/{activityNo}/status` | 启停 / 结束 | — | `StoreActivity` | 🔒 | ✅ | ✅ |

### activity-conflicts（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/activity-conflicts` | 这些商品已经在哪些活动里 | — | `数组` | 🔒 | ✅ | ✅ |

### after-sale（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/after-sale` | 待处理售后 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/after-sale/{afterSaleNo}` | 售后详情 | — | `MerchantAfterSaleWorkItem` | 🔒 | ✅ | ✅ |
| POST | `/biz/after-sale/{afterSaleNo}/approve` | 同意售后 | `HandleAfterSaleReq` | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/biz/after-sale/{afterSaleNo}/confirm-refund` | 在途仅退款：商家确认退款 | — | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/biz/after-sale/{afterSaleNo}/receive` | 确认收到退货 | `ReceiveReturnReq` | `AfterSale` | 🔒 | ✅ | ✅ |
| POST | `/biz/after-sale/{afterSaleNo}/reject` | 驳回售后 | `HandleAfterSaleReq` | `AfterSale` | 🔒 | ✅ | ✅ |
| GET | `/biz/after-sale/by-order/{orderNo}` | 订单的当前售后 | — | `AfterSale` | 🔒 | ⬜ | ✅ |
| GET | `/biz/after-sale/worklist` | 分页售后待办 | — | `object` | 🔒 | ✅ | ✅ |

### appointment-slots（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/appointment-slots/{slotNo}/close` | 停约 | — | `AppointmentSlot` | 🔒 | ✅ | ✅ |

### auth（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/auth/login` | 商家登录 | `MerchantLoginReqBody` | `MerchantLoginResp` | — | ✅ | ✅ |
| POST | `/biz/auth/otp/send` | 发送验证码 | — | — | — | ✅ | ✅ |
| POST | `/biz/auth/password` | 设置登录密码 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/auth/password` | 是否已设密码 | — | `HasPasswordResp` | 🔒 | ✅ | ✅ |
| POST | `/biz/auth/staff-login` | 员工登录 | `StaffLoginReq` | `MerchantLoginResp` | — | ✅ | ✅ |

### brand（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/brand` | 品牌详情（brandNo 走查询串） | — | `Brand` | 🔒 | ✅ | ✅ |
| PUT | `/biz/brand` | 修改品牌（brandNo 走请求体） | `ManagementBrandEditReq` | `Brand` | 🔒 | ✅ | ✅ |
| GET | `/biz/brand/audit-events` | 品牌操作记录 | — | `ManagementAuditPage` | 🔒 | ✅ | ✅ |
| POST | `/biz/brand/status-changes` | 品牌启停 | `ManagementBrandStatusReq` | `Brand` | 🔒 | ✅ | ✅ |

### brands（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/brands` | 品牌列表 | — | `ManagementBrandPage` | 🔒 | ✅ | ✅ |
| POST | `/biz/brands` | 创建品牌 | `ManagementBrandCreateReq` | `Brand` | 🔒 | ✅ | ✅ |

### business-types（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/business-types/{typeCode}/plans` | 本店行业的门店套餐与价格 | — | `MallPlanCatalog` | 🔒 | ✅ | ✅ |

### campaign（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/campaign` | 营销活动列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/campaign` | 新建/编辑活动 | `SaveCampaignReqBody` | `MarketingCampaign` | 🔒 | ✅ | ✅ |
| POST | `/biz/campaign/{campaignNo}/toggle` | 活动启停 | `ToggleCampaignReq` | `MarketingCampaign` | 🔒 | ✅ | ✅ |

### category（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/category/tree` | 类目树（选类目） | — | `数组` | 🔒 | ✅ | ✅ |

### chains（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/chains` | 连锁列表 | — | `ManagementChainPage` | 🔒 | ✅ | ✅ |

### communities（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/communities` | 可选社区（设经营范围用） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/communities/applies` | 我提报过的小区 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/communities/apply` | 提报平台还没有的小区 | — | `CommunityApply` | 🔒 | ✅ | ✅ |
| POST | `/biz/communities/from-map` | 地图上选中的小区直接开通 | — | `Community` | 🔒 | ✅ | ✅ |

### context（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/context` | 我的作用域与权限 | — | `BizScope` | 🔒 | ✅ | ✅ |

### coupon-issues（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/coupon-issues` | 发放记录（含跳过明细） | — | `数组` | 🔒 | ✅ | ✅ |

### coupon-redeem（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/coupon-redeem` | 到店核销一次（不可撤销） | — | `CouponRedeemResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/coupon-redeem/{code}` | 先看：这张券能不能核 | — | `CouponRedeemView` | 🔒 | ✅ | ✅ |

### coupons（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/coupons` | 券列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/coupons` | 建券 / 改券（敞口在这一步算清） | — | `MerchantCoupon` | 🔒 | ✅ | ✅ |
| GET | `/biz/coupons/{couponNo}` | 券详情 | — | `MerchantCoupon` | 🔒 | ✅ | ✅ |
| POST | `/biz/coupons/{couponNo}/issue` | 按人群定向发券 | `CouponIssueReq` | `CouponIssueBatch` | 🔒 | ✅ | ✅ |
| PUT | `/biz/coupons/{couponNo}/status` | 暂停 / 恢复 / 结束 | — | `MerchantCoupon` | 🔒 | ✅ | ✅ |

### cross-store（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/cross-store/compare` | 跨店对比（销售额/订单/复购/缺货） | — | `CrossStoreCompare` | 🔒 | ✅ | ✅ |
| GET | `/biz/cross-store/overview` | 跨店总览（按店并列今日/本月/待办） | — | `CrossStoreOverview` | 🔒 | ✅ | ✅ |

### customers（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/customers` | 客户与复购（跨店总览在用） | — | `数组` | 🔒 | ✅ | ✅ |

### dashboard（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/dashboard/stats` | 经营数据 | — | `MerchantStats` | 🔒 | ✅ | ✅ |
| GET | `/biz/dashboard/todo` | 工作台待办 | — | `MerchantTodo` | 🔒 | ✅ | ✅ |

### delivery（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/delivery/rule` | 自送规则 | — | `DeliveryRule` | 🔒 | ✅ | ✅ |
| POST | `/biz/delivery/rule` | 保存自送规则 | `SaveDeliveryRuleReqBody` | `DeliveryRule` | 🔒 | ✅ | ✅ |

### deposit（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/deposit` | 保证金账户 | — | `DepositAccount` | 🔒 | ✅ | ✅ |
| GET | `/biz/deposit/txns` | 保证金流水 | — | `数组` | 🔒 | ✅ | ✅ |

### entities（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/entities` | 我名下的证照 | — | `数组` | 🔒 | ✅ | ✅ |

### entity（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/entity` | 一张证照的详情与门店 | — | `EntityStores` | 🔒 | ✅ | ✅ |
| GET | `/biz/entity/payment-merchants` | 支付商户候选 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/entity/stored-value/financial-permissions` | 准备所有人结算权限 | `SvFinancePermissionReq` | `SvFinancialPermissionResult` | 🔒 | ✅ | ✅ |

### express（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/express/companies` | 本店可选快递公司 | — | `ExpressCompanyList` | 🔒 | ✅ | ✅ |

### feedback（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/feedback` | 提交问题回报（回报号即工单号） | `SubmitFeedbackReq` | `FeedbackReceipt` | 🔒 | ✅ | ✅ |
| GET | `/biz/feedback/mine` | 我的回报（最近 50 条，带客服回复） | — | `数组` | 🔒 | ✅ | ✅ |

### freight-template（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/freight-template/list` | 平台在用的运费模板 | — | `数组` | 🔒 | ✅ | ✅ |

### fulfillment（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/fulfillment/carriers` | 承运方可选列表（只列启用的） | — | `数组` | 🔒 | ✅ | ✅ |

### geo（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/geo/estates` | 一片地方的小区（服务端读穿透：缓存优先，不够就问地图） | — | `EstateList` | 🔒 | ✅ | ✅ |
| GET | `/biz/geo/estates/counts` | 下辖各片的小区条数（列表预告） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/geo/reverse` | 坐标转地址（门店地址定位） | — | `GeoReverseResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/geo/tips` | 地点输入提示（提报小区按名搜 POI） | — | `数组` | 🔒 | ✅ | ✅ |

### goods（25）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/goods` | 商品列表 | — | `object` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}` | 商品详情 | — | `Goods` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}/draft` | 读草稿（编辑页回填） | — | `SaveGoodsReqBody` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/draft/discard` | 放弃草稿（线上不动，幂等） | — | `Goods` | 🔒 | ✅ | ✅ |
| PUT | `/biz/goods/{goodsNo}/inv-mode` | 单件商品记不记库存（跟随品类 / 记 / 不记） | — | `InvModeChange` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}/pay-mode` | 这件商品支持哪几种付款 | — | `GoodsPayMode` | 🔒 | ✅ | ✅ |
| PUT | `/biz/goods/{goodsNo}/pay-mode` | 改商品支持的付款方式（即时生效，不重审） | — | `GoodsPayMode` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/presale` | 改截单与到货说明 | — | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/publish` | 发布草稿（原子换版；冲突后带 confirmVersion） | — | `Goods` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}/publish-preview` | 发布预览（字段级差异） | — | `PublishPreview` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}/revisions` | 提交历史（每一版：谁存、怎么录、改了哪几项、何时发布） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/{goodsNo}/revisions/{revisionNo}` | 某一版详情（对比基版 + 对比此刻线上，两份差异） | — | `GoodsRevision` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/revisions/{revisionNo}/fork` | 以这一版建草稿（不直接改线上，仍需发布） | — | `GoodsRevision` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/stock` | 改库存 | `SaveStockReq` | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/store-price` | 改当前门店售价 | — | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/store-stock` | 改当前门店库存 | — | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/submit` | 提交审核（草稿→待审） | — | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/{goodsNo}/toggle` | 上下架 | `ToggleGoodsReq` | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/describe` | 自动生成图文详情 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/goods/inv-mode` | 几件商品记不记库存（列表标签、编辑页那一行） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/parse-text` | 文字识别商品信息 | `ParseTextReq` | `GoodsTextParse` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/recognize` | 拍照识别商品 | `RecognizeGoodsReq` | `GoodsGuess` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/save` | 新建/编辑商品 | `SaveGoodsReqBody` | `Goods` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/zip-import` | 压缩包服务端解压（小程序端没有本地解压能力） | — | `ZipImported` | 🔒 | ✅ | ✅ |
| POST | `/biz/goods/zip-plan` | 压缩包文件归到主图/详情/文案（模型为主、目录规则兜底） | `ZipPlanReq` | `ZipPlan` | 🔒 | ✅ | ✅ |

### group（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/group/{groupNo}` | 团详情 | — | `GroupBuy` | 🔒 | ✅ | ✅ |
| POST | `/biz/group/{groupNo}/dissolve` | 散团（参团已付款的单全额退款） | `DissolveGroupReq` | `GroupBuy` | 🔒 | ✅ | ✅ |
| GET | `/biz/group/pickups` | 开团可选的自提点 | — | `数组` | 🔒 | ✅ | ✅ |

### group-request（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/group-request/{requestNo}/quote` | 报价 | `QuoteReq` | `GroupRequest` | 🔒 | ✅ | ✅ |
| GET | `/biz/group-request/pool` | 可报价需求单 | — | `数组` | 🔒 | ✅ | ✅ |

### groups（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/groups` | 我的商家团 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/groups` | 开团 | `CreateGroupReq` | `GroupBuy` | 🔒 | ✅ | ✅ |

### inventory（39）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/inventory/adjust` | 直接改数（走盘点，落单落流水） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/balances` | 库存列表（默认只给要处理的） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/category-setting` | 记库存的品类（各门店经营类目合集，每类一行） | — | `数组` | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/category-setting/{categoryNo}` | 拨一个品类记不记库存（有在途拒绝、有库存要确认） | — | `InvModeChange` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/counts` | 开盘点单（锁账面数） | — | `string` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/counts/{no}` | 读回盘点单（含账面快照） | — | `StockCount` | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/counts/{no}/lines` | 填实盘数 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/counts/{no}/post` | 盘点过账 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/counts/{no}/void` | 作废还在盘的盘点单 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/cross-store` | 跨店库存总览 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/documents` | 出入库单据 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/inbounds` | 记一笔进货 | — | `string` | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/inbounds/{no}` | 改进货草稿 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/inbounds/{no}/post` | 进货过账 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/inbounds/{no}/void` | 作废入库单 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/item-by-sku` | 按平台 SKU 查进销存的账 | — | `StockItemDetail` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/items/{itemId}` | 单件库存明细 | — | `StockItemDetail` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/items/by-barcode` | 按条码找货（没绑过回 null，不是 404） | — | `StockBalance` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/ledger` | 库存变动明细 | — | `StockLedgerPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/locations` | 库位与仓 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/locations` | 加一个仓 | — | `string` | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/locations/{id}/source` | 设发货源 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/outbounds` | 报损/领用出库 | — | `string` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/outbounds/{no}/post` | 出库过账 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/outbounds/{no}/void` | 作废出库单 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/pickable` | 可挑的货（含 0 库存，从物料出发） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/report/monthly` | 进销存月报 | — | `StockMonthly` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/report/ranking` | 动销/滞销榜 | — | `数组` | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/safety-stock` | 设安全库存（不传 locationId 设默认值；qty 为 null 撤掉库位覆盖） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/summary` | 库存总览三个数 | — | `StockSummary` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/suppliers` | 供应商档案（挑供应商传 activeOnly=true） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/suppliers` | 建供应商档案 | — | — | 🔒 | ✅ | ✅ |
| PUT | `/biz/inventory/suppliers/{no}` | 改供应商档案（引用平台档案的只能改备注） | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/suppliers/{no}/active` | 停用 / 启用供应商 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/transfers` | 建调拨单 | — | `string` | 🔒 | ✅ | ✅ |
| GET | `/biz/inventory/transfers/{no}` | 读回调拨单 | — | `StockTransfer` | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/transfers/{no}/receive` | 调拨收货 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/transfers/{no}/ship` | 调拨发出 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/inventory/transfers/{no}/void` | 作废调拨草稿 | — | — | 🔒 | ✅ | ✅ |

### invoice-setup（9）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/invoice-setup/profile` | 发票设置：税制配置 | — | `SiProfile` | 🔒 | ✅ | ✅ |
| PUT | `/biz/invoice-setup/profile` | 发票设置：开通 / 修改税制 | — | `SiProfile` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoice-setup/provider-ranges` | 发票设置：向加值中心取号段 | — | `SiRange` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoice-setup/provider-tracks` | 发票设置：服务商配号方式与已下载字轨 | — | `SiProviderTracks` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoice-setup/provider-tracks` | 发票设置：上传下期字轨 | — | `SiTrackUploadResult` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoice-setup/provider-verification` | 发票设置：核验加值中心账号 | — | `SiProviderVerification` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoice-setup/providers` | 发票设置：本市场可选的开票供应商 | — | `SiProviderOptions` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoice-setup/ranges` | 发票设置：字轨号段 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoice-setup/ranges` | 发票设置：登记字轨号段 | — | `SiRange` | 🔒 | ✅ | ✅ |

### invoices（13）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/invoices` | 销售发票：按来源单开票 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoices` | 销售发票：本店分页 | — | `SiPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoices/{invoiceNo}` | 销售发票：详情 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/allowances` | 销售发票：开折让 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void` | 销售发票：作废折让 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| GET | `/biz/invoices/{invoiceNo}/print-facts` | 销售发票：可模拟打印的打印件 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/provider-checks` | 销售发票：向服务商查单并对账 | — | `SiProviderCheck` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/reissue` | 销售发票：注销后同号重开 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/retransmissions` | 销售发票：重传待人工处理的上传 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/revocation` | 销售发票：注销 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| POST | `/biz/invoices/{invoiceNo}/void` | 销售发票：当期作废 | — | `SalesInvoice` | 🔒 | ✅ | ✅ |
| PUT | `/biz/invoices/buyer-preferences` | 销售发票：付款前预存买受人 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/invoices/upload-backlog` | 销售发票：本门店上传积压 | — | `SiUploadBacklog` | 🔒 | ✅ | ✅ |

### management（56）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/management/brands/{brandNo}/stored-value/issuer/activation` | Activate original brand snapshot | `SvBrandActivationRequest` | `SvBrandActivation` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/brands/{no}/stored-value/issuer` | 品牌储值发行设置 | — | `SvIssuerLookup` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{no}/stored-value/issuer` | 保存品牌发行草稿 | `IssuerConfigureRequest` | `IssuerView` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{no}/stored-value/store-breakdown` | mSvBrandStoreBreakdown | — | `SvFinanceStorePage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{no}/stored-value/summary` | mSvBrandSummary | — | `SvSummary` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{store}/stored-value/activities` | 门店储值活动 | — | `SvGovernanceActivitiesPage` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{store}/stored-value/activities` | 保存储值活动草稿 | `SvGovernanceDraft` | `SvActivity` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{store}/stored-value/activities/{no}` | 储值活动详情 | — | `SvGovernanceDetail` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{store}/stored-value/activities/{no}/checks` | 检查储值活动 | `SvGovernanceCommand` | `SvActivityCheck` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{store}/stored-value/activities/{no}/copies` | 复制储值活动 | `SvGovernanceCommand` | `SvActivity` | 🔒 | ⬜ | ✅ |
| PUT | `/biz/management/brands/{store}/stored-value/activities/{no}/draft` | 修订储值活动草稿 | `SvGovernanceDraft` | `SvActivity` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{store}/stored-value/activities/{no}/stop-issuance` | 停止新发行 | `SvGovernanceCommand` | `SvSubmission` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/brands/{store}/stored-value/activities/{no}/submissions` | 提交储值活动 | `SvGovernanceCommand` | `SvSubmission` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{store}/stored-value/activity-context` | 储值活动门店市场上下文 | — | `SvGovernanceContext` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{store}/stored-value/activity-presets` | 可用储值活动类型 | — | `SvGovernancePresetsPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/brands/{store}/stored-value/activity-schedules` | 按门店时区换算活动日期 | — | `SvGovernanceSchedule` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/context` | 管理空间上下文 | — | `ManagementContext` | 🔒 | ✅ | ✅ |
| POST | `/biz/management/spaces` | 创建管理空间 | `ManagementSpaceCreateReq` | `ManagementSpace` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/activities/{no}/summary` | mSvActivitySummary | — | `SvFinanceActivityPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/activity-approvals` | 储值活动审批列表 | — | `SvGovernanceApprovalsPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/activity-approvals/{no}` | 储值活动审批详情 | — | `SvApproval` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/activity-approvals/{no}/decisions` | 审批储值活动 | `SvGovernanceDecision` | `SvApproval` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/financial-brand-changes/{no}` | 金融品牌变更原单 | — | `SvFinancialBrandChange` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/financial-brand-changes/{no}/resumptions` | 恢复金融品牌变更原单 | `SvFinanceManagementQuery` | `SvFinancialBrandChange` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/financial-capability` | mSvFinanceCapability | — | `SvFinanceCapability` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/financial-resources` | mSvFinanceResources | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/issuers/{no}/collection-routes` | 已配置收款路由 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/issuers/{no}/configuration-checks` | 检查发行配置影响 | `IssuerConfigureRequest` | `IssuerImpact` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/policies` | 发行策略目录 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/management/stored-value/policies` | 创建发行策略 | `SvGovernancePolicyCreate` | `SvPolicy` | 🔒 | ✅ | ✅ |
| PUT | `/biz/management/stored-value/policies/{no}` | 修订发行策略 | `SvGovernancePolicyEdit` | `SvPolicy` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/policy-permissions/prepare` | 准备已有管控权限的授权项 | `SvGovernanceManagement` | `SvGovernancePrepared` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/policy-targets` | Authorized stored-value policy targets | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills` | mSvSettlementBills | — | `SvFinanceBillPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}` | mSvSettlementBill | — | `SvSettlementBill` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}/actions` | mSvSettlementActions | — | `SvBillActions` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/{no}/adjustments` | mSvSettlementAdjust | `SvAdjustmentRequest` | `SvSettlementBill` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/{no}/dispute-resolutions` | mSvSettlementResolveDispute | `SvResolutionRequest` | `SvSettlementBill` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/{no}/disputes` | mSvSettlementDispute | `SvDecisionRequest` | `SvSettlementBill` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}/events` | mSvSettlementEvents | — | `SvFinanceEventPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}/items` | mSvSettlementItems | — | `SvFinanceItemPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}/payment-resolutions` | mSvSettlementPaymentResolution | — | `SvPaymentResolution` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/settlement-bills/{no}/payments` | mSvSettlementPayments | — | `SvFinancePaymentPage` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/{no}/payments` | mSvSettlementRegister | `SvPaymentRequest` | `SvSettlementPayment` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/{no}/reconciliation-confirmations` | mSvSettlementReconcile | `SvDecisionRequest` | `SvSettlementBill` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-bills/generations` | mSvSettlementGenerate | `SvGenerationRequest` | `SvGenerated` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stored-value/settlement-entity-candidates` | 有授权的结算主体 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/management/stored-value/settlement-payments/{no}/receipt-confirmations` | mSvSettlementReceipt | `SvReceiptRequest` | `SvSettlementPayment` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stored-value/settlement-payments/{no}/voids` | mSvSettlementVoid | `SvVoidRequest` | `SvSettlementPayment` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stored-value/store-issuer-summary` | mSvLocalIssuerSummary | — | `SvFinanceSummaryPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/management/stores/{no}/stored-value/issuer` | 门店发行设置 | — | `SvIssuerLookup` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stores/{no}/stored-value/issuer` | 保存门店发行配置 | `IssuerConfigureRequest` | `IssuerView` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stores/{no}/stored-value/issuer/access-refresh` | 同步原门店准入修订 | `SvIssuerManagementQuery` | `IssuerAccessAck` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stores/{no}/stored-value/issuer/prepare` | 准备门店发行元数据 | `SvIssuerManagementQuery` | `IssuerView` | 🔒 | ⬜ | ✅ |
| GET | `/biz/management/stores/{store}/stored-value/financial-brand-change-original` | 核对金融品牌变更原请求 | — | `SvFinancialBrandOriginal` | 🔒 | ⬜ | ✅ |
| POST | `/biz/management/stores/{store}/stored-value/financial-brand-changes` | 金融品牌门店变更 | `SvFinancialBrandRequest` | `SvFinancialBrandChange` | 🔒 | ⬜ | ✅ |

### marketing（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/marketing/summary` | 营销入口一屏的数字 | — | `MarketingSummary` | 🔒 | ✅ | ✅ |

### member-code（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/member-code/resolve` | 识别统一会员码 | `ResolveMemberCodeReq` | `CustomerReference` | 🔒 | ✅ | ✅ |

### member-reach（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/member-reach/plan` | 群发试算：能发多少、跳过多少 | — | `ReachPlan` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-reach/schedule` | 按门店当地时间预约触达 | `ScheduledReachReq` | `ScheduledReachResult` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-reach/send` | 群发（会打扰真实用户） | — | `ReachResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/member-reach/task` | 发出去的消息（批次列表） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/member-reach/task/{taskNo}` | 一次触达的效果 | — | `ReachTask` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-reach/task/{taskNo}/cancel` | 到期前撤销预约 | — | — | 🔒 | ✅ | ✅ |

### member-segments（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/member-segments` | 人群列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-segments` | 存人群（存条件不存名单） | — | `MemberSegment` | 🔒 | ✅ | ✅ |
| GET | `/biz/member-segments/{segmentNo}` | 人群详情：此刻人数与用在哪 | — | `MemberSegmentDetail` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-segments/{segmentNo}/remove` | 删人群（端上没有 DELETE，见 http-client） | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/member-segments/preview` | 试算命中与可触达 | — | `MemberSegmentPreview` | 🔒 | ✅ | ✅ |

### member-settings（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/member-settings` | 会员经营口径 | — | `MemberSetting` | 🔒 | ✅ | ✅ |
| PUT | `/biz/member-settings` | 改口径（店主） | — | `MemberSetting` | 🔒 | ✅ | ✅ |

### member-tags（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/member-tags` | 标签字典（含人数） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-tags` | 新建标签 | — | `MemberTag` | 🔒 | ✅ | ✅ |
| PUT | `/biz/member-tags/{tagNo}` | 改名 / 停用 | — | `MemberTag` | 🔒 | ✅ | ✅ |
| POST | `/biz/member-tags/{tagNo}/merge` | 合并（confirm=false 只试算） | — | `MemberMergePreview` | 🔒 | ✅ | ✅ |
| GET | `/biz/member-tags/{tagNo}/usage` | 标签用在哪（活动与人群） | — | `MemberTagUsage` | 🔒 | ✅ | ✅ |

### members（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/members` | 会员列表（筛选+分页） | — | `object` | 🔒 | ✅ | ✅ |
| POST | `/biz/members` | 手工录入（未注册记为线索） | — | `Member` | 🔒 | ✅ | ✅ |
| GET | `/biz/members/{memberNo}` | 会员详情：各店往来与来源轨迹 | — | `MemberDetail` | 🔒 | ✅ | ✅ |
| PUT | `/biz/members/{memberNo}` | 改备注 / 拉黑 | — | `Member` | 🔒 | ✅ | ✅ |
| POST | `/biz/members/audience-preview` | 选人试算：命中 / 收得到 / 跳过原因 | — | `AudiencePreview` | 🔒 | ✅ | ✅ |
| GET | `/biz/members/stats` | 四层人数与未计入买家 | — | `MemberStats` | 🔒 | ✅ | ✅ |
| POST | `/biz/members/tags` | 批量打标 / 去标 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/members/tags/batch` | 批量打/去一个标签（confirm=false 只试算） | — | `BatchTagResult` | 🔒 | ✅ | ✅ |

### merchant（13）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/merchant/agreement/accept` | 本人同意商家服务协议 | — | `number` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/apply` | 提交入驻申请 | `MerchantApplyReqBody` | `MerchantProfile` | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/apply` | 上次入驻申请 | — | `MerchantApplyReq` | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/debt` | 我的欠款与流水 | — | `MyDebt` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/display-name` | 改用户名 | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/pay-channel` | 本店能开的收款通道（含没开的） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/pay-service` | 支付服务资料审核状态（属主） | — | `PayServiceStatus` | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/payment` | 收款进件状态 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/payment` | 补交资料并提交进件 | `SubmitPaymentReq` | `PaymentApplyment` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/payment/{payChannel}/refresh` | 回查进件结果 | — | `PaymentApplyment` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/payment/store/{storeNo}` | 为门店单独开通收款 | — | `PaymentApplyment` | 🔒 | ✅ | ✅ |
| GET | `/biz/merchant/profile` | 商家资料 | — | `MerchantProfile` | 🔒 | ✅ | ✅ |
| POST | `/biz/merchant/quick-start` | 无证照快速开店 | — | `MerchantProfile` | 🔒 | ✅ | ✅ |

### message（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/message` | 商家消息列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/message/{messageNo}/read` | 标记已读 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/message/read-all` | 全部已读 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/message/subscribe` | 上报订阅消息授权结果（小程序里的商家页面） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/message/unread-count` | 未读数（红点轮询，只给一个数） | — | `number` | 🔒 | ✅ | ✅ |

### my-spec-dims（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/my-spec-dims` | 我建的规格维度（含用量与配额） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/my-spec-dims/{dimNo}/archive` | 停用/启用自建维度 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/my-spec-dims/{dimNo}/rename` | 给自建维度改名 | — | — | 🔒 | ✅ | ✅ |

### notify（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| PUT | `/biz/notify/email` | 改本店的邮件接收地址 | — | `NotifySetting` | 🔒 | ✅ | ✅ |
| GET | `/biz/notify/setting` | 本店的通知开关与企微群状态 | — | `NotifySetting` | 🔒 | ✅ | ✅ |
| PUT | `/biz/notify/setting` | 改本店某个场景某条通道的开关 | — | `NotifySetting` | 🔒 | ✅ | ✅ |
| PUT | `/biz/notify/sms-phones` | 改本店的额外短信接收号 | — | `NotifySetting` | 🔒 | ✅ | ✅ |
| PUT | `/biz/notify/wecom` | 录入本店的企业微信群机器人地址 | — | `NotifySetting` | 🔒 | ✅ | ✅ |
| POST | `/biz/notify/wecom/test` | 往本店的企微群发一条测试 | — | `boolean` | 🔒 | ✅ | ✅ |

### order（19）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/order` | 订单列表 | — | `object` | 🔒 | ✅ | ✅ |
| GET | `/biz/order/{orderNo}` | 订单详情 | — | `Order` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/confirm-offline-pay` | 确认线下收款 | — | `Order` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/delivered` | 自送已送达 | — | `Order` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/express` | 叫快递上门取件 | `BookExpressReq` | `ExpressPickup` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/express` | 取件单 | — | `ExpressPickup` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/express/cancel` | 取消取件 | — | `ExpressPickup` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/express/quotes` | 快递报价 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/fulfillment-change` | 配送方式切换 | — | `MerchantFulfillmentChange` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/fulfillment-options` | 配送方式切换资格 | — | `MerchantFulfillmentOptions` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/inventory-trace` | 订单库存追溯 | — | `MerchantInventoryTrace` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/logistics-updates` | 物流更新记录 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/points-earning` | 订单赠送积分进度 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/prepare` | 开始备货 | — | `Order` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/ship` | 快递发货 | `ShipReq` | `Order` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/ship/precheck` | 运单预检 | — | `ShipPrecheck` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/{orderNo}/trace` | 物流轨迹 | — | `ShipmentTrace` | 🔒 | ⬜ | ✅ |
| POST | `/biz/order/{orderNo}/waybill` | 更正运单 | — | `Order` | 🔒 | ⬜ | ✅ |
| GET | `/biz/order/worklist` | 按优先级分页的订单待办 | — | `object` | 🔒 | ✅ | ✅ |

### payment（17）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/payment/app-grant` | 已授权的第三方 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/payment/app-grant` | 授权第三方 | — | `PayAppGrant` | 🔒 | ✅ | ✅ |
| DELETE | `/biz/payment/app-grant/{appNo}` | 撤销第三方授权 | — | — | 🔒 | ✅ | ⬜ |
| POST | `/biz/payment/collection` | 代客收款（动态码） | — | `PayCollectResult` | 🔒 | ✅ | ✅ |
| POST | `/biz/payment/offline-records` | 记一笔 App 外收款 | `OfflineRecordCreateReq` | `OfflineRecord` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/offline-records` | App 外收款记录 | — | `OfflineRecordPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/offline-records/summary` | App 外收款合计 | — | `OfflineRecordSummary` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/qr-code` | 本店收款码 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/payment/qr-code` | 生成收款码 | — | `PayQrCode` | 🔒 | ✅ | ✅ |
| PUT | `/biz/payment/qr-code/disabled` | 停用收款码 | `QrCodeRefReq` | — | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/refund` | 本店最近退款 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/payment/refund` | 发起原路退款 | — | `PayRefundItem` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/statement` | 本店收款日流水 | — | `PayDailyStatement` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/store-method` | 本店付款方式 | — | `PayStoreMethods` | 🔒 | ✅ | ✅ |
| PUT | `/biz/payment/store-method` | 保存本店付款方式 | `PayStoreMethodReq` | `PayStoreMethods` | 🔒 | ✅ | ✅ |
| GET | `/biz/payment/store-method-preference` | 本店付款方式设置 | — | `PayStoreMethodPreferences` | 🔒 | ✅ | ✅ |
| PUT | `/biz/payment/store-method-preference` | 保存本店付款方式设置 | `PayStoreMethodPreferencesReq` | `PayStoreMethodPreferences` | 🔒 | ✅ | ✅ |

### payout-account（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/payout-account` | 我的收款账户 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/payout-account` | 提交收款账户 | — | `PayoutAccount` | 🔒 | ✅ | ✅ |

### period（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/period` | 社区集单：按状态列期 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/period/{periodNo}` | 社区集单：一期详情（按商品 / 自提点汇总） | — | `BatchPeriodDetail` | 🔒 | ✅ | ✅ |
| POST | `/biz/period/{periodNo}/cutoff` | 社区集单：提前截单 | — | `BatchPeriod` | 🔒 | ✅ | ✅ |
| POST | `/biz/period/{periodNo}/decision` | 社区集单：未达起订量时取消本期或照常发货 | — | `BatchPeriod` | 🔒 | ✅ | ✅ |
| GET | `/biz/period/{periodNo}/purchase-lines` | 社区集单：按 SKU 汇总给进货单 | — | `数组` | 🔒 | ✅ | ✅ |

### pickable-props（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/pickable-props` | 还能加进这一类的商品参数（本类目已配 + 平台通用 + 自建） | — | `数组` | 🔒 | ✅ | ✅ |

### pickup（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/pickup/{orderNo}/report` | 破损短少上报 | `ReportShortageReq` | `Order` | 🔒 | ✅ | ✅ |
| POST | `/biz/pickup/arrived` | 标记到货 | `MarkArrivedReq` | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/pickup/orders` | 本自提点订单 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/pickup/overview` | 自提点履约总览 | — | `PickupOverview` | 🔒 | ✅ | ✅ |
| GET | `/biz/pickup/picking` | 分拣单 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/pickup/verify` | 核销自提码 | `VerifyReq` | `Order` | 🔒 | ✅ | ✅ |
| POST | `/biz/pickup/verify/batch` | 批量核销 | `VerifyBatchReq` | `VerifyBatchResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/pickup/verify/search` | 按取货码片段搜单 | — | `数组` | 🔒 | ✅ | ✅ |

### pickup-points（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/pickup-points` | 自建自提点（待运营核实） | — | `PickupCandidate` | 🔒 | ✅ | ✅ |
| GET | `/biz/pickup-points/candidates` | 门店可引用的取货点候选 | — | `数组` | 🔒 | ✅ | ✅ |

### plan（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/plan` | 我的套餐（档位/用量/三档对比） | — | `MerchantPlan` | 🔒 | ✅ | ✅ |
| POST | `/biz/plan/trial` | 自助开通试用（一主体一次） | — | `MerchantPlan` | 🔒 | ✅ | ✅ |

### platform-activity（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/platform-activity` | 平台活动（可报名 / 已报名 / 已结束） | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/platform-activity/{activityNo}` | 平台活动详情（含我的报名） | — | `PlatformActivity` | 🔒 | ✅ | ✅ |
| POST | `/biz/platform-activity/{activityNo}/enrollment` | 报名平台活动（审核前可改） | `EnrollReq` | `PlatformEnrollment` | 🔒 | ✅ | ✅ |
| POST | `/biz/platform-activity/{activityNo}/withdraw` | 撤回待审的报名 | — | `PlatformEnrollment` | 🔒 | ✅ | ✅ |

### points（12）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/points/store-account` | 当前门店积分账本 | — | `StorePointAccount` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-agreement` | 当前门店有效积分签约 | — | `StorePointAgreement` | 🔒 | ⬜ | ✅ |
| POST | `/biz/points/store-agreement/sign` | 主体属主签署当前门店积分协议 | `StorePointSignRequest` | `StorePointAgreement` | 🔒 | ⬜ | ✅ |
| POST | `/biz/points/store-agreement/terminate` | 主体属主终止当前门店积分协议 | `StorePointsTypeQuery` | — | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-entries` | 当前门店积分流水 | — | `StorePointEntryPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-statement` | 当前门店指定积分账单 | — | `StorePointStatement` | 🔒 | ⬜ | ✅ |
| POST | `/biz/points/store-statement-confirm` | 确认当前门店指定修订积分账单 | `StorePointStatementChange` | `StorePointStatementReceipt` | 🔒 | ⬜ | ✅ |
| POST | `/biz/points/store-statement-dispute` | 对当前门店积分账单提出异议 | `StorePointStatementChange` | `StorePointStatementReceipt` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-statement-lines` | 当前门店指定修订积分账单明细 | — | `StorePointStatementLinePage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-statements` | 当前门店积分账单 | — | `StorePointStatementPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-terms` | 当前积分签约条款 | — | `StorePointTerms` | 🔒 | ⬜ | ✅ |
| GET | `/biz/points/store-types` | 当前门店可见的积分类型 | — | `数组` | 🔒 | ⬜ | ✅ |

### push-token（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/push-token` | 绑定 App 推送设备（登录后） | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/push-token/unregister` | 解绑推送设备（登出前，共用设备换班必须解） | — | — | 🔒 | ✅ | ✅ |

### qualifications（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/qualifications` | 我的资质与已获授权的类目 | — | `MyQualifications` | 🔒 | ✅ | ✅ |
| POST | `/biz/qualifications/recognize` | 识别证照（预填编号与有效期，认不出就让他手填） | — | `CertRecognition` | 🔒 | ✅ | ✅ |
| POST | `/biz/qualifications/save` | 传一张资质证件 | — | `Qualification` | 🔒 | ✅ | ✅ |

### regions（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/regions` | 行政区划下一级（框覆盖范围用） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/regions/parse` | 经营范围文字录入：一句话识别成范围项（只读） | — | `ScopeParseResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/regions/path` | 区划从省到自身的路径 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/regions/search` | 跨级搜区划与聚落（选择器搜索） | — | `RegionSearchResult` | 🔒 | ✅ | ✅ |
| GET | `/biz/regions/villages` | 街道/镇下的官方村名词典（提报村用） | — | `数组` | 🔒 | ✅ | ✅ |

### report（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/report/daily` | 近几日报表 | — | `DailyReport` | 🔒 | ✅ | ✅ |
| GET | `/biz/report/goods` | 商品销售榜 | — | `GoodsRank` | 🔒 | ✅ | ✅ |
| GET | `/biz/report/monthly` | 按月营收 | — | `MonthlyReport` | 🔒 | ✅ | ✅ |

### review（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/review` | 评价列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/review/{reviewNo}/appeal` | 申诉差评 | `AppealReviewReq` | `Review` | 🔒 | ✅ | ✅ |
| POST | `/biz/review/{reviewNo}/reply` | 回复评价 | `ReplyReviewReq` | `Review` | 🔒 | ✅ | ✅ |

### role（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/role` | 改角色 | `RoleUpdateReq` | `MerchantRole` | 🔒 | ✅ | ✅ |
| POST | `/biz/role/delete` | 删除自定义角色 | `RoleRefReq` | — | 🔒 | ✅ | ✅ |

### role-perms（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/role-perms` | 可勾的权限点 | — | `数组` | 🔒 | ✅ | ✅ |

### roles（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/roles` | 角色列表（预置 + 自定义） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/roles` | 建自定义角色 | — | `MerchantRole` | 🔒 | ✅ | ✅ |

### settle（10）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/settle/batch` | 我的账期批次 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/bills` | 结算单列表 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/daily-flow` | 每日流水 | — | `DailyFlowPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/income` | 收入按状态汇总 | — | `IncomeSummary` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/invoice-pending` | 待开票摘要 | — | `PendingInvoice` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/invoice-title` | 平台开票信息 | — | `PlatformInvoiceTitle` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/invoices` | 我提交的票 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/settle/invoices` | 提交进项票 | — | `PurchaseInvoice` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/rate-card` | 费率卡 | — | `RateCard` | 🔒 | ⬜ | ✅ |
| GET | `/biz/settle/statement` | 对账单 | — | `Statement` | 🔒 | ⬜ | ✅ |

### sku-identity（4）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/sku-identity/barcode` | 把条码绑到一件 SKU 上（幂等；本店内唯一） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/sku-identity/export` | 导出本店全部规格行的条码/货号/单位 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/sku-identity/import` | 商品编码批量导入 | — | `SkuIdentityReport` | 🔒 | ✅ | ✅ |
| POST | `/biz/sku-identity/import/plan` | 商品编码导入试算（不写库） | — | `SkuIdentityReport` | 🔒 | ✅ | ✅ |

### space（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/space/entities` | 管理主体列表 | — | `ManagementResourcePage` | 🔒 | ✅ | ✅ |
| DELETE | `/biz/space/grant` | 撤销资源授权 | — | `ManagementGrant` | 🔒 | ✅ | ⬜ |
| POST | `/biz/space/grants` | 授予资源能力 | `ManagementGrantReq` | `ManagementGrant` | 🔒 | ✅ | ✅ |
| GET | `/biz/space/recipients` | 管理空间可授权人员 | — | `ManagementRecipientPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/space/resources` | 资源与授权列表 | — | `ManagementGrantPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/space/stores` | 管理门店列表 | — | `ManagementResourcePage` | 🔒 | ✅ | ✅ |

### spec-dims（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/spec-dims` | 加规格组时能挑的维度（本类目已配 + 平台通用 + 自建） | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/spec-dims` | 自建规格维度（只本店可用） | — | `SpecTemplate` | 🔒 | ✅ | ✅ |
| GET | `/biz/spec-dims/{dimNo}/values` | 某个规格下平台有的全部档位（加档位的候选） | — | `数组` | 🔒 | ✅ | ✅ |

### spec-override（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/spec-override/{categoryNo}` | 本店用哪几个规格、什么顺序、叫什么 | — | `数组` | 🔒 | ✅ | ✅ |

### spec-props（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/spec-props` | 这一类的商品参数（产地/保质期/材质，不分 SKU） | — | `数组` | 🔒 | ✅ | ✅ |

### spec-templates（2）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/spec-templates` | 规格模板 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/spec-templates` | 存为常用规格 | `SaveSpecTemplateReq` | `SpecTemplate` | 🔒 | ✅ | ✅ |

### spec-values（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/spec-values` | 在平台维度下加一个自有规格值 | — | `SpecValueAdded` | 🔒 | ✅ | ✅ |

### spu-std（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/spu-std` | 标准品搜索（建品用） | — | `数组` | 🔒 | ✅ | ✅ |

### staff（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/staff` | 员工列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/staff` | 加员工 | `AddStaffReq` | `MerchantStaff` | 🔒 | ✅ | ✅ |
| GET | `/biz/staff/logs` | 员工与授权变更记录 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/staff/status` | 停用/启用员工 | `SetStaffStatusReq` | `MerchantStaff` | 🔒 | ✅ | ✅ |
| POST | `/biz/staff/store` | 授权到店 | `GrantStoreReq` | `MerchantStaff` | 🔒 | ✅ | ✅ |

### store（41）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/store` | 店铺门面 | — | `StoreProfile` | 🔒 | ✅ | ✅ |
| POST | `/biz/store` | 保存店铺门面 | `SaveStoreReqBody` | `StoreProfile` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/freight-template` | 本店运费模板 | — | `StoreFreightTemplate` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/offline-sale` | 本店某天的线下卖出 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/offline-sale` | 记一笔线下卖出并过账 | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/offline-sale/{docNo}/revoke` | 撤销一笔线下卖出（开退回入库单） | — | — | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/sell-rules` | 本店线上可售规则 | — | `数组` | 🔒 | ✅ | ✅ |
| PUT | `/biz/store/{storeNo}/sell-rules` | 存一条线上可售规则并重算 | — | `SellRule` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/ship-setting` | 发货设置 | — | `ShipSetting` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/stock-alignment` | 期初对齐清单：实存与商城库存逐件对照 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}` | 查询期初对齐批次结果 | — | `StockAlignmentBatch` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm` | 确认期初对齐批次 | — | `StockAlignmentBatch` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/stock-alignment/confirm` | 确认期初对齐（以商城为准 / 已实地盘点） | — | — | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/stock-alignment/preview` | 预览期初对齐批次 | — | `StockAlignmentBatch` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/stock-overview` | 库存与线上可售总览 | — | `StockOverview` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/{storeNo}/stock-overview/batch` | 批量库存与线上可售总览 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/stock-reconcile/records` | 库存同步操作记录 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/{storeNo}/stock-sync` | 本店库存同步状态 | — | `StockSyncState` | 🔒 | ✅ | ✅ |
| PUT | `/biz/store/{storeNo}/stock-sync` | 开 / 关本店库存同步（要先期初对齐） | — | `StockSyncState` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/announcement` | 只改公告（含有效期，可同时发到别的门店） | — | `StoreProfile` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/announcement/recent/remove` | 从常用里删一条 | — | `StoreProfile` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/categories` | 本店经营类目 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/categories` | 整份替换本店经营类目 | `StoreCategoriesSaveReq` | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/chain-changes` | 门店入退换连锁（校验通过当场生效） | `ManagementChainChangeSubmitReq` | `BrandChange` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/chain-changes/check` | 门店入退换连锁影响检查（门店取 X-Store-No） | `ManagementChainCheckReq` | `BrandImpact` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/create` | 新建门店 | `StoreEditReq` | `Store` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/default` | 设为默认店 | `StoreRefReq` | `Store` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/fulfillment` | 门店送货方式 | — | `StoreFulfillment` | 🔒 | ✅ | ✅ |
| PUT | `/biz/store/fulfillment` | 保存门店送货方式 | `StoreFulfillmentSaveReq` | `StoreFulfillment` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/list` | 我的门店 | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/pay-setting` | 本店收款方式（线下收款 / 货到付款） | — | `StorePaySetting` | 🔒 | ✅ | ✅ |
| PUT | `/biz/store/pay-setting` | 开 / 关线下收款与货到付款（开线下要有有效营业执照） | `StorePaySettingReq` | `StorePaySetting` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/payment` | 换门店收款号 | `SetStorePaymentReq` | `Store` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/poster` | 分享海报 | — | `Poster` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/qrcode` | 店铺码 | — | `StoreQrcode` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/rename` | 改门店名与地址 | `StoreEditReq` | `Store` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/scope-preview` | 范围预览 | — | `ScopePreview` | 🔒 | ✅ | ✅ |
| GET | `/biz/store/share-kit` | 分享素材 | — | `ShareKit` | 🔒 | ✅ | ✅ |
| PUT | `/biz/store/ship-setting` | 改发货设置 | `SaveShipSettingReq` | `ShipSetting` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/slug` | 设门店代码（对外链接那一段） | `SetStoreSlugReq` | `Store` | 🔒 | ✅ | ✅ |
| POST | `/biz/store/status` | 停用/启用门店 | `SetStoreLifecycleReq` | `Store` | 🔒 | ✅ | ✅ |

### store-spec-dims（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/store-spec-dims` | 本店货架类目各自能用的规格 | — | `数组` | 🔒 | ✅ | ✅ |

### stored-value（23）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/stored-value/account-directory` | 门店储值顾客 | — | `SvAccountPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/accounts/{accountRef}` | 门店储值账户 | — | `SvAccount` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/brand-capability` | Brand readiness | — | `SvBrandCapability` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/consumptions` | Consume using existing consumer confirmation | `SvConsumptionSubmit` | `SvOperation` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/consumptions/order/{orderNo}/refund` | Return the full service payment to the original stored-value account | `SvConsumptionStoreQuery` | `SvServiceOrderRefund` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/consumptions/orders/{orderNo}` | Merchant original service status | — | `SvServiceView` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/consumptions/orders/{orderNo}/cancel` | Cancel original service without refund | `SvConsumptionStoreQuery` | `SvOperation` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/consumptions/preview` | Selected wallet service preview | `SvConsumptionCreate` | `SvConsumptionPreview` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/consumptions/resolve` | Resolve exact original preview without expired references | `SvConsumptionCreate` | `SvConsumptionResolution` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/context` | 储值上下文 | — | `SvContext` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/customer-candidates` | 查找可办理储值的会员 | — | `object` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/customer-selections` | 选用储值顾客 | `SvSelectCustomerReq` | `SvSelectedCustomer` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/governance-capability` | 储值管控能力 | — | `SvGovernanceCapability` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/issuer/configuration-versions` | 保存发行配置版本 | `IssuerVersionReq` | `IssuerView` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/plan-recharges` | 按方案办理储值 | `SvRechargeCreate` | `SvProgress` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/plan-recharges/{rechargeNo}` | 独立储值进度 | — | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/cancel` | 取消未收款储值 | `SvCancelReq` | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/receive` | 确认储值收款 | `SvReceive` | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/plan-recharges/{rechargeNo}/submit` | 提交储值实收 | `SvReceipt` | `SvProgress` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/plans` | 门店储值方案 | — | `SvPlanPage` | 🔒 | ✅ | ✅ |
| POST | `/biz/stored-value/plans` | 创建门店储值方案 | `SvPlanCreate` | `SvPlan` | 🔒 | ✅ | ✅ |
| GET | `/biz/stored-value/plans/{planNo}` | 储值方案详情 | — | `SvPlan` | 🔒 | ✅ | ✅ |
| PUT | `/biz/stored-value/plans/{planNo}/status` | 启停门店储值方案 | `SvPlanStatusReq` | `SvPlan` | 🔒 | ✅ | ✅ |

### stores（49）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/biz/stores/{no}/stored-value/store-summary` | mSvStoreSummary | — | `SvSummary` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{s}/operating-context` | 门店组织上下文 | — | `OperatingContext` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/members` | 在当前品牌或门店录入会员 | `ScopeMemberCreateReq` | `ScopeMemberSummary` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/activities` | 门店储值活动 | — | `SvGovernanceActivitiesPage` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/activities` | 保存储值活动草稿 | `SvGovernanceDraft` | `SvActivity` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/activities/{no}` | 储值活动详情 | — | `SvGovernanceDetail` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/activities/{no}/checks` | 检查储值活动 | `SvGovernanceCommand` | `SvActivityCheck` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/activities/{no}/copies` | 复制储值活动 | `SvGovernanceCommand` | `SvActivity` | 🔒 | ⬜ | ✅ |
| PUT | `/biz/stores/{store}/stored-value/activities/{no}/draft` | 修订储值活动草稿 | `SvGovernanceDraft` | `SvActivity` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/activities/{no}/stop-issuance` | 停止新发行 | `SvGovernanceCommand` | `SvSubmission` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/activities/{no}/submissions` | 提交储值活动 | `SvGovernanceCommand` | `SvSubmission` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/activity-context` | 储值活动门店市场上下文 | — | `SvGovernanceContext` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/activity-presets` | 可用储值活动类型 | — | `SvGovernancePresetsPage` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/activity-schedules` | 按门店时区换算活动日期 | — | `SvGovernanceSchedule` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/customer-candidates` | 品牌或单店会员候选 | — | `ScopeCandidatePage` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{store}/stored-value/customer-selections` | 识别当前运营范围会员 | `ScopeSelectCustomerReq` | `ScopeSelectedCustomer` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{store}/stored-value/effective-policy` | 门店有效策略 | — | `SvEffectivePolicy` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/appointment-slots` | 预约时段列表 | — | `数组` | 🔒 | ✅ | ✅ |
| POST | `/biz/stores/{storeNo}/appointment-slots` | 开预约时段 | — | `AppointmentSlot` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/entitlements` | 门店权益及来源时间片 | — | `MallStoreRights` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/features` | 门店功能的当前可用状态 | — | `MallStoreFeatures` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/fulfillment/{channel}/impact` | 关掉这一路会影响的在售商品 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims` | 平台商城：申报已转账 | `MallOfflineClaimRequest` | `MallOfflineClaim` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims` | 平台商城：本单的付款申报 | — | `数组` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence` | 平台商城：预留一个转账凭证位 | — | `MallEvidenceTicket` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content` | 平台商城：上传转账凭证图片 | — | `MallEvidenceUploaded` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions` | 平台商城：发出付款指引（幂等） | — | `MallOfflineInstructions` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions` | 平台商城：查看付款指引 | — | `MallOfflineInstructions` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/quotes` | 平台商城：线下转账报价 | `MallQuoteRequest` | `MallQuote` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/offline/upgrade-quotes` | 平台商城：线下套餐升级报价 | `MallUpgradeQuoteRequest` | `MallQuote` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/orders` | 平台商城：按报价下单 | `MallPlaceRequest` | `MallOrder` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/mall/orders` | 平台商城：本店的商城订单 | — | `数组` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/mall/orders/{orderNo}` | 平台商城：订单详情 | — | `MallOrderDetail` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/refund-previews` | 平台商城：组件退款预览 | `MallRefundSelection` | `MallRefundPreview` | 🔒 | ⬜ | ✅ |
| POST | `/biz/stores/{storeNo}/mall/orders/{orderNo}/refunds` | 平台商城：申请组件退款 | `MallRefundRequest` | `MallRefundResult` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/mall/products` | 平台商城：本店可买的商品 | — | `MallStorefront` | 🔒 | ⬜ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts` | Separate local and brand wallets | — | `数组` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records` | Current store records of selected wallet | — | `SvRecordPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}` | 查询本店原储值进度 | — | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}/cancel` | 取消本店未收款储值 | `SvCancelReq` | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/cancel-create` | 取消未明确创建的原充值命令 | `SvRechargeCreate` | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/confirm-offline` | 确认商家线下储值 | `SvRechargeCreate` | `SvProgress` | 🔒 | ✅ | ✅ |
| POST | `/biz/stores/{storeNo}/stored-value/issuer-recharges/resolve` | 查询原充值创建结果 | `SvRechargeCreate` | `SvRechargeResolve` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-records` | 门店储值收支 | — | `SvRecordPage` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/issuer-records/{recordNo}` | 储值收支详情 | — | `SvRecord` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/issuers` | 门店可用发行方 | — | `StoreIssuerOptions` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/stored-value/recharge-options` | 会员可用储值方案 | — | `SvIssuerRechargeOptions` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/{storeNo}/subscription` | 平台商城：查询本店订阅版本 | — | `MallSubscriptionVersion` | 🔒 | ✅ | ✅ |
| GET | `/biz/stores/mine` | 我能进的所有门店（按证照分组） | — | `数组` | 🔒 | ✅ | ✅ |

### upload（1）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/biz/upload/image` | 上传商品图 | `UploadImageReq` | `object` | 🔒 | ✅ | ✅ |

## 平台端 `/ops/**` · ops-web（运营）

共 **644** 个接口 ｜ 后端已实现 **412**（64%）｜ 前端在调 **459**

### aftersale（5）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/after-sales` | listAfterSales | — | `object` | — | ✅ | ✅ |
| POST | `/ops/after-sales/{afterSaleNo}/decide` | 平台介入裁决（`ARBITRATING` 的唯一出口） | — | `AfterSale` | — | ✅ | ✅ |
| POST | `/ops/after-sales/{afterSaleNo}/recover` | 仅恢复原执行，不确认资金成功、不新建退款 | — | `AfterSale` | — | ✅ | ✅ |
| GET | `/ops/after-sales/fast-refund-rule` | getFastRefundRule | — | `FastRefundRule` | — | ✅ | ✅ |
| POST | `/ops/after-sales/fast-refund-rule` | 售后规则（P-6.1.2）：金额上限 > 0、各时限 ≥ 1 | — | `FastRefundRule` | — | ✅ | ✅ |

### commerce（59）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/biz-mall/catalog` | 目录总览 | — | `MallCatalogOverview` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/categories` | 商品分类（扁平，按 level、sortOrder、编码） */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/categories` | 新建分类（expectedVersion=0） */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| PUT | `/ops/biz-mall/categories/{code}` | 改分类：上级 / 名称 / 图标 / 排序 / 启停 */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/claims` | 待审申报队列 */ | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/collectors` | offlineCollectors | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders` | 代客下单 */ | — | `MallOrderView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{order}/cash-receipts` | mallCashReceipts | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{order}/cash-refunds` | mallCashRefunds | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{order}/cash-refunds` | requestMallCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{order}/cash-refunds/{refund}/payout` | payoutMallCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{order}/cash-refunds/{refund}/recover` | recoverMallCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{order}/receipt-documentation` | offlineReceiptDocumentation | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{order}/receipt-documentation` | supplementOfflineReceipt | — | `MallOfflineActionView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{orderNo}/actions/{actionNo}` | Read the durable original outcome without replaying the command. */ | — | `object` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{orderNo}/claims` | 某订单的买家申报 */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/claims/{claimNo}/decline` | 拒绝申报：不等于无款，不释放占用 */ | — | `MallOfflineClaimView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/confirmations` | confirmOfflinePayment | — | `MallOfflineActionView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/evidence` | 预留一个运营凭证资产键 */ | — | `MallOfflineEvidenceTicket` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/evidence/content` | 上传凭证字节（image/jpeg 或 image/png，≤10MB | — | `MallOfflineEvidenceUploaded` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{orderNo}/evidence/url` | 读凭证（5 分钟签名地址） */ | — | `MallOfflineSignedRead` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/instructions` | 代客发出付款指引（幂等） */ | — | `MallOfflineInstructionsView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/orders/{orderNo}/instructions` | 读已发出的指引 | — | `MallOfflineInstructionsView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/recover` | Recover the original offline order workflow without replaying bank/release commands. */ | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/refunds/{refundNo}/payouts` | 线下退款实际出款确认 */ | — | `MallRefundView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/orders/{orderNo}/voids` | 对账作废：之后来款仍入账并走退款 */ | — | `MallOfflineActionView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/offline/profile` | 收款档案（按币种） | — | `object` | — | ⬜ | ⬜ |
| PUT | `/ops/biz-mall/offline/profile` | 配置收款档案：每次修改生成新版本，已发出的指引按原版本 */ | — | `MallOfflineCollectionTerms` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/offline/quotes` | 代客报价：买方为 STORE，发起人为真实运营 */ | — | `MallQuoteView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/orders` | 某门店的订单，按 orderNo 游标翻页 */ | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/orders/{orderNo}` | 订单详情：paymentStatus / fulfillmentStatus / refundStatus 三维独立 */ | — | `MallOrderDetailView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/orders/{orderNo}/recover` | 重试履约：重跑一次结算 / 开通 / 到期处理（后端幂等） | — | `MallOrderDetailView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/orders/{orderNo}/refunds/{refundNo}/approve` | 批准退款：绑定 reviewQuoteNo + approvalDigest，金额不超预览上限 */ | — | `MallRefundView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/orders/{orderNo}/refunds/{refundNo}/reject` | 拒绝退款：只改变审核请求 | — | `MallRefundView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/orders/{orderNo}/refunds/{refundNo}/review-quotes` | 退款审核报价：基于买家原请求摘要生成独立的 reviewQuoteNo */ | — | `MallRefundReviewQuoteView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/orders/{orderNo}/shipments` | shipMallOrder | — | `MallOrderDetailView` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/products` | 商品列表 */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/products` | 新建商品（expectedVersion=0） */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| PUT | `/ops/biz-mall/products/{productNo}` | 改商品 */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/products/{productNo}/skus` | 新建/编辑 SKU 草稿版本 */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| GET | `/ops/biz-mall/sku-versions/{versionNo}` | 读一个 SKU 版本 */ | — | `MallSkuVersionView` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/sku-versions/{versionNo}/publish` | 发布单个 SKU 版本 */ | — | `MallPublicationResult` | — | ⬜ | ⬜ |
| POST | `/ops/biz-mall/skus/{skuNo}/off-sale` | SKU 停售（不改写已落单的快照） */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| GET | `/ops/business-ends` | 业务端列表 */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/business-ends` | 保存业务端 | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| GET | `/ops/business-ends/deployment-options` | 部署验收清单（运营从这里选端，**不手填** client/route/acceptance） */ | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/business-types` | 经营类型列表 */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/business-types` | 新建经营类型：expectedVersion=0、enabled=false | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| PUT | `/ops/business-types/{typeCode}` | 改经营类型 | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| POST | `/ops/business-types/{typeCode}/plan-publications` | 行业发布：三档 + 候选 SKU 一起冻结 */ | — | `MallPublicationResult` | — | ⬜ | ⬜ |
| GET | `/ops/industry-plans` | Plan 定义（每个经营类型三条） */ | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/industry-plans/{planNo}/off-sale` | Plan 停售（不改写已落单的快照） */ | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| POST | `/ops/industry-plans/{planNo}/versions` | 新建/编辑 Plan 草稿版本 | — | `MallDraftSaveResult` | — | ⬜ | ⬜ |
| GET | `/ops/platform-mall/cash` | platformMallCash | — | `object` | — | ✅ | ✅ |
| GET | `/ops/platform-mall/claims` | platformMallClaims | — | `object` | — | ✅ | ✅ |
| GET | `/ops/platform-mall/orders` | platformMallOrders | — | `object` | — | ✅ | ✅ |
| GET | `/ops/stores/{storeNo}/subscription` | 门店权益来源与可访问时段 */ | — | `MallSubscriptionView` | — | ⬜ | ⬜ |
| POST | `/ops/stores/{storeNo}/subscription/grants` | 零金额独立端赠送（有期限 | — | `MallSubscriptionView` | — | ⬜ | ⬜ |
| POST | `/ops/stores/{storeNo}/subscription/sources/{sourceNo}/revoke` | 撤销零金额来源（付费来源必须走退款） */ | — | `MallSubscriptionView` | — | ⬜ | ⬜ |

### community（33）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/communities` | listCommunities | — | `object` | — | ✅ | ✅ |
| POST | `/ops/communities/{no}/archive` | archiveCommunity | — | `Community` | — | ⬜ | ✅ |
| POST | `/ops/communities/{no}/fence` | 覆盖围栏半径，米（P-2.1.3） | — | `Community` | — | ⬜ | ✅ |
| GET | `/ops/communities/{no}/fence-impact` | 改围栏之前先看影响：这个半径会圈进来多少条收货地址 | — | `FenceImpact` | — | ⬜ | ✅ |
| POST | `/ops/communities/{no}/open` | 开城/停城（P-2.1.2） | — | `Community` | — | ⬜ | ✅ |
| POST | `/ops/communities/{no}/region` | 把社区挂到行政区划下（ADR-013） | — | `Community` | — | ⬜ | ✅ |
| POST | `/ops/communities/{no}/unarchive` | unarchiveCommunity | — | `Community` | — | ⬜ | ✅ |
| GET | `/ops/communities/applies` | 提报队列 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/communities/apply/decide` | 裁决 | — | `CommunityApply` | — | ✅ | ✅ |
| POST | `/ops/communities/buildings` | 建一栋楼 | — | `Community` | — | ✅ | ✅ |
| GET | `/ops/communities/duplicates` | duplicateCommunities | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/communities/merge` | 合并：把 fromNo 并进 intoNo | — | `Community` | — | ✅ | ✅ |
| GET | `/ops/communities/near` | 一个坐标附近已开通的聚落，按距离升序 —— 裁决时查重用 */ | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/communities/open-map` | 把某个区划前缀下、**地图导入**的聚落批量开城 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/coverage/distribution` | 位置分布（P-2.1） | — | `CoverageDistribution` | — | ✅ | ✅ |
| GET | `/ops/coverage/distribution/communities` | 下钻：一个区县（6 位码）下的聚落明细，分页（区县本身也可能有几千个聚落） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/coverage/health` | 坐标健康度（P-2.1） | — | `CoverageHealth` | — | ✅ | ✅ |
| GET | `/ops/geo/places` | 固定地址库这一屏 | — | `GeoPlacePage` | — | ✅ | ✅ |
| POST | `/ops/geo/places/promote` | 把高频建筑沉淀成聚落（kind=BUILDING、source=MAP、默认 CLOSED） | — | `CommunityImportResult` | — | ✅ | ✅ |
| GET | `/ops/pickups` | listPickups | — | `object` | — | ✅ | ✅ |
| POST | `/ops/pickups` | 建自提点 | — | `PickupPoint` | — | ✅ | ✅ |
| POST | `/ops/pickups/{no}/archive` | archivePickup | — | `PickupPoint` | — | ⬜ | ✅ |
| POST | `/ops/pickups/{no}/decide` | 裁决商家自建的自提点（P1）：PENDING → ACTIVE / REJECTED | — | `PickupPoint` | — | ⬜ | ✅ |
| POST | `/ops/pickups/{no}/service-fee` | 履约服务费费率，万分比（P-2.2.4） | — | `PickupPoint` | — | ⬜ | ✅ |
| POST | `/ops/pickups/{no}/status` | 启停与迁移（P-2.2.2），非法迁移抛错 | — | `PickupPoint` | — | ⬜ | ✅ |
| POST | `/ops/pickups/{no}/unarchive` | unarchivePickup | — | `PickupPoint` | — | ⬜ | ✅ |
| GET | `/ops/pickups/risky` | 疑似职业化的临时自提点（P-2.2.5）：近 30 天承接次数 ≥ 阈值 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/regions` | 某区划的直接下级 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/regions` | 区划人工维护（新增 / 停用 / 改名） | — | `Region` | — | ✅ | ✅ |
| POST | `/ops/regions/{code}/rename` | 改名不动码，存量引用不受影响 */ | — | `Region` | — | ✅ | ✅ |
| POST | `/ops/regions/{code}/toggle` | 停用只影响新选择，存量商家的范围不动 | — | `Region` | — | ✅ | ✅ |
| GET | `/ops/regions/path` | 从省到自身的整条链路 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/regions/resolve` | 按提报单的地址与坐标推断该挂哪个街道 | — | `数组` | — | ✅ | ✅ |

### content（12）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/contents/posts` | listPosts | — | `object` | — | ✅ | ✅ |
| POST | `/ops/contents/posts/{postNo}/decide` | 裁决一条种草内容 | — | `Post` | — | ✅ | ✅ |
| POST | `/ops/contents/posts/batch-pass` | 批量通过 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/contents/questions` | listQuestions | — | `object` | — | ✅ | ✅ |
| POST | `/ops/contents/questions/{questionNo}/answer` | 回答 | — | `Question` | — | ✅ | ✅ |
| POST | `/ops/contents/questions/{questionNo}/hide` | 隐藏提问（如导流、辱骂） | — | `Question` | — | ✅ | ✅ |
| GET | `/ops/contents/rankings` | listRankings | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/contents/rankings` | 保存榜单 | — | `Ranking` | — | ✅ | ✅ |
| POST | `/ops/contents/rankings/{rankNo}/enabled` | setRankingEnabled | — | `Ranking` | — | ✅ | ✅ |
| GET | `/ops/materials` | listMaterials | — | `object` | — | ✅ | ✅ |
| POST | `/ops/materials` | 保存素材（P-15.1.1–15.1.4） | — | `Material` | — | ✅ | ✅ |
| POST | `/ops/materials/{no}/published` | setMaterialPublished | — | `Material` | — | ⬜ | ✅ |

### customer（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/brands` | opsBrands | — | `object` | — | ✅ | ✅ |
| GET | `/ops/chain` | opsChain | — | `object` | — | ✅ | ✅ |
| GET | `/ops/chain/stores` | opsChainStores | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/chains` | 连锁列表（替代已退役的 `/ops/customers/chains`） */ | — | `object` | — | ✅ | ✅ |
| GET | `/ops/customers/members` | platformMembers | — | `object` | — | ✅ | ✅ |
| GET | `/ops/customers/members/{personNo}` | platformMember | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/customers/user/stores` | customerRegistrationStores | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/customers/users` | customerRegistrations | — | `object` | — | ✅ | ✅ |

### dashboard（12）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/ops/auth/forgot` | 忘记密码：往登录名那个邮箱发一次性重置码 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/auth/login` | 登录 | — | `LoginResp` | — | ✅ | ⬜ |
| POST | `/ops/auth/login/verify` | 第二因子：用登录时发到邮箱的验证码换会话（`login` 返回 `challenge` 时才需要） */ | — | `LoginResp` | — | ✅ | ⬜ |
| GET | `/ops/auth/me` | 拿当前登录人的最新身份（`GET /ops/auth/me`） | — | `LoginResp` | — | ✅ | ⬜ |
| POST | `/ops/auth/reset` | 用邮件里的重置码设新密码 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/dashboard/funnel` | getAcquisitionFunnel | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/dashboard/kpi` | getDashboardKpi | — | `DashboardKpi` | — | ✅ | ✅ |
| GET | `/ops/dashboard/merchants` | 商家经营排行（P-16.1.2 / P-16.1.3）——大盘之下的第一层下钻 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/dashboard/stores` | 门店经营排行（门店③） | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/dashboard/trend` | getDashboardTrend | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/menu` | 当前登录人的**动态菜单**（`GET /ops/menu`） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/staffs/me/password` | 登录后改自己的密码（`POST /ops/staffs/me/password`） | — | `object` | — | ✅ | ✅ |

### finance（103）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/debts/{entityNo}` | 某商家的欠款余额与流水 */ | — | `MerchantDebt` | — | ✅ | ✅ |
| POST | `/ops/debts/{entityNo}/deposit-offset` | 这个动作不是自然幂等的：它算 min(欠款, 请求额, 保证金可用)， 点第二次时三个数都变小了，于是会接着扣，而每次单看都「算得对」 | — | `MerchantDebt` | — | ✅ | ✅ |
| GET | `/ops/finance/invoice-title` | 平台开票抬头 | — | `InvoiceTitle` | — | ⬜ | ✅ |
| POST | `/ops/finance/invoice-title` | 公司全称与税号必填 —— 缺了供应商开不出票，存下去只会让人以为已经配好了 | — | `InvoiceTitle` | — | ⬜ | ✅ |
| GET | `/ops/finance/invoices` | listInvoiceRequests | — | `object` | — | ✅ | ✅ |
| POST | `/ops/finance/invoices/{invoiceNo}/issue` | 开票 | — | `InvoiceRequest` | — | ✅ | ✅ |
| POST | `/ops/finance/invoices/{invoiceNo}/reject` | rejectInvoice | — | `InvoiceRequest` | — | ✅ | ✅ |
| GET | `/ops/finance/tax-rule` | getTaxRule | — | `TaxRule` | — | ⬜ | ✅ |
| PUT | `/ops/finance/tax-rule` | 个税代扣规则 | — | `TaxRule` | — | ⬜ | ✅ |
| GET | `/ops/invoice-requests` | listBuyerInvoiceRequests | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/invoice-requests/{requestNo}/issued` | markBuyerInvoiceIssued | — | `BuyerInvoiceRequest` | — | ✅ | ⬜ |
| POST | `/ops/invoice-requests/{requestNo}/reject` | rejectBuyerInvoiceRequest | — | `BuyerInvoiceRequest` | — | ✅ | ⬜ |
| GET | `/ops/payables` | listPayables | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/payables/{settleNo}/confirm` | 确认对账：双方认了这个数 | — | `Settlement` | — | ⬜ | ⬜ |
| POST | `/ops/payables/{settleNo}/no-invoice` | 标记无票供应商：**不进发票流程，但要在应付列表上标出来** —— 让财务付款前就看见 */ | — | `Settlement` | — | ⬜ | ⬜ |
| POST | `/ops/payables/{settleNo}/paid` | 登记已付款 | — | `Settlement` | — | ⬜ | ⬜ |
| POST | `/ops/payables/bank-flows/import` | 导入银行流水（TDD §10） | — | `BankFlowImportResult` | — | ⬜ | ⬜ |
| GET | `/ops/payables/payout-list` | 付款清单（P2） | — | `PayoutList` | — | ⬜ | ⬜ |
| GET | `/ops/payout-accounts` | listPayoutAccounts | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/payout-accounts/{accountNo}/audit` | 审核 | — | `PayoutAccount` | — | ✅ | ⬜ |
| GET | `/ops/payouts` | listPayouts | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/payouts/{payoutNo}/fail` | 打款失败或退回 | — | `Payout` | — | ⬜ | ✅ |
| POST | `/ops/payouts/{payoutNo}/paid` | 登记凭证 | — | `Payout` | — | ⬜ | ✅ |
| GET | `/ops/points/account` | pointsAccount | — | `PointsAccountView` | — | ⬜ | ✅ |
| POST | `/ops/points/account-freeze` | freezePointsAccount | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/accounts` | pointsAccounts | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/points/adjustment-review` | reviewPointsAdjustment | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/adjustments` | pointsAdjustments | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/points/adjustments` | submitPointsAdjustment | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/agreements` | pointsAgreements | — | `PointsAgreementPage` | — | ⬜ | ✅ |
| GET | `/ops/points/earning-context` | pointsEarningContext | — | `EarningContext` | — | ⬜ | ✅ |
| POST | `/ops/points/earning-preview` | previewPointsEarning | — | `EarningCalculation` | — | ⬜ | ✅ |
| GET | `/ops/points/earning-rule-history` | pointsEarningHistory | — | `数组` | — | ⬜ | ✅ |
| GET | `/ops/points/earning-rules` | pointsEarningRules | — | `EarningRulePage` | — | ⬜ | ✅ |
| POST | `/ops/points/earning-rules` | changePointsEarningRule | — | `EarningRule` | — | ⬜ | ✅ |
| GET | `/ops/points/entries` | pointsEntries | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/points/event-retry` | retryPointsEvent | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/events` | pointsEvents | — | `PointsEventPage` | — | ⬜ | ✅ |
| GET | `/ops/points/fallback-rule` | pointsFallback | — | `PointsFallback` | — | ⬜ | ✅ |
| POST | `/ops/points/fallback-rule` | savePointsFallback | — | `PointsChangeResult` | — | ⬜ | ✅ |
| GET | `/ops/points/flows` | pointsFlows | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/funds` | pointsFunds | — | `PointsFundsView` | — | ⬜ | ✅ |
| POST | `/ops/points/funds-recovery` | recoverPointsFunds | — | `PointsRecoveryExecution` | — | ⬜ | ✅ |
| GET | `/ops/points/order-earning` | pointsOrderEarning | — | `OrderEarningInspection` | — | ⬜ | ✅ |
| GET | `/ops/points/order-integration` | orderPointsIntegration | — | `OrderPointsIntegrationPolicy` | — | ✅ | ✅ |
| POST | `/ops/points/order-integration` | 版本化接线变更，操作人和审计时间由服务端取得 | — | `OrderPointsIntegrationPolicy` | — | ✅ | ✅ |
| GET | `/ops/points/order-integration/inspection` | inspectOrderPoints | — | `OrderPointsInspection` | — | ✅ | ✅ |
| GET | `/ops/points/order-integration/obligations` | 订单积分动态接线策略，门店和支付场景精确查询 | — | `OrderPointsStoreObligations` | — | ✅ | ✅ |
| POST | `/ops/points/order-integration/refunds/{afterSaleNo}/close` | closeOrderPointsRefund | — | `OrderPointsRefundActionResult` | — | ✅ | ⬜ |
| POST | `/ops/points/order-integration/refunds/{afterSaleNo}/retry` | retryOrderPointsRefund | — | `OrderPointsRefundActionResult` | — | ✅ | ⬜ |
| GET | `/ops/points/order-integration/refunds/manual` | manualOrderPointsRefunds | — | `OrderPointsManualRefundPage` | — | ✅ | ✅ |
| GET | `/ops/points/overview` | 积分资金总览 | — | `PointsOverview` | — | ⬜ | ✅ |
| POST | `/ops/points/plan-cancel` | cancelPointsPeriod | — | `PointsOperation` | — | ⬜ | ✅ |
| POST | `/ops/points/plan-generate` | generatePointsPeriods | — | `PointsOperation` | — | ⬜ | ✅ |
| POST | `/ops/points/plan-receipt` | declarePointsReceipt | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/plans` | pointsPlans | — | `PointsPlanPage` | — | ⬜ | ✅ |
| POST | `/ops/points/plans` | savePointsPlan | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/position` | pointsPosition | — | `PointsPositionView` | — | ⬜ | ✅ |
| POST | `/ops/points/receivable-recovery` | preparePointsReceivable | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/receivables` | 门店应收分页 | — | `PointsReceivablePage` | — | ⬜ | ✅ |
| POST | `/ops/points/reconcile` | reconcilePoints | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/reconciliation` | pointsReconciliation | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/refund` | pointsRefund | — | `PointsRefundView` | — | ⬜ | ✅ |
| POST | `/ops/points/refund-revise` | revisePointsRefund | — | `PointsOperation` | — | ⬜ | ✅ |
| POST | `/ops/points/request-review` | reviewPointsRequest | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/requests` | pointsRequests | — | `PointsRequestPage` | — | ⬜ | ✅ |
| POST | `/ops/points/requests` | submitPointsRequest | — | `PointsOperation` | — | ⬜ | ✅ |
| POST | `/ops/points/statement-change` | changePointsStatement | — | `PointsOperation` | — | ⬜ | ✅ |
| POST | `/ops/points/statement-draft` | draftPointsStatements | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/statements` | pointsStatements | — | `PointsStatementPage` | — | ⬜ | ✅ |
| GET | `/ops/points/stats` | pointsStats | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/stats-period` | pointsPeriodStats | — | `PointsStatsPeriod` | — | ⬜ | ✅ |
| POST | `/ops/points/stats-rebuild` | rebuildPointsStats | — | `PointsOperation` | — | ⬜ | ✅ |
| GET | `/ops/points/switches` | pointsSwitches | — | `PointsSwitchPage` | — | ⬜ | ✅ |
| POST | `/ops/points/switches` | changePointsSwitch | — | `PointsChangeResult` | — | ⬜ | ✅ |
| GET | `/ops/points/terms` | pointsTerms | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/points/terms` | publishPointsTerms | — | `PointsChangeResult` | — | ⬜ | ✅ |
| GET | `/ops/points/transactions` | pointsTransactions | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/points/transactions/{voucherNo}` | pointsTransaction | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/points/type-name` | renamePointsType | — | `PointsChangeResult` | — | ⬜ | ✅ |
| POST | `/ops/points/type-state` | transitionPointsType | — | `PointsChangeResult` | — | ⬜ | ✅ |
| GET | `/ops/points/types` | pointsTypes | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/points/types` | createPointsType | — | `PointsChangeResult` | — | ⬜ | ✅ |
| GET | `/ops/points/vouchers` | pointsVouchers | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/points/withdrawal-execute` | executePointsWithdrawal | — | `PointsExecution` | — | ⬜ | ✅ |
| GET | `/ops/purchase-invoices` | listPurchaseInvoices | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/purchase-invoices/{invoiceNo}/reject` | rejectPurchaseInvoice | — | `PurchaseInvoice` | — | ⬜ | ⬜ |
| POST | `/ops/purchase-invoices/{invoiceNo}/verify` | verifyPurchaseInvoice | — | `PurchaseInvoice` | — | ⬜ | ⬜ |
| GET | `/ops/refund-split-backs` | 待回退分账的售后单（P-12.1.5 / E4）：售后裁决打的 `refundSplitPending` 标记 | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/refund-split-backs/{asNo}/execute` | 执行退款回退分账，**执行后清除该售后单的标记**，否则队列永远消不掉 | — | `AfterSale` | — | ⬜ | ✅ |
| GET | `/ops/settle-batches` | 账期批次列表 | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/settle-batches/{batchNo}/approve` | 人工放行一批 | — | `SettleBatch` | — | ⬜ | ✅ |
| POST | `/ops/settle-batches/{batchNo}/hold` | 继续挂起 | — | `SettleBatch` | — | ⬜ | ✅ |
| POST | `/ops/settle-batches/{batchNo}/release` | **放款**（V391）：RECONCILED → RELEASED，按收款号生成放款记录 | — | `数组` | — | ⬜ | ✅ |
| GET | `/ops/settle-stats` | listSettleStats | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/settle/fee-rules` | 全部费率版本，含历史 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/settle/fee-rules` | 新增一个费率版本 | — | `FeeRuleVersion` | — | ✅ | ✅ |
| GET | `/ops/settle/fee-rules/effective` | 某时刻实际生效的四格费率 | — | `EffectiveFeeRates` | — | ✅ | ✅ |
| GET | `/ops/settle/pay-channels` | 支付通道设置 + 每个通道的费率版本 | — | `数组` | — | ⬜ | ✅ |
| PUT | `/ops/settle/pay-channels/{channel}` | 改通道的开关与结算属性 | — | `PayChannelSetting` | — | ⬜ | ✅ |
| POST | `/ops/settle/pay-channels/{channel}/rates` | 加一版通道费率 | — | `PayChannelRateVersion` | — | ⬜ | ✅ |
| GET | `/ops/settlements` | listSettlements | — | `object` | — | ⬜ | ✅ |
| GET | `/ops/split-records` | listSplitRecords | — | `object` | — | ⬜ | ✅ |

### fulfillment（18）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/freight-templates` | `showArchived` 为真时连归档的一起返回（G1：归档不是删除，得看得见） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/freight-templates` | 新建/保存运费模板（含超区规则） | — | `FreightTemplate` | — | ✅ | ✅ |
| POST | `/ops/freight-templates/{templateNo}/archive` | archiveFreightTemplate | — | `FreightTemplate` | — | ✅ | ✅ |
| POST | `/ops/freight-templates/{templateNo}/unarchive` | unarchiveFreightTemplate | — | `FreightTemplate` | — | ✅ | ✅ |
| POST | `/ops/freight-templates/draft` | 按发货城市从快递100 报价生成模板草稿（31 省 × 2 个重量的查价） | — | `FreightDraft` | — | ✅ | ✅ |
| GET | `/ops/fulfillment/batches` | listArrivalBatches | — | `object` | — | ✅ | ✅ |
| POST | `/ops/fulfillment/batches/{batchNo}/status` | 批次推进（计划→已发车→已到货→已签收），跳步抛错 | — | `ArrivalBatch` | — | ✅ | ✅ |
| GET | `/ops/fulfillment/carriers` | listCarriers | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/fulfillment/carriers/{carrier}` | 保存一家运力的接入配置 | — | `CarrierConfig` | — | ✅ | ✅ |
| POST | `/ops/fulfillment/carriers/{carrier}/enabled` | 启停一家运力 | — | `CarrierConfig` | — | ✅ | ✅ |
| GET | `/ops/fulfillment/overdue-rule` | getOverdueRule | — | `OverdueRule` | — | ✅ | ✅ |
| POST | `/ops/fulfillment/overdue-rule` | 逾期规则（P-5.1.4） | — | `OverdueRule` | — | ✅ | ✅ |
| GET | `/ops/fulfillment/redeem` | 核销监控与逾期看板（P-5.1.3） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/fulfillment/sorting` | 按自提点汇总分拣（P-5.1.2） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/logistics/channels` | 物流渠道总览（O4） | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/shipments` | listShipments | — | `object` | — | ✅ | ✅ |
| POST | `/ops/shipments/{shipmentNo}/replay` | 重放（TDD-物流模块 O3）：重新订阅（可点名渠道）或重新换微信 token | — | `object` | — | ✅ | ✅ |
| POST | `/ops/shipments/{shipmentNo}/waybill` | 换运单号（录错了、或承运商重新出单） | — | `Shipment` | — | ✅ | ✅ |

### group（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/demands` | listDemands | — | `object` | — | ✅ | ✅ |
| POST | `/ops/demands/{demandNo}/quotes` | 人肉指派商家报价（P-8.2.2，初期靠运营撮合） | — | `Quote` | — | ✅ | ✅ |
| GET | `/ops/groups` | listGroupCampaigns | — | `object` | — | ✅ | ✅ |
| POST | `/ops/groups/{no}/audit` | 团模板审核（P-8.1.1）：起团人数 ≥2、团购价必须低于原价 | — | `GroupCampaign` | — | ⬜ | ✅ |
| POST | `/ops/groups/{no}/status` | setGroupStatus | — | `GroupCampaign` | — | ⬜ | ✅ |
| GET | `/ops/quotes` | listQuotes | — | `object` | — | ✅ | ✅ |
| POST | `/ops/quotes/{no}/breach` | 标记毁约（P-8.2.5）：累计进商家信用档案 | — | `Quote` | — | ⬜ | ✅ |
| POST | `/ops/quotes/{no}/price` | 改价（P-8.2.4）：留痕并公示，超过阈值禁止再改 | — | `Quote` | — | ⬜ | ✅ |

### growth（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/attribution-rule` | getAttributionRule | — | `AttributionRule` | — | ✅ | ✅ |
| POST | `/ops/attribution-rule` | 归因规则（P-9.1.1/9.1.2/9.1.5） | — | `AttributionRule` | — | ✅ | ✅ |
| GET | `/ops/attribution-traces` | 归因链路查询与审计（P-9.1.3） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/fission-campaigns` | listFissionCampaigns | — | `object` | — | ✅ | ✅ |
| POST | `/ops/fission-campaigns` | 邀请有礼（P-9.2.1） | — | `FissionCampaign` | — | ✅ | ✅ |
| POST | `/ops/fission-campaigns/{no}/enabled` | setFissionEnabled | — | `FissionCampaign` | — | ⬜ | ✅ |

### iam（30）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/audit-log` | 审计日志（P-1.1.4） | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/biz-role-template/audit` | templateAudit | — | `object` | — | ✅ | ✅ |
| PUT | `/ops/biz-role-template/availability` | setAvailability | — | `object` | — | ✅ | ✅ |
| POST | `/ops/biz-role-template/draft` | saveTemplate | — | `object` | — | ✅ | ✅ |
| GET | `/ops/biz-role-template/history` | templateHistory | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/biz-role-template/publish` | publishTemplate | — | `object` | — | ✅ | ✅ |
| GET | `/ops/biz-role-templates` | 平台预置的 B 端角色（不含 OWNER）与可授的权限码表（`GET /ops/biz-roles`） | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/biz-role/points` | 整体替换一个预置 B 端角色的权限码（`PUT /ops/biz-role/points`） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/biz-roles` | listBizRoles | — | `object` | — | ✅ | ✅ |
| POST | `/ops/perm/function/move` | 菜单调序：同级内上移/下移 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/perm/functions` | 功能与功能点全集 —— 权限树的数据源 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/perm/functions/reorder` | 整段重排（拖动用）：传该父级下的**完整顺序** | — | `object` | — | ✅ | ✅ |
| POST | `/ops/perm/point/move` | movePermPoint | — | `object` | — | ✅ | ✅ |
| POST | `/ops/perm/points/reorder` | reorderPermPoints | — | `object` | — | ✅ | ✅ |
| POST | `/ops/perm/role/delete` | 删角色 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/perm/role/force-logout` | **强制该角色的成员重新登录**（紧急撤回） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/perm/role/points` | 某个角色已勾的功能点码 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/perm/role/points` | 改角色的功能点 | — | `RoleDef` | — | ✅ | ✅ |
| POST | `/ops/perm/role/rename` | 改角色展示名 | — | `RoleDef` | — | ✅ | ✅ |
| GET | `/ops/perm/roles` | listRoles | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/perm/roles` | createRole | — | `RoleDef` | — | ✅ | ✅ |
| POST | `/ops/staff/enabled` | 停用/启用（软删除语义，不删账号 —— 审计要能追溯到人） | — | `Staff` | — | ✅ | ⬜ |
| POST | `/ops/staff/roles` | 改角色（**多角色**） | — | `Staff` | — | ✅ | ⬜ |
| POST | `/ops/staff/scope` | 数据域授权（P-1.1.3） | — | `Staff` | — | ✅ | ⬜ |
| POST | `/ops/staff/second-factor-exempt` | 免二次验证白名单（`POST /ops/staff/second-factor-exempt`） | — | `Staff` | — | ✅ | ⬜ |
| GET | `/ops/staffs` | listStaffs | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/staffs` | 新建员工 | — | `CreatedStaff` | — | ✅ | ⬜ |
| GET | `/ops/staffs/me/api-keys` | 查询本人的 API 密钥元数据 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/staffs/me/api-keys` | 绑定本机生成的密钥摘要 | `RegisterOpsApiKey` | `MyOpsApiKey` | — | ✅ | ✅ |
| POST | `/ops/staffs/me/api-keys/{keyNo}/revoke` | 撤销本人持有的 API 密钥 | — | `object` | — | ✅ | ⬜ |

### inventory（14）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/inventory/balances` | **某一个商家**的库存待办（健康度页点进一行之后看的） | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/inventory/credentials` | 某个商家发过哪些开放对接的钥匙 | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/inventory/credentials` | 签发 | — | `InvCredentialIssued` | — | ✅ | ⬜ |
| POST | `/ops/inventory/credentials/{credentialId}/revoke` | 吊销 | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/inventory/health` | 库存健康度：负库存 / 零库存仍在架 / 长期未动销 | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/inventory/ledger` | 商家台账（只读） | — | `InvLedgerPage` | — | ✅ | ⬜ |
| GET | `/ops/inventory/link-health` | 投影链路健康度（M3） | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/inventory/merchant-digest` | 单商家进销存概况（M5） | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/inventory/order-trace` | Whole reservation → issue → return chain for a parent order. */ | — | `InvOrderTrace` | — | ✅ | ⬜ |
| GET | `/ops/inventory/policy` | 进销存平台规则（M7） | — | `InvPolicy` | — | ✅ | ⬜ |
| POST | `/ops/inventory/policy` | saveInvPolicy | — | `InvPolicy` | — | ✅ | ⬜ |
| GET | `/ops/inventory/recon` | 库存对差 | — | `InvReconReport` | — | ✅ | ⬜ |
| POST | `/ops/inventory/repair-projection` | 手动补投影（M2） | — | `InvRepairResult` | — | ✅ | ⬜ |
| POST | `/ops/merchant/{entityNo}/stock-doubt` | 库存存疑打标（M2） | — | `object` | — | ✅ | ⬜ |

### invoice（16）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/invoice-channel-accounts` | 营业人在本环境的开票通道账户与使用中的路由 */ | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/invoice-channel-accounts` | 代建通道账户 | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/invoice-channel-accounts/{accountNo}/credentials` | 代录凭据（finance:invoice:credential） | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/invoice-channel-requests` | 开通代办队列（未完成的排前面），按运营数据范围过滤 */ | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/invoice-channel-requests/{requestNo}/claims` | 认领代办：SUBMITTED → PROCESSING */ | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/invoice-channel-requests/{requestNo}/rejection` | 驳回代办 | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/invoice-channel-routes/activations` | 把已核验账户设为使用中 */ | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/sales-invoice-sellers` | eInvoiceSellers | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/sales-invoice-sellers/{entityNo}/provider-ranges` | 代商家向加值中心领号段 | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/sales-invoice-sellers/{entityNo}/provider-verifications` | 代商家核验加值中心账号 | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/sales-invoice-sellers/{entityNo}/ranges` | 营业人的号段 | — | `数组` | — | ✅ | ⬜ |
| PUT | `/ops/sales-invoice-sellers/{entityNo}/ranges/{rangeNo}/store` | 把没用过的主体共用号段（\"*\"）改派到某家店 */ | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/sales-invoice-transmissions` | eInvoiceTransmissions | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/sales-invoices` | eInvoices | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/sales-invoices/{invoiceNo}/provider-checks` | 代商家向服务商查单并对账 */ | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/sales-invoices/{invoiceNo}/retransmissions` | 代商家重传待人工处理的上传 */ | — | `object` | — | ✅ | ⬜ |

### job（7）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/jobs` | 任务清单：定义与当前状态**已在后端合成一行** | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/jobs/{name}` | getJob | — | `JobRow` | — | ✅ | ⬜ |
| PUT | `/ops/jobs/{name}/cron` | 改频率 | — | `JobRow` | — | ✅ | ⬜ |
| POST | `/ops/jobs/{name}/disable` | 关 | — | `JobRow` | — | ✅ | ⬜ |
| POST | `/ops/jobs/{name}/enable` | 开 | — | `JobRow` | — | ✅ | ⬜ |
| GET | `/ops/jobs/{name}/logs` | 执行日志，倒序 | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/jobs/{name}/trigger` | 立即执行一次 | — | `JobRow` | — | ✅ | ⬜ |

### marketing（23）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/campaigns` | **商家自建的店铺活动**（平台治理视角） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/campaigns/{no}/archive` | archiveCampaign | — | `MerchantCampaign` | — | ⬜ | ✅ |
| POST | `/ops/campaigns/{no}/toggle` | 停用 / 启用商家活动（矩阵 §2.3） | — | `MerchantCampaign` | — | ⬜ | ✅ |
| POST | `/ops/campaigns/{no}/unarchive` | unarchiveCampaign | — | `MerchantCampaign` | — | ⬜ | ✅ |
| GET | `/ops/content-slots` | listContentSlots | — | `object` | — | ✅ | ✅ |
| POST | `/ops/content-slots` | 建 / 改内容位 | — | `ContentSlot` | — | ✅ | ✅ |
| POST | `/ops/content-slots/{no}/archive` | archiveSlot | — | `ContentSlot` | — | ⬜ | ✅ |
| POST | `/ops/content-slots/{no}/enabled` | setSlotEnabled | — | `ContentSlot` | — | ⬜ | ✅ |
| POST | `/ops/content-slots/{no}/schedule` | 定时上下线：下线必须晚于上线 | — | `ContentSlot` | — | ⬜ | ✅ |
| POST | `/ops/content-slots/{no}/unarchive` | unarchiveSlot | — | `ContentSlot` | — | ⬜ | ✅ |
| GET | `/ops/coupon-issues` | listCouponIssues | — | `object` | — | ✅ | ✅ |
| GET | `/ops/coupons` | listCoupons | — | `object` | — | ✅ | ✅ |
| POST | `/ops/coupons` | 建券 / 改券（TDD-营销预算前置） | — | `Coupon` | — | ✅ | ✅ |
| POST | `/ops/coupons/{couponNo}/issue` | 主动发券（P-7.1.2） | — | `CouponIssue` | — | ✅ | ✅ |
| POST | `/ops/coupons/{no}/archive` | archiveCoupon | — | `Coupon` | — | ⬜ | ✅ |
| POST | `/ops/coupons/{no}/budget` | 调预算（P-7.1.3） | — | `Coupon` | — | ⬜ | ✅ |
| POST | `/ops/coupons/{no}/status` | 改券状态（暂停 / 恢复 / 结束） | — | `Coupon` | — | ⬜ | ✅ |
| POST | `/ops/coupons/{no}/unarchive` | unarchiveCoupon | — | `Coupon` | — | ⬜ | ✅ |
| GET | `/ops/marketing/member-cards` | listMemberCards | — | `object` | — | ⬜ | ✅ |
| POST | `/ops/marketing/member-cards` | 保存会员卡 | — | `MemberCard` | — | ⬜ | ✅ |
| POST | `/ops/marketing/member-cards/{cardNo}/archive` | 归档 | — | `MemberCard` | — | ⬜ | ✅ |
| POST | `/ops/marketing/member-cards/{cardNo}/status` | 状态推进（草稿→启用⇄暂停→停售），非法迁移抛错 | — | `MemberCard` | — | ⬜ | ✅ |
| POST | `/ops/marketing/member-cards/{cardNo}/unarchive` | unarchiveMemberCard | — | `MemberCard` | — | ⬜ | ✅ |

### member（13）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/members` | 跨商家会员名单 | — | `OpsPerson` | — | ✅ | ✅ |
| GET | `/ops/members/level-policy` | 会员分层口径 | — | `MemberLevelPolicy` | — | ✅ | ✅ |
| POST | `/ops/members/level-policy` | 改分层口径 | — | `MemberLevelPolicy` | — | ✅ | ✅ |
| GET | `/ops/members/reach-stats` | 触达量与退订率，**按退订率倒序** —— 发得多不是成绩，发到有人关掉才是问题 */ | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/persons/{personNo}` | 人档：他是哪几家店的会员 —— 这正是人档存在的理由 */ | — | `object` | — | ✅ | ✅ |
| POST | `/ops/persons/{personNo}/reveal-phone` | 查看完整手机号（申诉处置） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/promotion/activities` | 全平台活动（新模型）：归属、受众、限量 */ | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/promotion/activities/{activityNo}/stop` | 强制停止一个活动 | — | `OpsPromoActivity` | — | ✅ | ✅ |
| GET | `/ops/promotion/coupons` | 全平台券（新模型）：归属、敞口、异常标记 */ | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/promotion/enrollments/{enrollmentNo}/review` | 通过 / 驳回 | — | `OpsEnrollment` | — | ✅ | ✅ |
| GET | `/ops/promotion/platform-activities` | 平台活动（s29）：全部，含草稿，带审核计数与预算占用 */ | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/promotion/platform-activities` | 建 / 改平台活动 | — | `OpsPlatformActivity` | — | ✅ | ✅ |
| GET | `/ops/promotion/platform-activities/{activityNo}/enrollments` | 一个平台活动的报名（s30） | — | `数组` | — | ✅ | ✅ |

### merchant（71）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/admission/deposits/{merchantNo}` | merchantDeposit | — | `MerchantDeposit` | — | ✅ | ✅ |
| GET | `/ops/admission/deposits/{merchantNo}/txns` | depositTxns | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/admission/deposits/{merchantNo}/txns` | 这张流水表只增不改、金额又是运营当场填的 —— 重复提交会实打实记两笔，而后端漏传时直接 400（不静默放行） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/admission/pay-quotas/{merchantNo}` | 当前收款额度 | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/admission/pay-quotas/{merchantNo}` | 设置收款额度上限 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/admission/policies` | 三档准入策略 | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/admission/policies/{legalForm}` | updateAdmissionPolicy | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchant` | getMerchant | — | `Merchant` | — | ✅ | ✅ |
| GET | `/ops/merchant-plan-purchases/{e}` | Authorized operator page; orderNo cursor, limit1..100. No legacy100-row fallback. */ | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{e}/{o}` | entityPlanPurchase | — | `EntityPlanPurchase` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/cancel` | cancelEntityPlanPurchase | — | `EntityPlanPurchase` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/confirm` | confirmEntityPlanPurchase | — | `EntityPlanAction` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/decline` | declineEntityPlanPurchase | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/evidence` | reserveEntityPlanEvidence | — | `EntityPlanEvidenceTicket` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/evidence/content` | uploadEntityPlanEvidence | — | `EntityPlanEvidenceTicket` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{e}/{o}/evidence/url` | entityPlanEvidenceUrl | — | `EntityPlanSignedRead` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/recover` | recoverEntityPlanPurchase | — | `EntityPlanPurchase` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{e}/{o}/refund-review` | entityPlanRefundReview | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/{o}/refund-review` | closeEntityPlanRefundReview | — | `object` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{e}/assistance-context` | entityPlanAssistanceContext | — | `EntityAssistanceContext` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{e}/assisted` | assistedEntityPlanPurchase | — | `EntityPlanPurchase` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{e}/offers` | entityPlanOffers | — | `数组` | — | ⬜ | ⬜ |
| PUT | `/ops/merchant-plan-purchases/{e}/offers` | saveEntityPlanOffer | — | `EntityPlanOffer` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{entity}/{order}/cash-receipts` | entityCashReceipts | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plan-purchases/{entity}/{order}/cash-refunds` | entityCashRefunds | — | `数组` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{entity}/{order}/cash-refunds` | requestEntityCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{entity}/{order}/cash-refunds/{refund}/payout` | payoutEntityCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| POST | `/ops/merchant-plan-purchases/{entity}/{order}/cash-refunds/{refund}/recover` | recoverEntityCashRefund | — | `CashRefund` | — | ⬜ | ⬜ |
| GET | `/ops/merchant-plans` | 到期与降级看板 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/merchant-plans/{merchantNo}/grant` | 授予 / 延长 | — | `MerchantPlanRow` | — | ✅ | ✅ |
| PUT | `/ops/merchant-plans/{merchantNo}/quota` | 单商家额度覆盖 | — | `MerchantPlanRow` | — | ✅ | ✅ |
| GET | `/ops/merchant-plans/upgrade-signals` | 升档信号：一个人名下多个主体 = 他已经在多店经营，只是绕过了额度 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/merchant/{entityNo}/nudge` | 主动触达商家（M2） | — | `MerchantNudgeResult` | — | ✅ | ⬜ |
| GET | `/ops/merchant/{merchantNo}/pay-service` | payServiceStatus | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/merchant/{merchantNo}/pay-service/apply` | 为主体申请支付服务（TDD-运营端申请支付服务）：在独立支付服务 near-pay 建平台商户、来源链接与门店关联 | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/merchant/apply/{applyNo}/accept` | 受理：告诉商家「有人在看了」 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/merchant/apply/{applyNo}/audit` | 审核 | — | `MerchantApply` | — | ✅ | ✅ |
| GET | `/ops/merchant/apply/search` | 入驻申请检索 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/merchant/archive` | archiveMerchant | — | `Merchant` | — | ✅ | ✅ |
| PUT | `/ops/merchant/auth-codes` | 全量覆盖经营授权码 | — | `AuthCodeSetResult` | — | ✅ | ✅ |
| GET | `/ops/merchant/fulfillment` | 商家履约配置（方案 v4，**只读**）：门店 × 送货方式矩阵 | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/merchant/funds-mode` | 改资金路径 | — | `Merchant` | — | ✅ | ✅ |
| GET | `/ops/merchant/qualifications` | 某商家已登记的资质 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/merchant/qualifications` | 登记或更新 | — | `Qualification` | — | ✅ | ✅ |
| GET | `/ops/merchant/staff` | 这家商家的员工与门店授权（**只读**） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/merchant/status` | 审核推进 | — | `Merchant` | — | ✅ | ✅ |
| GET | `/ops/merchant/store-modes` | storeModes | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/merchant/stores` | 给**平台自营主体**再开一家门店 | — | `SelfOperatedStore` | — | ✅ | ✅ |
| POST | `/ops/merchant/unarchive` | unarchiveMerchant | — | `Merchant` | — | ✅ | ✅ |
| POST | `/ops/merchant/verified` | 认证标授予/撤销（P-11.1.2） | — | `Merchant` | — | ✅ | ✅ |
| POST | `/ops/merchant/violations` | 记一条违规并执行处置 | — | `Violation` | — | ✅ | ✅ |
| GET | `/ops/merchants` | listMerchants | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchants/admissions` | System-region admission list, trimmed by existing application/self-operation permissions. */ | — | `object` | — | ✅ | ✅ |
| POST | `/ops/merchants/apply-on-behalf` | **代商家提交入驻申请**（三期） | — | `ApplyOnBehalfResult` | — | ✅ | ✅ |
| GET | `/ops/merchants/apply-on-behalf/context` | 当前登录环境统一配置的入驻地区与电话策略 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchants/apply-on-behalf/search` | 仅运营代办申请，服务端过滤后分页 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchants/auth-codes` | 授权码目录 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/merchants/mode-risk` | 无照主体 × 自营门店的税务敞口清单 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/merchants/self-operated` | 自营建档：台湾使用已注册邮箱，大陆保留手机号身份 | — | `SelfOperatedResult` | — | ✅ | ✅ |
| GET | `/ops/merchants/self-operated/context` | 当前系统地区的自营建档账号策略 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchants/store-industries` | onBehalfStoreIndustries | — | `object` | — | ✅ | ✅ |
| GET | `/ops/merchants/violations` | 违规记录 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/onboarding` | 旧进件列表接口，保留给现有调用者 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/onboarding/refresh` | 人工回查：替卡在进件上的商家去通道问一次结果并落库 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/payment-onboardings` | 按可见主体分页读取 NearPay 已存进件事实，不向通道回查 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/plan-defs` | 档位定义 | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/plan-defs/{planCode}` | 改档位定义 | — | `PlanDef` | — | ✅ | ✅ |
| POST | `/ops/qualification/revoke` | 撤销 | — | `Qualification` | — | ✅ | ✅ |
| PUT | `/ops/store/business-mode` | 改门店经营模式 | — | `StoreMode` | — | ✅ | ✅ |
| POST | `/ops/store/channel/lock` | lockChannel | — | `object` | — | ✅ | ✅ |
| POST | `/ops/store/channel/unlock` | unlockChannel | — | `object` | — | ✅ | ✅ |

### message（37）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/captcha` | 取一张图形验证码 | — | `Captcha` | — | ✅ | ✅ |
| GET | `/ops/faqs` | listFaqs | — | `object` | — | ✅ | ✅ |
| POST | `/ops/faqs` | 帮助中心（P-14.2.4） | — | `FaqEntry` | — | ✅ | ✅ |
| POST | `/ops/faqs/{no}/published` | setFaqPublished | — | `FaqEntry` | — | ⬜ | ✅ |
| GET | `/ops/inapp-messages` | 站内信记录 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/message` | listInbox | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/message/{no}/read` | readInbox | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/message/read-all` | readAllInbox | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/message/unread-count` | 未读数 | — | `integer` | — | ✅ | ✅ |
| GET | `/ops/msg-templates` | listMsgTemplates | — | `object` | — | ✅ | ✅ |
| POST | `/ops/msg-templates/{no}/enabled` | setTemplateEnabled | — | `MsgTemplate` | — | ⬜ | ✅ |
| GET | `/ops/notify-channels` | 四条通道的体检：开没开、凭据齐不齐、今天发了多少 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/notify-channels/default-lang` | getDefaultLang | — | `object` | — | ✅ | ✅ |
| POST | `/ops/notify-channels/default-lang` | saveDefaultLang | — | `object` | — | ✅ | ✅ |
| GET | `/ops/notify-channels/registry` | 渠道注册表（触达推送中台 N2）：类型×供应商×接入范围×归属 + 读时派生状态 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/notify-channels/registry/{channelNo}/enabled` | 软启停某条渠道（N2） | — | `NotifyChannelRow` | — | ✅ | ✅ |
| GET | `/ops/notify-channels/wx-templates` | getWxTemplates | — | `WxTemplates` | — | ✅ | ✅ |
| POST | `/ops/notify-channels/wx-templates` | 保存微信模板号 | — | `WxTemplates` | — | ✅ | ✅ |
| GET | `/ops/notify-logs` | 发送记录（P-14.3） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/notify-logs/precheck` | 收件人预检 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/notify-logs/push-devices` | 某收件人绑定的推送终端列表（仅 PUSH 测试用） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/notify-logs/test-inapp` | 站内信的模拟发送：往某个收件箱塞一条 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/notify-logs/test-send` | 测试发送 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/notify-quota` | 发送推送（P-14.1.2） | — | `NotifyQuota` | — | ✅ | ✅ |
| POST | `/ops/notify-quota` | 触达频控（P-14.1.4） | — | `NotifyQuota` | — | ✅ | ✅ |
| GET | `/ops/push-tasks` | 营销广播任务列表（N6） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/push-tasks` | 新建广播（N6） | — | `NotifyPushTask` | — | ✅ | ✅ |
| POST | `/ops/push-tasks/{taskNo}/cancel` | 取消广播（仅 QUEUED 可取消） | — | `NotifyPushTask` | — | ✅ | ✅ |
| GET | `/ops/push-tasks/estimate` | 预估触达：**建任务前**先看某人群当下覆盖多少人（N6b） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/scene-channel` | 场景×通道矩阵 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/scene-channel/{scene}/{audience}/{channel}` | 切换某一格 | — | `SceneChannelCell` | — | ✅ | ✅ |
| GET | `/ops/tickets` | listTickets | — | `object` | — | ✅ | ✅ |
| POST | `/ops/tickets/{no}/assign` | 分派工单（P-14.2.1） | — | `Ticket` | — | ⬜ | ✅ |
| POST | `/ops/tickets/{no}/close` | closeTicket | — | `Ticket` | — | ⬜ | ✅ |
| GET | `/ops/tickets/{no}/diagnostics` | 商户 App 回报附带的诊断资料（TDD-商户App问题回报与版本 F7） | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/tickets/{no}/proxy-actions` | 记录代客操作（P-14.2.3）：谁、对什么、做了什么 | — | `Ticket` | — | ⬜ | ✅ |
| POST | `/ops/tickets/{no}/reply` | 客服回复（P-14.2.2） | — | `Ticket` | — | ⬜ | ✅ |

### order（11）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/orders` | listOrders | — | `object` | — | ✅ | ✅ |
| GET | `/ops/orders/{orderNo}` | getOrder | — | `Order` | — | ✅ | ✅ |
| GET | `/ops/orders/{orderNo}/cancel-impact` | 整笔取消影响，权限不足时不返回隐藏明细 | — | `CancellationImpact` | — | ✅ | ✅ |
| POST | `/ops/orders/{orderNo}/intervene` | 人工把订单推到另一个状态 | — | `Order` | — | ✅ | ✅ |
| GET | `/ops/orders/{orderNo}/interventions` | 某单的人工干预历史 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/orders/{orderNo}/proxy-cancel` | 代客取消 | — | `Order` | — | ✅ | ✅ |
| GET | `/ops/orders/exceptions` | 异常单队列 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/orders/parent/{parentNo}` | 同一次结算拆出的全部子订单（E3 按商家拆单，详情抽屉要能看到兄弟单） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/orders/proxy` | createProxyOrder | — | `Order` | — | ✅ | ✅ |
| GET | `/ops/orders/proxy-limit` | 代客下单的限额 | — | `ProxyLimit` | — | ✅ | ✅ |
| POST | `/ops/orders/proxy-limit` | 改限额 | — | `ProxyLimit` | — | ✅ | ✅ |

### payment（8）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/channel-messages` | 渠道报文查询（O1） | — | `ChannelMessagePage` | — | ⬜ | ✅ |
| GET | `/ops/payments/close-rule` | getCloseRule | — | `CloseRule` | — | ✅ | ✅ |
| PUT | `/ops/payments/close-rule` | 关单策略（P-4.2.3） | — | `CloseRule` | — | ✅ | ✅ |
| GET | `/ops/payments/recon-axes` | 四条轴各跑一轮 | — | `数组` | — | ⬜ | ⬜ |
| GET | `/ops/payments/recon-coverage` | 对账覆盖范围 | — | `ReconCoverage` | — | ⬜ | ⬜ |
| GET | `/ops/payments/recon-diffs` | 对账差异列表（P-4.2.1） | — | `object` | — | ⬜ | ⬜ |
| POST | `/ops/payments/recon-diffs/{diffNo}/ignore` | 忽略一条差异（如渠道手续费导致的分位差） | — | `ReconDiff` | — | ⬜ | ⬜ |
| POST | `/ops/payments/recon-diffs/{diffNo}/resolve` | 处置一条差异（P-4.2.1 / 4.2.2） | — | `ReconDiff` | — | ⬜ | ⬜ |

### payops（23）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/order-payment-resolutions` | orderPaymentResolutions | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/order-payment-resolutions/{payNo}/{paymentNo}/refund` | refundOrderPaymentResolution | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/payments/apps` | payOpsApps | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/payments/apps/{appNo}/credentials` | payOpsAppCredentials | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/payments/apps/{appNo}/credentials/{kind}/{version}/revoke` | 吊销即时生效：下一次用这一版签的请求就 401 */ | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/payments/apps/{appNo}/grants` | payOpsAppGrants | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/payments/exceptions` | payOpsExceptions | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/payments/exceptions/{id}/ignore` | payOpsIgnoreException | — | `object` | — | ✅ | ✅ |
| POST | `/ops/payments/exceptions/{id}/refund` | 原路退回那一笔多收的钱（不碰已关支付单的余额） */ | — | `object` | — | ✅ | ✅ |
| GET | `/ops/payments/notifies` | payOpsNotifies | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/payments/notifies/{id}/resend` | payOpsResendNotify | — | `object` | — | ✅ | ✅ |
| GET | `/ops/payments/orders` | payOpsOrders | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/payments/orders/{no}` | payOpsOrder | — | `object` | — | ⬜ | ⬜ |
| GET | `/ops/payments/platform-keys` | payOpsPlatformKeys | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/payments/platform-keys/{keyId}/versions` | payOpsPlatformKeyVersions | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/payments/platform-keys/{keyId}/versions/{version}/enable` | 两人：启用人不能是录入人（后端 70088） */ | — | `object` | — | ✅ | ✅ |
| POST | `/ops/payments/platform-keys/{keyId}/versions/{version}/revoke` | payOpsRevokePlatformKey | — | `object` | — | ✅ | ✅ |
| GET | `/ops/payments/qr-codes` | payOpsQrCodes | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/payments/qr-codes/{qrCode}/disabled` | payOpsDisableQrCode | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/payments/refunds` | payOpsRefunds | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/payments/refunds/{no}/review` | 两人复核：同一人不能通过两次 | — | `object` | — | ⬜ | ⬜ |
| GET | `/ops/payments/request-logs` | payOpsRequestLogs | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/payments/request-logs/{id}` | payOpsRequestLog | — | `object` | — | ✅ | ✅ |

### print（3）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/print/alerts` | Scoped alerts derived from print state; optional severity filter (CRITICAL / WARN / INFO). */ | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/print/health` | Scoped fleet health from PrintMonitorDtos. */ | — | `PrintFleetHealth` | — | ✅ | ⬜ |
| POST | `/ops/print/reconciliations` | Audited maintenance; same key is retained for exact-intent error recovery. The result is returned once, there is no operation lookup. */ | — | `PrintOperation` | — | ✅ | ⬜ |

### product（48）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/banned-word` | 平台禁售词（商品①） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/banned-word` | addBannedWord | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/banned-word/remove` | removeBannedWord | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/categories` | 类目树：一次给全量（三级树总量有限，前端自己组树比逐层拉更快） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/categories` | 新建 / 改类目 | — | `Category` | — | ✅ | ✅ |
| POST | `/ops/categories/{no}/archive` | 有子类目或有在售商品的类目不能归档 —— 归档后 C 端类目树会断枝 | — | `Category` | — | ⬜ | ✅ |
| GET | `/ops/categories/{no}/archive-impact` | 停用一个类目会影响什么 | — | `CategoryArchiveImpact` | — | ⬜ | ⬜ |
| POST | `/ops/categories/{no}/unarchive` | unarchiveCategory | — | `Category` | — | ⬜ | ✅ |
| GET | `/ops/category-pay-modes` | 类目 × 支付方式 | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/category-pay-modes/{categoryNo}` | saveCategoryPayMode | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/category-specs` | 类目 × 规格总览（规格库 V195） | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/category-specs/{categoryNo}` | 整份替换一个类目的绑定 */ | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/goods` | 商品池：按商家/类目/关键词/状态筛，goods 粒度（每行一个商品，SKU 嵌在 `skus[]` 里） | — | `object` | — | ✅ | ⬜ |
| GET | `/ops/goods/{goodsNo}` | 商品详情：三语文案、SKU 矩阵、规格组、驳回原因，审核抽屉读的就是它 | — | `GoodsDetail` | — | ✅ | ✅ |
| POST | `/ops/goods/{goodsNo}/audit` | 审核商品 | — | `GoodsAudit` | — | ✅ | ✅ |
| GET | `/ops/goods/{goodsNo}/draft-preview` | 待审草稿的字段级差异（双版本） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/goods/{goodsNo}/force-off` | 平台强制下架（P-3.2.3），goods 粒度 = **撤销过审**：商品回到 `REJECTED` | — | `GoodsDetail` | — | ✅ | ✅ |
| GET | `/ops/goods/audit-queue` | 待审队列 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/product/policy` | 建品规则（商品①） | — | `ProductPolicy` | — | ✅ | ✅ |
| POST | `/ops/product/policy` | saveProductPolicy | — | `ProductPolicy` | — | ✅ | ✅ |
| GET | `/ops/product/stats` | 商品域平台统计（M4） | — | `ProductStats` | — | ✅ | ✅ |
| GET | `/ops/skus` | sku 粒度全量查询 | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/skus/{no}/audit` | 商品审核（P-3.2.2），sku 粒度入口 | — | `Sku` | — | ⬜ | ⬜ |
| POST | `/ops/skus/{no}/force-off` | 平台**压下架**（P-3.2.3）：必须带原因，原样进商家 B 端 | — | `Sku` | — | ⬜ | ⬜ |
| POST | `/ops/skus/{no}/presale` | 预售额度与截单时间（P-3.3.1 / 3.3.2）：截单必须早于到货 | — | `Sku` | — | ⬜ | ⬜ |
| GET | `/ops/skus/oversell` | 超卖告警（P-3.3.3）：已售 > 预售额度 | — | `数组` | — | ✅ | ⬜ |
| GET | `/ops/spec-dims` | listSpecDims | — | `数组` | — | ✅ | ⬜ |
| POST | `/ops/spec-dims` | saveSpecDim | — | `SpecDim` | — | ✅ | ⬜ |
| POST | `/ops/spec-dims/{no}/archive` | archiveSpecDim | — | `SpecDim` | — | ⬜ | ⬜ |
| POST | `/ops/spec-dims/{no}/unarchive` | unarchiveSpecDim | — | `SpecDim` | — | ⬜ | ⬜ |
| GET | `/ops/spec-templates` | 平台模板列表 | — | `object` | — | ✅ | ⬜ |
| POST | `/ops/spec-templates` | 新建或更新（`templateNo` 为空即新建） | — | `SpecTemplate` | — | ✅ | ⬜ |
| POST | `/ops/spec-templates/{no}/archive` | 归档：商家侧立刻不再下发 | — | `SpecTemplate` | — | ⬜ | ⬜ |
| POST | `/ops/spec-templates/{no}/unarchive` | unarchiveSpecTemplate | — | `SpecTemplate` | — | ⬜ | ⬜ |
| POST | `/ops/spec-values` | saveSpecValue | — | `SpecValue` | — | ✅ | ⬜ |
| POST | `/ops/spec-values/{no}/archive` | archiveSpecValue | — | `SpecValue` | — | ⬜ | ⬜ |
| POST | `/ops/spec-values/{no}/promote` | 商家自有值 → 平台值 | — | `SpecValue` | — | ⬜ | ⬜ |
| POST | `/ops/spec-values/{no}/unarchive` | unarchiveSpecValue | — | `SpecValue` | — | ⬜ | ⬜ |
| GET | `/ops/spu-std` | 标准品列表 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/spu-std` | 新建 / 更新 | — | `SpuStd` | — | ✅ | ✅ |
| POST | `/ops/spu-std/{no}/archive` | 归档 | — | `SpuStd` | — | ⬜ | ✅ |
| POST | `/ops/spu-std/{no}/unarchive` | unarchiveSpuStd | — | `SpuStd` | — | ⬜ | ✅ |
| POST | `/ops/spu-std/bulk-status` | 批量改状态 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/topics` | 专题列表 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/topics` | 新建 / 改 | — | `Topic` | — | ✅ | ✅ |
| POST | `/ops/topics/{topicNo}/archived` | 归档 / 取消归档 | — | `Topic` | — | ✅ | ✅ |
| GET | `/ops/topics/{topicNo}/goods` | 专题里的商品，按专题内排序 */ | — | `object` | — | ✅ | ✅ |
| POST | `/ops/topics/{topicNo}/goods` | 整份替换专题里的商品，顺序即展示顺序 | — | `object` | — | ✅ | ✅ |

### review（6）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/review-appeals` | listReviewAppeals | — | `object` | — | ✅ | ✅ |
| POST | `/ops/review-appeals/{no}/decide` | 申诉裁决（P-13.1.3） | — | `ReviewAppeal` | — | ⬜ | ✅ |
| GET | `/ops/review-score-config` | getScoreConfig | — | `ScoreConfig` | — | ✅ | ✅ |
| POST | `/ops/review-score-config` | 评分算法参数（P-13.1.4） | — | `ScoreConfig` | — | ✅ | ✅ |
| GET | `/ops/reviews` | listReviews | — | `object` | — | ✅ | ✅ |
| POST | `/ops/reviews/{no}/decide` | 审核裁决（P-13.1.1/13.1.2） | — | `Review` | — | ⬜ | ✅ |

### risk（7）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/blacklists` | listBlacklists | — | `object` | — | ✅ | ✅ |
| POST | `/ops/blacklists` | 拉黑（P-16.2.4） | — | `BlacklistEntry` | — | ✅ | ✅ |
| POST | `/ops/blacklists/{no}/appeal` | 解禁申诉裁决：接受则解除拉黑，两种结论都要写说明 | — | `BlacklistEntry` | — | ⬜ | ✅ |
| GET | `/ops/risk-events` | listRiskEvents | — | `object` | — | ✅ | ✅ |
| POST | `/ops/risk-events/{no}/decide` | 事件处置（P-16.2.1–3）：确认或排除，都要写结论 | — | `RiskEvent` | — | ⬜ | ✅ |
| GET | `/ops/risk-rules` | listRiskRules | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/risk-rules/{type}` | 拦截规则（P-16.2.5） | — | `RiskRule` | — | ✅ | ✅ |

### store（20）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| GET | `/ops/store` | 门店档案详情：门面 + 配送规则 + 经营模式 + 收款商户号 | — | `StoreGovernDetail` | — | ✅ | ✅ |
| POST | `/ops/store/business-state` | 运营让门店停业 / 恢复营业（`POST /ops/store/business-state`，门店号在请求体里（09 §0.6 路径不带编号）），必须写原因 | — | `StoreGovern` | — | ✅ | ✅ |
| POST | `/ops/store/close` | 关店（`POST /ops/store/close`，门店号在请求体里），终态，门店号不复用 | — | `StoreGovern` | — | ✅ | ✅ |
| POST | `/ops/store/qrcode/issue` | 给这家门店发码 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/store/qrcode/print` | 登记一次店铺码印刷量（线下事实，系统无从自动知道） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/store/qrcode/reissue` | <b>换码：旧码当场失效</b>，已经贴在店里的物料全部变成死链 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/store/restore` | 解除门店强制下线，恢复被平台压下的货架行 | — | `StoreGovern` | — | ✅ | ✅ |
| GET | `/ops/store/stats` | 门店经营状况：今日/本月订单与 GMV，外加待发货/待自送/缺货三项待办堆积 | — | `StoreStats` | — | ✅ | ✅ |
| GET | `/ops/stores` | 跨主体门店检索 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/stores/{storeNo}/operational-review` | Read explicit store operating admission; historic unsubmitted review stays null. */ | — | `StoreOperationalReview` | — | ✅ | ✅ |
| POST | `/ops/stores/{storeNo}/operational-review/decide` | Decide explicit operating admission with the existing application audit authority. */ | — | `StoreOperationalReview` | — | ✅ | ✅ |
| POST | `/ops/stores/{storeNo}/operational-review/submit` | Submit this store for operating admission without changing legal or payment review. */ | — | `StoreOperationalReview` | — | ✅ | ✅ |
| GET | `/ops/stores/acquisition` | 获客漏斗「扫码 → 进店 → 首次归因 → 首单」，按**主体**聚合（P-10.1.4） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/stores/audit/decide` | 审核裁决（P-10.1.2） | — | `StorePageAudit` | — | ✅ | ✅ |
| GET | `/ops/stores/audits` | listStoreAudits | — | `object` | — | ✅ | ✅ |
| GET | `/ops/stores/qrcodes` | 店铺码（P-10.1.3），供 BD 批量导出去印刷 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/stores/qrcodes/export` | 导出用：列表那几列 + <b>可直接印的码图</b> | — | `object` | — | ✅ | ✅ |
| GET | `/ops/stores/templates` | listStoreTemplates | — | `数组` | — | ⬜ | ✅ |
| POST | `/ops/stores/templates` | 新建/保存模板 | — | `StoreTemplate` | — | ⬜ | ✅ |
| POST | `/ops/stores/templates/{templateNo}/enabled` | 启用/停用模板 | — | `StoreTemplate` | — | ⬜ | ✅ |

### system（43）

| 方法 | 路径 | 说明 | 入参 | 出参 | 鉴权 | 后端 | 前端 |
|---|---|---|---|---|:---:|:---:|:---:|
| POST | `/ops/api-resource/rule` | 在库里调整一条本系统入口的权限规则，返回改后的那一行 | — | `ApiResource` | — | ✅ | ✅ |
| POST | `/ops/api-resource/status` | 停用或恢复一条链接，返回改后的那一行 | — | `ApiResource` | — | ✅ | ✅ |
| GET | `/ops/api-resources` | 分页列表 | — | `object` | — | ✅ | ✅ |
| GET | `/ops/api-resources/summary` | 各类条数，以及当前部署的提前判权档位与转发开关 */ | — | `ApiResourceSummary` | — | ✅ | ✅ |
| GET | `/ops/app-versions` | 每个平台一行，没配过的也列出来（revision=0） */ | — | `数组` | — | ✅ | ✅ |
| PUT | `/ops/app-versions/{appCode}/{platform}` | 改一行 | — | `AppVersionPolicy` | — | ✅ | ✅ |
| GET | `/ops/appearance` | getAppearance | — | `AppearanceConfig` | — | ✅ | ✅ |
| POST | `/ops/appearance` | 皮肤下发（P-17.1.1 / C-TH-05） | — | `AppearanceConfig` | — | ✅ | ✅ |
| POST | `/ops/auth-code/enabled` | 启停 | — | `AuthCodeAdmin` | — | ✅ | ✅ |
| GET | `/ops/auth-codes` | <b>全量，含停用</b>，带商家数与类目引用数 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/auth-codes` | 新建或更新 | — | `AuthCodeAdmin` | — | ✅ | ✅ |
| GET | `/ops/feature-flags` | listFeatureFlags | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/feature-flags/{key}` | 开关与灰度（P-17.1.5） | — | `object` | — | ✅ | ✅ |
| GET | `/ops/industries` | listIndustries | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/industries/{industry}/enabled` | 停用后入驻表单里不再出现这个行业 | — | `Industry` | — | ✅ | ✅ |
| POST | `/ops/industries/{industry}/micro-allowed` | 改某通道的小微白名单 | — | `Industry` | — | ✅ | ✅ |
| POST | `/ops/industries/{industry}/points-forced` | 强制开启积分：商家不可自行关闭 */ | — | `Industry` | — | ✅ | ✅ |
| GET | `/ops/markets` | listMarkets | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/markets/{code}` | 市场与汇率（P-17.1.3） | — | `object` | — | ✅ | ✅ |
| POST | `/ops/media/backfill` | 磁盘对账：把「磁盘上有、库里没有」的文件补录进来 | — | `MediaBackfillResult` | — | ✅ | ✅ |
| GET | `/ops/media/batches` | listMediaBatches | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/media/batches/{batchNo}` | getMediaBatch | — | `MediaBatchDetail` | — | ✅ | ✅ |
| GET | `/ops/media/overview` | getMediaOverview | — | `MediaOverview` | — | ✅ | ✅ |
| POST | `/ops/media/purge` | 提交回收 | — | `object` | — | ✅ | ✅ |
| POST | `/ops/media/purge/preview` | 预览这一票有多少张、多少字节 | — | `MediaPurgePreview` | — | ✅ | ✅ |
| GET | `/ops/media/reclaimable` | listMediaReclaimable | — | `object` | — | ✅ | ✅ |
| POST | `/ops/media/scan` | 重扫 | — | `MediaScanResult` | — | ✅ | ✅ |
| GET | `/ops/media/stores` | 门店占用 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/rule-texts` | getRuleTexts | — | `RuleTexts` | — | ✅ | ✅ |
| POST | `/ops/rule-texts` | 规则文案（P-17.1.4） | — | `RuleTexts` | — | ✅ | ✅ |
| POST | `/ops/service-scope/enabled` | 开关某一档，返回最新的三档全量 | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/service-scopes` | listServiceScopes | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/sms/routes` | smsRoutes | — | `数组` | — | ✅ | ✅ |
| GET | `/ops/store-industries` | 门店行业配置全量，含停用项 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/store-industries` | expectedVersion=null 新建 | — | `StoreIndustry` | — | ✅ | ✅ |
| GET | `/ops/test-identities` | listTestIdentities | — | `TestIdentityList` | — | ✅ | ✅ |
| POST | `/ops/test-identities` | 加一条或改备注（按 类型 + 规范化后的值 认） | — | `TestIdentityList` | — | ✅ | ✅ |
| POST | `/ops/test-identities/{id}/enabled` | setTestIdentityEnabled | — | `TestIdentityList` | — | ✅ | ✅ |
| POST | `/ops/test-identities/{id}/remove` | 物理删，删掉之后可以重新加 */ | — | `TestIdentityList` | — | ✅ | ✅ |
| GET | `/ops/test-phones` | 全量，**含停用的** | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/test-phones` | 录一条或改一条（按手机号认，不按 id） | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/test-phones/{id}/enabled` | 开 / 关 | — | `数组` | — | ✅ | ✅ |
| POST | `/ops/test-phones/{id}/remove` | 删 | — | `数组` | — | ✅ | ✅ |
