# 历史单库 ER 图

> 本图只重放旧主库 db/migration。v2 分库归属请查[数据库表清单](数据库表清单.md)。
> 运行 `npm run gen:erd` 更新历史图。

## 一、总览

历史迁移共 **542** 张表、**1143** 条引用关系，分 **23** 个域。
按「被引用次数」分三条带 —— **不是有向无环图**：域之间存在环
（`cmt → mkt → usr → cmt`），强行分层会画错。

![数据库域总览](../diagrams/db-overview.svg)

| 域 | 前缀 | 表数 | 被几个域引用 |
|---|---|---:|---:|
| 消费者账号 | `usr_*` | 14 | 16 |
| 商家主体与门店 | `mch_*` | 70 | 22 |
| 社区与自提点 | `cmt_*` | 3 | 8 |
| 商品与类目 | `prd_*` | 38 | 6 |
| 购物车 | `trd_*` | 1 | 0 |
| 交易 | `ord_*` | 86 | 13 |
| 履约 | `ful_*` | 5 | 0 |
| 营销与团购 | `mkt_*` | 16 | 2 |
| 积分 | `pts_*` | 41 | 1 |
| 结算 | `stl_*` | 20 | 4 |
| 评价 | `rvw_*` | 3 | 1 |
| 消息与客服 | `msg_*` | 1 | 0 |
| 内容 | `cnt_*` | 4 | 0 |
| 会员 | `mbr_*` | 18 | 4 |
| 券与活动 | `pmt_*` | 44 | 7 |
| 系统 | `sys_*` | 41 | 7 |
| 储值 | `sv_*` | 29 | 4 |
| 统一打印 | `prn_*` | 25 | 0 |
| 支付权益 | `ent_*` | 25 | 8 |
| 支付支持 | `pay_*` | 14 | 0 |
| 通知 | `notify_*` | 9 | 1 |
| 物流 | `lgs_*` | 9 | 1 |
| 共享业务事实 | `biz_*` | 1 | 0 |

> `mch` 被 22 个域引用 —— 它是全库的锚点。改它的主键或语义，影响面是全局的。

## 二、分域

### 消费者账号 `usr_*`（14 张）

![消费者账号表关系](../diagrams/db-usr.svg)

| 表 | 说明 |
|---|---|
| `usr_address` | 地址簿 |
| `usr_store_favorite` | 收藏的店 |
| `usr_account` | 消费者账号：与商家账号 mch_account 彻底独立，不关联 |
| `usr_identity` | 用户登录凭证。一个人多条，新增来源只是多一行，不再改表 |
| `usr_person` | 平台人档：这个自然人，以已验证的手机号为准 |
| `usr_person_merge_log` | 人档合并留痕：合并不可逆 |
| `usr_session` | C端会话。只存令牌与主体，身份由 usr_account 现读 |
| `usr_login_log` | C端登录审计。保留 90 天。IP/UA 记这里不记会话表 |
| `usr_otp_test_phone` | 测试号固定验证码白名单（苹果审核演示账号用） |
| `usr_store_view` | 用户逛过的门店（我的店 · 分享效果） |
| `usr_mp_session` | — |
| `usr_test_identity` | 测试身份白名单（统一验证码 / 统一密码，联调期用） |
| `usr_login_ticket` | — |
| `usr_account_change_log` | — |

**跨域引用**：`usr_store_favorite.entity_no → mch_entity.entity_no`、`usr_store_favorite.store_no → mch_store.store_no`、`usr_account.community_no → cmt_community.community_no`、`usr_account.pickup_no → cmt_pickup_point.pickup_no`、`usr_account.entity_no → mch_entity.entity_no`、`usr_store_view.store_no → mch_store.store_no`、`usr_store_view.entity_no → mch_entity.entity_no`

### 商家主体与门店 `mch_*`（70 张）

![商家主体与门店表关系](../diagrams/db-mch.svg)

| 表 | 说明 |
|---|---|
| `mch_entity` | 经营主体：一张营业执照的经营实体。收款商户号在 mch_payment_merchant，门店经 mch_store.entity_no 关联（可切换执照） |
| `mch_entity_apply` | 入驻申请：审核通过时创建 mch_entity 并回填 entity_no（幂等判据应按本表，不按人） |
| `mch_entity_community` | 商家覆盖的社区（scope=COMMUNITY 时生效） |
| `mch_payment_merchant` | 收款商户号：进件产物 sub_mchid，每主体×每通道一条。全库唯一合法的 merchant 用法 |
| `mch_account` | 商家账号：B 端登录账号（login_phone 注册，与消费者账号彻底独立）。当前一行同时承载对主体的成员关系，门店角色见 mch_store_role |
| `mch_store_role` | 子账号在各门店的角色（每店一个角色） |
| `mch_store` | 门店：顾客感知的边界（地址/营业时间/库存/评价/履约）。关联主体可切换（换执照店照开）；每主体恰好一个默认店 |
| `mch_violation` | 商家违规与处置记录：结论在 mch_entity.breach_count，事实在这里 |
| `mch_store_audit` | 店招与公告的人审队列：只有机审命中的才进来 |
| `mch_qualification` | 商家资质。结构化存证件类型/编号/有效期，供到期扫描与上架校验 |
| `mch_admission_policy` | 准入策略：按 legal_form 档位配置，不按商户配置 |
| `mch_deposit` | 保证金账户，一商户一行 |
| `mch_deposit_txn` | 保证金流水 |
| `mch_service_area` | 商家的地理覆盖项：一行一条，可跨粒度组合 |
| `mch_staff_log` | 员工与授权的操作日志：谁在什么时候把谁的角色改成了什么 |
| `mch_role` | 商家角色：6 个平台预置（只读）+ 商家自定义 |
| `mch_entity_plan` | 主体的增值包订阅 |
| `mch_store_category` | 门店经营类目：这家店打算卖哪几类 |
| `mch_fulfillment_channel` | 门店送货方式：每店每路一行的开关与配置 |
| `mch_channel_pickup` | 自提路×取货点（P1 启用）。本店地址刻意不落行：门店地址天然是取货地址，存两份是漂移的起点 |
| `mch_channel_area` | SUBSET 收窄：某店某路只适用哪些范围项（P2 启用） |
| `mch_appointment_slot` | 门店预约时段与名额 |
| `mch_session` | B端会话。只存令牌与主体，身份由 mch_account 现读 |
| `mch_login_log` | B端登录审计。保留 180 天 |
| `mch_debt` | 商家欠款账户，一主体一行。与保证金方向相反，不合表 |
| `mch_debt_txn` | 欠款流水。只有余额字段的账户是不可审计的 |
| `mch_store_qrcode_print` | 店铺码印刷量登记台账（线下事实，运营录入） |
| `mch_payout_account` | 供应商收款账户（自营付款用，账号密文存储） |
| `mch_notify_pref` | 门店自己的通知开关（缺行=开） |
| `mch_notify_recipient` | 门店的通知收件地址（短信 / 邮件 / 企微群） |
| `mch_service_area_cell` | 多边形范围的 S2 网格派生表（可由 mch_service_area.geometry 重建） |
| `mch_management_space` | — |
| `mch_management_grant` | — |
| `mch_brand` | — |
| `mch_brand_store_binding` | — |
| `mch_brand_change` | — |
| `mch_brand_financial_activation` | — |
| `mch_brand_financial_change` | — |
| `mch_personnel` | 共用业务人员主档 |
| `mch_personnel_account` | 当前人员账号关联 |
| `mch_personnel_store` | 跨门店业务任职 |
| `mch_personnel_position` | 任职上的业务岗位 |
| `mch_personnel_skill` | 项目服务资格 |
| `mch_resource` | 人员或物理资源 |
| `mch_schedule_rule` | 资源班表规则 |
| `mch_schedule_change_log` | 班表调整历史 |
| `mch_booking_owner` | 稳定资源仲裁归属 |
| `mch_resource_command` | 资源持久命令与结果 |
| `mch_resource_bucket` | 跨店统一容量仲裁桶 |
| `mch_booking_hold` | 资源集合持有凭证 |
| `mch_booking_hold_unit` | 资源持有分配历史明细 |
| `mch_resource_occupation` | Permanent actual resource evidence |
| `mch_resource_occupation_unit` | Permanent actual resource evidence |
| `mch_resource_occupation_segment` | Permanent actual resource evidence |
| `mch_resource_occupation_bucket` | Permanent actual resource evidence |
| `mch_management_command` | — |
| `mch_store_entity_claim` | — |
| `mch_operating_entity` | — |
| `mch_plan_offer` | — |
| `mch_plan_purchase` | — |
| `mch_plan_purchase_claim` | — |
| `mch_plan_purchase_action` | — |
| `mch_plan_purchase_evidence` | — |
| `mch_pay_service_application` | — |
| `mch_store_opening_request` | — |
| `mch_entity_creation_request` | — |
| `mch_entity_profile_projection` | — |
| `mch_pos_staff_pin` | — |
| `mch_pos_pin_recovery` | — |
| `mch_pos_staff_pin_policy` | — |

**跨域引用**：`mch_entity_apply.user_no → usr_account.user_no`、`mch_entity_community.community_no → cmt_community.community_no`、`mch_account.user_no → usr_account.user_no`、`mch_store_category.category_no → prd_category.category_no`、`mch_channel_pickup.pickup_no → cmt_pickup_point.pickup_no`、`mch_session.user_no → usr_account.user_no`、`mch_login_log.user_no → usr_account.user_no`、`mch_brand_financial_activation.issuer_no → sv_issuer.issuer_no`、`mch_personnel_skill.goods_no → prd_goods.goods_no`、`mch_personnel_skill.sku_no → prd_sku.sku_no`、`mch_resource_occupation.execution_no → ord_service_execution.execution_no（同时匹配 mch_resource_occupation.tenant_no = ord_service_execution.tenant_no；mch_resource_occupation.entity_no = ord_service_execution.entity_no；mch_resource_occupation.store_no = ord_service_execution.store_no）`、`mch_resource_occupation_segment.segment_no → mbr_segment.segment_no`、`mch_resource_occupation_bucket.segment_no → mbr_segment.segment_no`、`mch_operating_entity.owner_user_no → usr_account.user_no（同时匹配 mch_operating_entity.tenant_no = usr_account.tenant_no）`、`mch_plan_purchase.order_no → ord_pay_group.pay_group_no`、`mch_plan_purchase.payment_no → stl_payment.payment_no`、`mch_plan_purchase_claim.order_no → ord_pay_group.pay_group_no`、`mch_plan_purchase_action.order_no → ord_pay_group.pay_group_no`、`mch_plan_purchase_action.payment_no → stl_payment.payment_no`、`mch_plan_purchase_evidence.order_no → ord_pay_group.pay_group_no`、`mch_entity_creation_request.user_no → usr_account.user_no`

### 社区与自提点 `cmt_*`（3 张）

![社区与自提点表关系](../diagrams/db-cmt.svg)

| 表 | 说明 |
|---|---|
| `cmt_community` | 社区 |
| `cmt_pickup_point` | 自提点（ADR-005） |
| `cmt_community_apply` | 商家提报的新社区，审过才进 cmt_community |

**跨域引用**：`cmt_pickup_point.group_no → pmt_group.group_no`、`cmt_community_apply.entity_no → mch_entity.entity_no`

### 商品与类目 `prd_*`（38 张）

![商品与类目表关系](../diagrams/db-prd.svg)

| 表 | 说明 |
|---|---|
| `prd_category` | 三级类目树 |
| `prd_goods` | 商品 SPU（价格不在这张表） |
| `prd_sku` | SKU 与价格 |
| `prd_spec_template` | 规格模板（平台维护 + 商家自存） |
| `prd_stock_lock` | 库存锁定明细：释放与确认据此幂等 |
| `prd_store_stock` | 门店级库存：有行则按店算，一条都没有则回退主体总量 |
| `prd_store_goods` | 门店级上架关系：有行则按店算，一条都没有则回退主体级 on_sale |
| `prd_spu_std` | 平台标准品：商家引用建品的模子，无价无库存 |
| `prd_store_price` | 门店级售价：有行按店算，无行回退主体价（与库存相反，视为 0 就是白送） |
| `prd_topic` | 主题分类（陈列）。与类目正交，与活动分开：摆到一起 ≠ 降价 |
| `prd_topic_goods` | 主题 × 商品，多对多。与类目正交：一件豆浆既是预包装食品，也是早餐必备 |
| `prd_spec_dim` | 规格项：一个维度一行，通用维度全站只有这一份 |
| `prd_spec_value` | 规格值：值有身份，才谈得上聚合、排序与比价 |
| `prd_category_spec` | 类目 × 规格项：这一类目用哪些维度、谁是主维度 |
| `prd_category_spec_value` | 类目下的取值子集：没有行 = 该维度全部值都能选 |
| `prd_merchant_spec` | 商家常用维度：引用，不是副本 |
| `prd_merchant_spec_value` | 商家常用取值：他上次挑过的那几档，下次建品排在前面 |
| `prd_merchant_spec_override` | 商家对平台规格的覆盖（用哪几个/什么顺序/叫什么） |
| `prd_category_pay_mode` | 类目 × 支付方式：没有行即放行，插 allowed=0 才是禁止 |
| `prd_category_points` | 类目积分规则：平台统一按类目管理，商家不配 |
| `prd_goods_draft` | 商品草稿：线上照卖旧版，编辑落这里。发布=事务换版+物理删行 |
| `prd_goods_favorite` | 商品收藏：买家 × 商品 |
| `prd_entity_category_inv` | 主体按类目设置记不记库存。稀疏：没有行 = 平台默认。行只改不删，唯一键不含 deleted |
| `prd_sell_rule` | 门店线上可售规则。行只改不删，唯一键不含 deleted |
| `prd_store_stock_sync` | 门店库存同步开关与期初对齐 |
| `prd_stock_sync_log` | 进销存 → 商城写回明细 |
| `prd_goods_revision` | 商品提交历史：一次保存一行快照。发布不留痕是此前查不到「发过什么」的根因 |
| `prd_stock_restore` | — |
| `prd_stock_sync_operation` | Merchant stock reconciliation operation and recoverable result |
| `prd_stock_alignment_batch` | Recoverable stock alignment preview and confirmation |
| `prd_stock_alignment_line` | Per-SKU stock alignment snapshot and resumable result |
| `prd_entitlement_binding` | CARD商品SKU引用支付权益版本，不重复保存余次规则 |
| `prd_ent_binding_command` | 商品权益绑定原命令与成功回执 |
| `prd_sku_pricing_policy` | — |
| `prd_store_catalog` | 门店销售目录版本头 |
| `prd_store_catalog_version` | 门店销售目录不可变版本 |
| `prd_execution_retention` | Permanent protection of an existing execution stock original |
| `prd_execution_retention_route` | Immutable accepted execution retention route and evidence |

**跨域引用**：`prd_goods.entity_no → mch_entity.entity_no`、`prd_goods.store_no → mch_store.store_no`、`prd_sku.entity_no → mch_entity.entity_no`、`prd_spec_template.entity_no → mch_entity.entity_no`、`prd_stock_lock.store_no → mch_store.store_no`、`prd_store_stock.store_no → mch_store.store_no`、`prd_store_stock.entity_no → mch_entity.entity_no`、`prd_store_goods.store_no → mch_store.store_no`、`prd_store_goods.entity_no → mch_entity.entity_no`、`prd_store_price.store_no → mch_store.store_no`、`prd_store_price.entity_no → mch_entity.entity_no`、`prd_topic_goods.entity_no → mch_entity.entity_no`、`prd_spec_dim.entity_no → mch_entity.entity_no`、`prd_spec_value.entity_no → mch_entity.entity_no`、`prd_merchant_spec.entity_no → mch_entity.entity_no`、`prd_merchant_spec_value.entity_no → mch_entity.entity_no`、`prd_merchant_spec_override.merchant_no → mch_entity.entity_no`、`prd_goods_draft.entity_no → mch_entity.entity_no`、`prd_goods_favorite.user_no → usr_account.user_no`、`prd_entity_category_inv.entity_no → mch_entity.entity_no`、`prd_sell_rule.store_no → mch_store.store_no`、`prd_store_stock_sync.store_no → mch_store.store_no`、`prd_store_stock_sync.entity_no → mch_entity.entity_no`、`prd_stock_sync_log.store_no → mch_store.store_no`、`prd_goods_revision.entity_no → mch_entity.entity_no`、`prd_stock_sync_operation.entity_no → mch_entity.entity_no`、`prd_stock_sync_operation.store_no → mch_store.store_no`、`prd_stock_alignment_batch.entity_no → mch_entity.entity_no`、`prd_stock_alignment_batch.store_no → mch_store.store_no`、`prd_entitlement_binding.template_version_no → ent_template.version_no（同时匹配 prd_entitlement_binding.tenant_no = ent_template.tenant_no）`、`prd_sku_pricing_policy.entity_no → mch_entity.entity_no`、`prd_sku_pricing_policy.store_no → mch_store.store_no`、`prd_store_catalog.entity_no → mch_entity.entity_no`、`prd_store_catalog.store_no → mch_store.store_no`、`prd_store_catalog_version.entity_no → mch_entity.entity_no`、`prd_store_catalog_version.store_no → mch_store.store_no`、`prd_execution_retention.entity_no → mch_entity.entity_no`、`prd_execution_retention.store_no → mch_store.store_no`、`prd_execution_retention_route.entity_no → mch_entity.entity_no`、`prd_execution_retention_route.store_no → mch_store.store_no`

### 购物车 `trd_*`（1 张）

![购物车表关系](../diagrams/db-trd.svg)

| 表 | 说明 |
|---|---|
| `trd_shipping_upload` | 微信发货信息录入的上报台账 |

**跨域引用**：`trd_shipping_upload.order_no → ord_pay_group.pay_group_no`、`trd_shipping_upload.out_trade_no → stl_payment.out_trade_no`

### 交易 `ord_*`（86 张）

![交易表关系](../diagrams/db-ord.svg)

| 表 | 说明 |
|---|---|
| `ord_after_sale` | 售后单（子单粒度） |
| `ord_item` | 订单行（商品快照） |
| `ord_status_log` | 订单状态时间线（append-only） |
| `ord_invoice_request` | 开票申请（平台开给消费者，ADR-017 §3.4 条件 2） |
| `ord_express_pickup` | 快递代下单取件单 |
| `ord_shipment` | 发货单（交易域）：一个订单可多次发货/多包裹，每张关联一条物流运单 |
| `ord_after_sale_item` | 售后行：一张售后单退哪几行、各几件、各多少钱 |
| `ord_create_intent` | — |
| `ord_payment_resolution` | — |
| `ord_refund_execution` | — |
| `ord_points_refund_execution` | Immutable source refund preparation and execution phase |
| `ord_points_integration_policy` | — |
| `ord_points_command` | — |
| `ord_points_binding` | — |
| `ord_points_source_counter` | — |
| `ord_points_source_fact` | — |
| `ord_points_placement` | — |
| `ord_points_refund_binding` | — |
| `ord_points_recovery_cursor` | — |
| `ord_points_refund_retry` | — |
| `ord_points_work_cursor` | — |
| `ord_refund_coupon_scope` | — |
| `ord_refund_obligation` | — |
| `ord_ent_authorization` | core本人消费授权及其待确认意图 |
| `ord_ent_source_decision` | core成功/取消唯一决策；同成功源跨修订不可重复 |
| `ord_card_sale_snapshot` | Frozen paid-card order-unit entitlement facts |
| `ord_ent_order_use` | 核心订单权益协调，不持有权益余额 |
| `ord_ent_payment_seal` | 发起支付后禁止改价 |
| `ord_ent_service_order` | 核心服务核销业务源，不代表现金订单收入 |
| `ord_legacy_coupon_checkout` | — |
| `ord_points_earn_rule` | — |
| `ord_points_earn_rule_revision` | — |
| `ord_pricing_template` | — |
| `ord_pricing_template_revision` | — |
| `ord_store_pricing_config` | — |
| `ord_store_pricing_revision` | — |
| `ord_price_quote` | — |
| `ord_price_quote_line` | — |
| `ord_price_quote_allocation` | — |
| `ord_pricing_funding_source` | — |
| `ord_industry_order_source` | — |
| `ord_industry_fulfillment` | — |
| `ord_manual_price_policy` | — |
| `ord_manual_price_adjustment` | — |
| `ord_industry_fulfillment_progress` | — |
| `ord_industry_amendment` | — |
| `ord_industry_amendment_line` | — |
| `ord_industry_receivable_adjustment` | — |
| `ord_industry_fee_line_adjustment` | — |
| `ord_pricing_fee_rule` | — |
| `ord_pricing_fee_revision` | — |
| `ord_pricing_fee_scope` | — |
| `ord_pricing_fee_application` | — |
| `ord_pricing_fee_advice` | — |
| `ord_pricing_fee_reconciliation` | — |
| `ord_print_fact` | 订单事务内冻结的不可变打印事实 |
| `ord_checkout_operation` | Durable ordinary checkout identity and order reference |
| `ord_checkout_quote` | Immutable observed ordinary economic quote |
| `ord_checkout_confirmation` | Current consumer consent bound to one quote and purchase |
| `ord_checkout_line` | Stable public source identity written with the actual order item |
| `ord_checkout_payment_request` | Permanent checkout payment request identity, no cash balance |
| `ord_manual_service_admission` | One merchant receipt declaration on the common service order; no Pay or money ledger |
| `ord_manual_service_admission_action` | Append-only original manual receipt and admission action evidence |
| `ord_service_execution_unit` | Permanent original manual service unit; no recycling |
| `ord_service_execution` | Original manual execution attempt and durable observation |
| `ord_service_execution_action` | Append-only original execution action identity |
| `ord_channel_policy` | — |
| `ord_channel_import` | — |
| `ord_channel_quote` | — |
| `ord_channel_preparation` | — |
| `ord_channel_admission_guard` | — |
| `ord_channel_after_sale` | — |
| `ord_channel_after_sale_line` | — |
| `ord_external_certificate_use` | — |
| `ord_channel_funding_history` | — |
| `ord_channel_fulfillment_evidence` | — |
| `ord_food_stock_bridge_command` | — |
| `ord_offline_record` | Merchant self-reported receipts outside the App: no pay ledger, no channel reconciliation, no refund |
| `ord_offline_record_event` | Append-only trail of offline record create, correct and void |
| `ord_invoice_data_fill` | Append-only audit of invoice data filled into a store order after creation |
| `ord_store_collection` | Collections (pay orders) attached to a store order by biz_no, paid amount from the pay domain |
| `ord_pos_activity_line` | — |
| `ord_service_refund_recovery_owner` | 交易侧储值退款恢复任务交接 |
| `ord_cart_item` | 购物车（不存价，读时实时算） |
| `ord_pay_group` | 主订单：用户视角，一次支付 |
| `ord_store_order` | 子订单：商家视角，一次分账一条履约链 |

**跨域引用**：`ord_after_sale.user_no → usr_account.user_no`、`ord_after_sale.entity_no → mch_entity.entity_no`、`ord_item.goods_no → prd_goods.goods_no`、`ord_item.sku_no → prd_sku.sku_no`、`ord_item.category_no → prd_category.category_no`、`ord_item.shipment_no → lgs_waybill.shipment_no`、`ord_item.activity_no → pmt_activity.activity_no`、`ord_invoice_request.user_no → usr_account.user_no`、`ord_express_pickup.pickup_no → cmt_pickup_point.pickup_no`、`ord_express_pickup.entity_no → mch_entity.entity_no`、`ord_express_pickup.store_no → mch_store.store_no`、`ord_shipment.shipment_no → lgs_waybill.shipment_no`、`ord_create_intent.user_no → usr_account.user_no`、`ord_create_intent.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_create_intent.tenant_no = mbr_guest_registration.tenant_no；ord_create_intent.entity_no = mbr_guest_registration.entity_no；ord_create_intent.store_no = mbr_guest_registration.store_no）`、`ord_create_intent.entity_no → mch_entity.entity_no`、`ord_create_intent.store_no → mch_store.store_no`、`ord_payment_resolution.payment_no → stl_payment.payment_no`、`ord_payment_resolution.user_no → usr_account.user_no`、`ord_refund_execution.origin_payment_no → stl_payment.payment_no`、`ord_refund_execution.payment_no → stl_payment.payment_no`、`ord_points_refund_execution.cash_payment_no → stl_payment.payment_no`、`ord_points_integration_policy.store_no → mch_store.store_no`、`ord_points_binding.store_no → mch_store.store_no`、`ord_points_source_fact.event_no → sys_outbox.event_no`、`ord_points_source_fact.store_no → mch_store.store_no`、`ord_points_refund_binding.cash_payment_no → stl_payment.payment_no`、`ord_refund_coupon_scope.coupon_no → mkt_coupon.coupon_no`、`ord_ent_authorization.user_no → usr_account.user_no`、`ord_ent_authorization.entity_no → mch_entity.entity_no`、`ord_ent_authorization.store_no → mch_store.store_no`、`ord_ent_source_decision.user_no → usr_account.user_no`、`ord_ent_source_decision.entity_no → mch_entity.entity_no`、`ord_ent_source_decision.store_no → mch_store.store_no`、`ord_card_sale_snapshot.user_no → usr_account.user_no`、`ord_card_sale_snapshot.entity_no → mch_entity.entity_no`、`ord_card_sale_snapshot.store_no → mch_store.store_no`、`ord_card_sale_snapshot.goods_no → prd_goods.goods_no`、`ord_card_sale_snapshot.sku_no → prd_sku.sku_no`、`ord_card_sale_snapshot.template_version_no → ent_template.version_no（同时匹配 ord_card_sale_snapshot.tenant_no = ent_template.tenant_no）`、`ord_ent_order_use.entity_no → mch_entity.entity_no`、`ord_ent_order_use.user_no → usr_account.user_no`、`ord_ent_service_order.entity_no → mch_entity.entity_no`、`ord_ent_service_order.store_no → mch_store.store_no`、`ord_ent_service_order.user_no → usr_account.user_no`、`ord_legacy_coupon_checkout.user_no → usr_account.user_no`、`ord_legacy_coupon_checkout.entity_no → mch_entity.entity_no`、`ord_store_pricing_config.entity_no → mch_entity.entity_no`、`ord_store_pricing_config.store_no → mch_store.store_no`、`ord_store_pricing_revision.entity_no → mch_entity.entity_no`、`ord_store_pricing_revision.store_no → mch_store.store_no`、`ord_price_quote.entity_no → mch_entity.entity_no`、`ord_price_quote.store_no → mch_store.store_no`、`ord_price_quote_line.goods_no → prd_goods.goods_no`、`ord_price_quote_line.sku_no → prd_sku.sku_no`、`ord_pricing_funding_source.entity_no → mch_entity.entity_no`、`ord_pricing_funding_source.store_no → mch_store.store_no`、`ord_pricing_funding_source.user_no → usr_account.user_no`、`ord_industry_order_source.entity_no → mch_entity.entity_no`、`ord_industry_order_source.store_no → mch_store.store_no`、`ord_industry_order_source.buyer_no → usr_account.user_no（同时匹配 ord_industry_order_source.tenant_no = usr_account.tenant_no）`、`ord_industry_fulfillment.entity_no → mch_entity.entity_no`、`ord_industry_fulfillment.store_no → mch_store.store_no`、`ord_manual_price_policy.entity_no → mch_entity.entity_no`、`ord_manual_price_policy.store_no → mch_store.store_no`、`ord_manual_price_adjustment.entity_no → mch_entity.entity_no`、`ord_manual_price_adjustment.store_no → mch_store.store_no`、`ord_industry_fulfillment_progress.entity_no → mch_entity.entity_no`、`ord_industry_amendment.entity_no → mch_entity.entity_no`、`ord_industry_amendment.store_no → mch_store.store_no`、`ord_industry_receivable_adjustment.entity_no → mch_entity.entity_no`、`ord_industry_receivable_adjustment.store_no → mch_store.store_no`、`ord_pricing_fee_rule.entity_no → mch_entity.entity_no`、`ord_pricing_fee_rule.store_no → mch_store.store_no`、`ord_pricing_fee_revision.entity_no → mch_entity.entity_no`、`ord_pricing_fee_revision.store_no → mch_store.store_no`、`ord_pricing_fee_scope.entity_no → mch_entity.entity_no`、`ord_pricing_fee_scope.store_no → mch_store.store_no`、`ord_pricing_fee_application.entity_no → mch_entity.entity_no`、`ord_pricing_fee_application.store_no → mch_store.store_no`、`ord_pricing_fee_advice.entity_no → mch_entity.entity_no`、`ord_pricing_fee_advice.store_no → mch_store.store_no`、`ord_pricing_fee_reconciliation.entity_no → mch_entity.entity_no`、`ord_pricing_fee_reconciliation.store_no → mch_store.store_no`、`ord_print_fact.entity_no → mch_entity.entity_no`、`ord_print_fact.store_no → mch_store.store_no`、`ord_checkout_operation.entity_no → mch_entity.entity_no`、`ord_checkout_operation.store_no → mch_store.store_no`、`ord_checkout_operation.buyer_no → usr_account.user_no（同时匹配 ord_checkout_operation.tenant_no = usr_account.tenant_no）`、`ord_checkout_operation.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_checkout_operation.tenant_no = mbr_guest_registration.tenant_no；ord_checkout_operation.entity_no = mbr_guest_registration.entity_no；ord_checkout_operation.store_no = mbr_guest_registration.store_no）`、`ord_checkout_confirmation.buyer_no → usr_account.user_no（同时匹配 ord_checkout_confirmation.tenant_no = usr_account.tenant_no）`、`ord_checkout_confirmation.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_checkout_confirmation.tenant_no = mbr_guest_registration.tenant_no；ord_checkout_confirmation.entity_no = mbr_guest_registration.entity_no；ord_checkout_confirmation.store_no = mbr_guest_registration.store_no）`、`ord_checkout_confirmation.entity_no → mch_entity.entity_no`、`ord_checkout_confirmation.store_no → mch_store.store_no`、`ord_checkout_line.goods_no → prd_goods.goods_no`、`ord_checkout_line.sku_no → prd_sku.sku_no`、`ord_checkout_payment_request.buyer_no → usr_account.user_no（同时匹配 ord_checkout_payment_request.tenant_no = usr_account.tenant_no）`、`ord_checkout_payment_request.entity_no → mch_entity.entity_no`、`ord_checkout_payment_request.store_no → mch_store.store_no`、`ord_checkout_payment_request.actor_account_no → mch_account.mch_account_no（同时匹配 ord_checkout_payment_request.tenant_no = mch_account.tenant_no）`、`ord_manual_service_admission.entity_no → mch_entity.entity_no`、`ord_manual_service_admission.store_no → mch_store.store_no`、`ord_manual_service_admission.buyer_no → usr_account.user_no（同时匹配 ord_manual_service_admission.tenant_no = usr_account.tenant_no）`、`ord_manual_service_admission.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_manual_service_admission.tenant_no = mbr_guest_registration.tenant_no；ord_manual_service_admission.entity_no = mbr_guest_registration.entity_no；ord_manual_service_admission.store_no = mbr_guest_registration.store_no）`、`ord_manual_service_admission_action.entity_no → mch_entity.entity_no`、`ord_manual_service_admission_action.store_no → mch_store.store_no`、`ord_service_execution_unit.entity_no → mch_entity.entity_no`、`ord_service_execution_unit.store_no → mch_store.store_no`、`ord_service_execution.entity_no → mch_entity.entity_no`、`ord_service_execution.store_no → mch_store.store_no`、`ord_service_execution_action.entity_no → mch_entity.entity_no`、`ord_service_execution_action.store_no → mch_store.store_no`、`ord_channel_policy.entity_no → mch_entity.entity_no`、`ord_channel_policy.store_no → mch_store.store_no`、`ord_channel_import.entity_no → mch_entity.entity_no`、`ord_channel_import.store_no → mch_store.store_no`、`ord_channel_quote.entity_no → mch_entity.entity_no`、`ord_channel_quote.store_no → mch_store.store_no`、`ord_channel_preparation.entity_no → mch_entity.entity_no`、`ord_channel_preparation.store_no → mch_store.store_no`、`ord_channel_admission_guard.entity_no → mch_entity.entity_no`、`ord_channel_admission_guard.store_no → mch_store.store_no`、`ord_channel_after_sale.entity_no → mch_entity.entity_no`、`ord_channel_after_sale.store_no → mch_store.store_no`、`ord_channel_after_sale_line.entity_no → mch_entity.entity_no`、`ord_channel_after_sale_line.store_no → mch_store.store_no`、`ord_external_certificate_use.entity_no → mch_entity.entity_no`、`ord_external_certificate_use.store_no → mch_store.store_no`、`ord_channel_funding_history.entity_no → mch_entity.entity_no`、`ord_channel_funding_history.store_no → mch_store.store_no`、`ord_channel_fulfillment_evidence.entity_no → mch_entity.entity_no`、`ord_channel_fulfillment_evidence.store_no → mch_store.store_no`、`ord_food_stock_bridge_command.entity_no → mch_entity.entity_no`、`ord_food_stock_bridge_command.store_no → mch_store.store_no`、`ord_offline_record.entity_no → mch_entity.entity_no`、`ord_offline_record.store_no → mch_store.store_no`、`ord_invoice_data_fill.entity_no → mch_entity.entity_no`、`ord_invoice_data_fill.store_no → mch_store.store_no`、`ord_store_collection.entity_no → mch_entity.entity_no`、`ord_store_collection.store_no → mch_store.store_no`、`ord_pos_activity_line.apply_no → pmt_apply.apply_no（同时匹配 ord_pos_activity_line.tenant_no = pmt_apply.tenant_no）`、`ord_pos_activity_line.activity_no → pmt_activity.activity_no`、`ord_pos_activity_line.activity_version_no → pmt_activity_version.version_no（同时匹配 ord_pos_activity_line.tenant_no = pmt_activity_version.tenant_no）`、`ord_cart_item.user_no → usr_account.user_no`、`ord_cart_item.goods_no → prd_goods.goods_no`、`ord_cart_item.sku_no → prd_sku.sku_no`、`ord_pay_group.user_no → usr_account.user_no`、`ord_pay_group.community_no → cmt_community.community_no`、`ord_pay_group.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_pay_group.tenant_no = mbr_guest_registration.tenant_no；ord_pay_group.entity_no = mbr_guest_registration.entity_no；ord_pay_group.store_no = mbr_guest_registration.store_no）`、`ord_pay_group.entity_no → mch_entity.entity_no`、`ord_pay_group.store_no → mch_store.store_no`、`ord_store_order.user_no → usr_account.user_no`、`ord_store_order.entity_no → mch_entity.entity_no`、`ord_store_order.pickup_no → cmt_pickup_point.pickup_no`、`ord_store_order.group_no → pmt_group.group_no`、`ord_store_order.store_no → mch_store.store_no`、`ord_store_order.community_no → cmt_community.community_no`、`ord_store_order.period_no → pmt_period.period_no`、`ord_store_order.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_store_order.tenant_no = mbr_guest_registration.tenant_no；ord_store_order.entity_no = mbr_guest_registration.entity_no；ord_store_order.store_no = mbr_guest_registration.store_no）`

### 履约 `ful_*`（5 张）

![履约表关系](../diagrams/db-ful.svg)

| 表 | 说明 |
|---|---|
| `ful_batch` | 到货批次 |
| `ful_group_pickup` | 邻里自提点（团粒度临时点，随团生灭，零报酬） |
| `ful_verify_log` | 核销日志（append-only） |
| `ful_shortage_report` | 自提点缺件上报（append-only，只留痕不改状态） |
| `ful_freight_template` | 平台运费模板与超区规则 |

**跨域引用**：`ful_batch.pickup_no → cmt_pickup_point.pickup_no`、`ful_batch.community_no → cmt_community.community_no`、`ful_group_pickup.pickup_no → cmt_pickup_point.pickup_no`、`ful_group_pickup.group_no → pmt_group.group_no`、`ful_group_pickup.user_no → usr_account.user_no`、`ful_verify_log.sub_order_no → ord_store_order.store_order_no`、`ful_verify_log.pickup_no → cmt_pickup_point.pickup_no`、`ful_shortage_report.sub_order_no → ord_store_order.store_order_no`、`ful_shortage_report.pickup_no → cmt_pickup_point.pickup_no`、`ful_shortage_report.sku_no → prd_sku.sku_no`

### 营销与团购 `mkt_*`（16 张）

![营销与团购表关系](../diagrams/db-mkt.svg)

| 表 | 说明 |
|---|---|
| `mkt_attribution` | 归因关系（当前） |
| `mkt_attribution_log` | 归因判定留痕（append-only，可回放） |
| `mkt_campaign` | 商家营销活动（券/满减/限时特价/买赠统一模型） |
| `mkt_coupon` | 优惠券模板 |
| `mkt_quote` | 商家报价 |
| `mkt_quote_revision` | 报价改价留痕（C 端公示用） |
| `mkt_request` | 邻里求团需求单 |
| `mkt_request_interest` | 求团 +1（意向） |
| `mkt_user_coupon` | 用户券 |
| `mkt_coupon_issue` | 券的主动发放留痕（P-7.1.2） |
| `mkt_attribution_rule` | 归因规则（单行配置，驱动归因引擎） |
| `mkt_fission_campaign` | 裂变活动（邀请有礼 / 老带新） |
| `mkt_fission_invite` | 裂变邀请台账（新客判定 + 发奖幂等 + 真计数） |
| `mkt_store_visit` | 门店访问埋点（append-only）：扫码落地即记，匿名也记 |
| `mkt_content_slot` | 内容位：运营配的首页楼层/轮播/频道；这一版只有 HOME_FLOOR 被 C 端读 |
| `mkt_counter_campaign_fence` | — |

**跨域引用**：`mkt_attribution.user_no → usr_account.user_no`、`mkt_attribution.entity_no → mch_entity.entity_no`、`mkt_attribution.inviter_no → usr_account.user_no`、`mkt_attribution_log.user_no → usr_account.user_no`、`mkt_attribution_log.entity_no → mch_entity.entity_no`、`mkt_attribution_log.inviter_no → usr_account.user_no`、`mkt_attribution_log.order_no → ord_pay_group.pay_group_no`、`mkt_attribution_log.store_no → mch_store.store_no`、`mkt_campaign.entity_no → mch_entity.entity_no`、`mkt_campaign.store_no → mch_store.store_no`、`mkt_coupon.entity_no → mch_entity.entity_no`、`mkt_quote.entity_no → mch_entity.entity_no`、`mkt_quote_revision.entity_no → mch_entity.entity_no`、`mkt_request.pickup_no → cmt_pickup_point.pickup_no`、`mkt_request.group_no → pmt_group.group_no`、`mkt_request_interest.user_no → usr_account.user_no`、`mkt_user_coupon.user_no → usr_account.user_no`、`mkt_user_coupon.order_no → ord_pay_group.pay_group_no`、`mkt_coupon_issue.user_no → usr_account.user_no`、`mkt_fission_invite.inviter_no → usr_account.user_no`、`mkt_fission_invite.order_no → ord_pay_group.pay_group_no`、`mkt_store_visit.entity_no → mch_entity.entity_no`、`mkt_store_visit.store_no → mch_store.store_no`、`mkt_store_visit.user_no → usr_account.user_no`

### 积分 `pts_*`（41 张）

![积分表关系](../diagrams/db-pts.svg)

| 表 | 说明 |
|---|---|
| `pts_user_account` | 用户积分账户（锁行 + 派生余额） |
| `pts_user_ledger` | 用户积分流水（真源）。EARN/USE/REFUND/EXPIRE/REVOKE 五种行，**没有批次概念**（V30 起按账户滚动到期） |
| `pts_point_type` | Points v3 pts_point_type |
| `pts_fund_pool` | Points v3 pts_fund_pool |
| `pts_account` | Points v3 pts_account |
| `pts_voucher` | Points v3 pts_voucher |
| `pts_ledger_entry` | Points v3 pts_ledger_entry |
| `pts_pool_flow` | Points v3 pts_pool_flow |
| `pts_fund_evidence` | Points v3 pts_fund_evidence |
| `pts_refund_reserve` | Points v3 pts_refund_reserve |
| `pts_grant_position` | Points v3 pts_grant_position |
| `pts_redeem_position` | Points v3 pts_redeem_position |
| `pts_refund_preparation` | Points v3 pts_refund_preparation |
| `pts_payout_ticket` | Points v3 pts_payout_ticket |
| `pts_store_statement` | Points v3 pts_store_statement |
| `pts_fund_transfer` | Points v3 pts_fund_transfer |
| `pts_grant_line` | Points v3 pts_grant_line |
| `pts_redeem_line` | Points v3 pts_redeem_line |
| `pts_merchant_agreement` | Points v3 pts_merchant_agreement |
| `pts_statement_revision` | Points v3 pts_statement_revision |
| `pts_statement_line` | Points v3 pts_statement_line |
| `pts_receivable` | Points v3 pts_receivable |
| `pts_receivable_allocation` | Points v3 pts_receivable_allocation |
| `pts_refund_preparation_line` | Points v3 pts_refund_preparation_line |
| `pts_pool_request` | Points v3 pts_pool_request |
| `pts_topup_plan` | Points v3 pts_topup_plan |
| `pts_switch` | Points v3 pts_switch |
| `pts_switch_log` | Points v3 pts_switch_log |
| `pts_pause_interval` | Points v3 pts_pause_interval |
| `pts_lifecycle_fact` | Points v3 pts_lifecycle_fact |
| `pts_inbox` | Points v3 pts_inbox |
| `pts_outbox` | Points v3 pts_outbox |
| `pts_stat_daily` | Points v3 pts_stat_daily |
| `pts_cursor` | Points v3 pts_cursor |
| `pts_availability_projection` | — |
| `pts_statement_final_fact` | — |
| `pts_statement_build` | — |
| `pts_statement_build_item` | — |
| `pts_statement_source_history` | — |
| `pts_user_adjustment` | — |
| `pts_statement_confirmation` | — |

**跨域引用**：`pts_user_account.user_no → usr_account.user_no`、`pts_user_ledger.user_no → usr_account.user_no`、`pts_user_ledger.issuer_merchant_no → mch_entity.entity_no`、`pts_user_ledger.sub_order_no → ord_store_order.store_order_no`、`pts_grant_position.sub_order_no → ord_store_order.store_order_no`、`pts_grant_position.user_no → usr_account.user_no`、`pts_redeem_position.sub_order_no → ord_store_order.store_order_no`、`pts_redeem_position.order_no → ord_pay_group.pay_group_no`、`pts_redeem_position.user_no → usr_account.user_no`、`pts_redeem_position.store_no → mch_store.store_no`、`pts_refund_preparation.after_sale_no → ord_after_sale.after_sale_no`、`pts_refund_preparation.sub_order_no → ord_store_order.store_order_no`、`pts_store_statement.store_no → mch_store.store_no`、`pts_merchant_agreement.store_no → mch_store.store_no`、`pts_receivable.store_no → mch_store.store_no`、`pts_lifecycle_fact.sub_order_no → ord_store_order.store_order_no`、`pts_inbox.event_no → sys_outbox.event_no`、`pts_outbox.event_no → sys_outbox.event_no`、`pts_statement_final_fact.sub_order_no → ord_store_order.store_order_no`、`pts_statement_build.store_no → mch_store.store_no`、`pts_statement_confirmation.merchant_no → mch_entity.entity_no`、`pts_statement_confirmation.store_no → mch_store.store_no`

### 结算 `stl_*`（20 张）

![结算表关系](../diagrams/db-stl.svg)

| 表 | 说明 |
|---|---|
| `stl_bill` | 结算单（按子单） |
| `stl_payment` | 资金流水（append 为主，带通道回执与对账状态）：收款 / 退款 / 补差 / 补差回退 / 打款 |
| `stl_points_pool` | 平台积分营销资金账户流水。**平台自己的钱**，用于兑现平台发出的积分（同平台优惠券补差） |
| `stl_split_log` | 分账指令与回执（append-only） |
| `stl_purchase_invoice` | 采购进项票登记（自营）。供应商开给平台，平台据此列支成本 |
| `stl_fee_rule` | 费率规则：经营模式 × 流量来源，按生效时间分版本 |
| `stl_recon_diff` | 对账差异：平台侧自查与渠道账单比对的产出，逐条人工裁决 |
| `stl_withdraw` | 商家提现单（P-12.2.1，只记账不打款） |
| `stl_settle_invoice` | 商家结算发票申请（P-12.2.4） |
| `stl_settle_batch` | 账期批次：一个主体一个通道一个账期一批 |
| `stl_channel_message` | 渠道发送与回调报文。归 pay —— D2 拆库时跟着支付域走 |
| `stl_bank_flow` | 银行流水镜像（人工上传，出款对账 B 侧） |
| `stl_payout` | 放款记录：账期批次 × 收款号一笔，凭证号与银行流水都挂在它上面 |
| `stl_bill_refund` | 结算单退款流水：一张售后单在结算单上扣了 / 回退了多少 |
| `stl_bill_refund_basis` | Immutable original settlement refund basis and retained account version |
| `stl_split_intent` | Committed settlement split instruction and outcome recovery |
| `stl_points_refund_hold` | — |
| `stl_cash_refund_reverse` | Original cash refund split reversal and outcome recovery |
| `stl_payment_order_guard` | Serializes all payment opens for one order, no amount or balance |
| `stl_payment_operation` | Frozen payment instructions and canonical dispatch, cash remains stl_payment |

**跨域引用**：`stl_bill.sub_order_no → ord_store_order.store_order_no`、`stl_bill.order_no → ord_pay_group.pay_group_no`、`stl_bill.entity_no → mch_entity.entity_no`、`stl_bill.store_no → mch_store.store_no`、`stl_bill.pay_merchant_no → mch_payment_merchant.pay_merchant_no`、`stl_payment.order_no → ord_pay_group.pay_group_no`、`stl_payment.sub_order_no → ord_store_order.store_order_no`、`stl_payment.after_sale_no → ord_after_sale.after_sale_no`、`stl_payment.user_no → usr_account.user_no`、`stl_payment.entity_no → mch_entity.entity_no`、`stl_points_pool.entity_no → mch_entity.entity_no`、`stl_split_log.sub_order_no → ord_store_order.store_order_no`、`stl_purchase_invoice.entity_no → mch_entity.entity_no`、`stl_recon_diff.order_no → ord_pay_group.pay_group_no`、`stl_withdraw.entity_no → mch_entity.entity_no`、`stl_settle_invoice.entity_no → mch_entity.entity_no`、`stl_settle_batch.entity_no → mch_entity.entity_no`、`stl_payout.entity_no → mch_entity.entity_no`、`stl_payout.pay_merchant_no → mch_payment_merchant.pay_merchant_no`、`stl_bill_refund.sub_order_no → ord_store_order.store_order_no`、`stl_bill_refund.after_sale_no → ord_after_sale.after_sale_no`、`stl_bill_refund_basis.sub_order_no → ord_store_order.store_order_no`、`stl_bill_refund_basis.pay_merchant_no → mch_payment_merchant.pay_merchant_no`、`stl_points_refund_hold.after_sale_no → ord_after_sale.after_sale_no`、`stl_points_refund_hold.sub_order_no → ord_store_order.store_order_no`、`stl_cash_refund_reverse.after_sale_no → ord_after_sale.after_sale_no`、`stl_payment_order_guard.order_no → ord_pay_group.pay_group_no`、`stl_payment_operation.order_no → ord_pay_group.pay_group_no`、`stl_payment_operation.buyer_no → usr_account.user_no（同时匹配 stl_payment_operation.tenant_no = usr_account.tenant_no）`、`stl_payment_operation.entity_no → mch_entity.entity_no`、`stl_payment_operation.store_no → mch_store.store_no`、`stl_payment_operation.actor_account_no → mch_account.mch_account_no（同时匹配 stl_payment_operation.tenant_no = mch_account.tenant_no）`

### 评价 `rvw_*`（3 张）

![评价表关系](../diagrams/db-rvw.svg)

| 表 | 说明 |
|---|---|
| `rvw_appeal` | 商家对差评的申诉（P-13.1.3 裁决入口） |
| `rvw_review` | 商品评价（含三维分） |
| `rvw_review_like` | 评价点赞明细（likeCount 的真源） |

**跨域引用**：`rvw_appeal.entity_no → mch_entity.entity_no`、`rvw_review.sub_order_no → ord_store_order.store_order_no`、`rvw_review.order_no → ord_pay_group.pay_group_no`、`rvw_review.goods_no → prd_goods.goods_no`、`rvw_review.sku_no → prd_sku.sku_no`、`rvw_review.entity_no → mch_entity.entity_no`、`rvw_review.user_no → usr_account.user_no`、`rvw_review.store_no → mch_store.store_no`、`rvw_review_like.user_no → usr_account.user_no`

### 消息与客服 `msg_*`（1 张）

![消息与客服表关系](../diagrams/db-msg.svg)

| 表 | 说明 |
|---|---|
| `msg_faq` | 常见问题（帮助中心） |

### 内容 `cnt_*`（4 张）

![内容表关系](../diagrams/db-cnt.svg)

| 表 | 说明 |
|---|---|
| `cnt_post` | 种草内容与审核结果 |
| `cnt_question` | 商品问答 |
| `cnt_ranking` | 榜单配置 |
| `cnt_material` | 运营素材 |

**跨域引用**：`cnt_post.community_no → cmt_community.community_no`、`cnt_post.sku_no → prd_sku.sku_no`、`cnt_question.sku_no → prd_sku.sku_no`、`cnt_question.goods_no → prd_goods.goods_no`

### 会员 `mbr_*`（18 张）

![会员表关系](../diagrams/db-mbr.svg)

| 表 | 说明 |
|---|---|
| `mbr_setting` | 会员经营口径：按主体还是按门店 |
| `mbr_member` | 会员：一个人与一家主体的关系 |
| `mbr_member_store` | 会员在某家门店的往来与分层。单店主体不写这张表 |
| `mbr_member_source` | 会员来源明细：哪家店、哪条链接、谁发的、谁录的、因哪场活动 |
| `mbr_tag` | 标签字典：tag_no 不可变、name 可改。不存人数，要用时 COUNT |
| `mbr_member_tag` | 会员标签关系：只存标签号，文本在字典里 |
| `mbr_tag_merge_log` | 标签合并留痕：合并不可逆 |
| `mbr_segment` | 人群：发券、活动受众、触达共用同一份条件 |
| `mbr_reach_log` | 触达记录：频次闸查它，效果也算它 |
| `mbr_reach_task` | 触达批次：发出去的每一次 |
| `mbr_identity_ticket` | 统一会员识别凭证，扫码不等于扣款同意 |
| `mbr_scope_member` | — |
| `mbr_store_profile` | — |
| `mbr_scope_legacy_link` | — |
| `mbr_guest_registration` | Shared member guest registration and unique claim |
| `mbr_brand_audience_snapshot` | — |
| `mbr_level_rule` | — |
| `mbr_reach_recipient` | 预约触达逐人结果，按到期名单续跑 |

**跨域引用**：`mbr_setting.entity_no → mch_entity.entity_no`、`mbr_member.entity_no → mch_entity.entity_no`、`mbr_member.person_no → usr_person.person_no`、`mbr_member.first_store_no → mch_store.store_no`、`mbr_member_store.entity_no → mch_entity.entity_no`、`mbr_member_store.store_no → mch_store.store_no`、`mbr_member_source.entity_no → mch_entity.entity_no`、`mbr_member_source.store_no → mch_store.store_no`、`mbr_member_source.inviter_user_no → usr_account.user_no`、`mbr_member_source.activity_no → pmt_activity.activity_no`、`mbr_tag.entity_no → mch_entity.entity_no`、`mbr_member_tag.entity_no → mch_entity.entity_no`、`mbr_tag_merge_log.entity_no → mch_entity.entity_no`、`mbr_segment.entity_no → mch_entity.entity_no`、`mbr_reach_log.entity_no → mch_entity.entity_no`、`mbr_reach_log.task_no → notify_push_task.task_no`、`mbr_reach_task.task_no → notify_push_task.task_no`、`mbr_reach_task.entity_no → mch_entity.entity_no`、`mbr_identity_ticket.user_no → usr_account.user_no`、`mbr_identity_ticket.entity_no → mch_entity.entity_no`、`mbr_identity_ticket.store_no → mch_store.store_no`、`mbr_identity_ticket.customer_no → sv_customer_identity.customer_no`、`mbr_identity_ticket.issuer_no → sv_issuer.issuer_no`、`mbr_scope_member.customer_no → sv_customer_identity.customer_no`、`mbr_scope_member.first_store_no → mch_store.store_no`、`mbr_store_profile.customer_no → sv_customer_identity.customer_no`、`mbr_store_profile.store_no → mch_store.store_no`、`mbr_store_profile.entity_no → mch_entity.entity_no`、`mbr_guest_registration.entity_no → mch_entity.entity_no`、`mbr_guest_registration.store_no → mch_store.store_no`、`mbr_brand_audience_snapshot.management_no → mch_management_space.management_no`、`mbr_brand_audience_snapshot.brand_no → mch_brand.brand_no`、`mbr_brand_audience_snapshot.legal_entity_no → mch_entity.entity_no（同时匹配 mbr_brand_audience_snapshot.tenant_no = mch_entity.tenant_no）`、`mbr_level_rule.entity_no → mch_entity.entity_no`、`mbr_reach_recipient.task_no → notify_push_task.task_no`

### 券与活动 `pmt_*`（44 张）

![券与活动表关系](../diagrams/db-pmt.svg)

| 表 | 说明 |
|---|---|
| `pmt_coupon` | 券模板：权益 × 门槛 × 范围 × 有效期 × 发放 × 核销 × 次数 |
| `pmt_coupon_scope` | 券的适用范围（规则）。scope_desc 只是文案 |
| `pmt_user_coupon` | 用户券：发到某个人手上的那一张，有自己的有效期 |
| `pmt_coupon_issue` | 发放批次：发给谁、发了多少、跳过多少、谁发的 |
| `pmt_apply` | 优惠发生记录：一单命中了什么、一张券被用了几次，线上线下同一张表 |
| `pmt_activity` | 活动：触发条件 × 优惠形式 × 排期 × 限量 |
| `pmt_activity_audience` | 活动受众：一行都没有 = 对所有人生效 |
| `pmt_activity_goods` | 活动作用范围。用表不用 TEXT：要反查「这个商品在哪些活动里」 |
| `pmt_period` | 集单的一期。份数与金额不存，从订单现算 |
| `pmt_enrollment` | 平台活动报名单 |
| `pmt_enrollment_goods` | 报名的商品 |
| `pmt_activity_rule` | 自己组合：多条件 × 多利益。有行时优先于主表的单条触发 × 利益 |
| `pmt_preset_template` | 活动与付费权益产品统一预置目录 |
| `pmt_activity_version` | 不可变活动发布规则，不拥有权益余次 |
| `pmt_activity_scope` | 活动参与范围；权益使用范围在pay快照中 |
| `pmt_recharge_tier` | 储值活动精确档位规则 |
| `pmt_activity_budget` | 活动跨版本总名额与营销预算 |
| `pmt_activity_participant` | 跨版本个人参与计数 |
| `pmt_activity_reservation` | 营销参与凭证与预算预留 |
| `pmt_effect_projection` | 非权威可重建营销统计，量纲分开 |
| `pmt_command_dedup` | 写接口幂等结果，与本域业务变更同事务 |
| `pmt_benefit_intent` | 活动或领券中心的真实发放来源 |
| `pmt_recharge_intent` | 核心活动的真实储值来源 |
| `pmt_migration_decision` | 核心源迁移永久提交决定，不是目标导入 |
| `pmt_migration_source` | 原模板到永久迁移决定的唯一绑定 |
| `pmt_migration_return` | 迁入前旧券核销的真实退回决定及支付确认 |
| `pmt_pay_coupon_projection` | 实际pay发券完成事实的core身份及券包投影，不是第二份权益账户 |
| `pmt_sv_release_link` | — |
| `pmt_sv_approval` | — |
| `pmt_brand_activity_owner` | — |
| `pmt_brand_coupon_source` | — |
| `pmt_brand_coupon_command` | — |
| `pmt_brand_marketing_command` | — |
| `pmt_brand_cost_rule` | — |
| `pmt_brand_cost_snapshot` | — |
| `pmt_brand_cost_source` | — |
| `pmt_brand_cost_statement` | — |
| `pmt_brand_cost_fact` | — |
| `pmt_coupon_version` | Core 商家券不可变模板版本 |
| `pmt_quota` | 跨版本活动总预算与每人参与额度 |
| `pmt_reservation` | 营销参与凭证与预算预留 |
| `pmt_invite` | 裂变邀请：谁邀请了谁、是否达成、奖励发了没有 |
| `pmt_group` | 团：一次开团的实例 |
| `pmt_group_member` | 团成员 |

**跨域引用**：`pmt_coupon.coupon_no → mkt_coupon.coupon_no`、`pmt_coupon.entity_no → mch_entity.entity_no`、`pmt_coupon.template_version_no → ent_template.version_no（同时匹配 pmt_coupon.tenant_no = ent_template.tenant_no）`、`pmt_coupon_scope.coupon_no → mkt_coupon.coupon_no`、`pmt_user_coupon.coupon_no → mkt_coupon.coupon_no`、`pmt_user_coupon.user_no → usr_account.user_no`、`pmt_user_coupon.entity_no → mch_entity.entity_no`、`pmt_user_coupon.order_no → ord_pay_group.pay_group_no`、`pmt_user_coupon.template_version_no → ent_template.version_no（同时匹配 pmt_user_coupon.tenant_no = ent_template.tenant_no）`、`pmt_coupon_issue.coupon_no → mkt_coupon.coupon_no`、`pmt_coupon_issue.entity_no → mch_entity.entity_no`、`pmt_coupon_issue.segment_no → mbr_segment.segment_no`、`pmt_coupon_issue.template_version_no → ent_template.version_no（同时匹配 pmt_coupon_issue.tenant_no = ent_template.tenant_no）`、`pmt_apply.user_no → usr_account.user_no`、`pmt_apply.entity_no → mch_entity.entity_no`、`pmt_apply.store_no → mch_store.store_no`、`pmt_apply.order_no → ord_pay_group.pay_group_no`、`pmt_apply.sub_order_no → ord_store_order.store_order_no`、`pmt_activity.entity_no → mch_entity.entity_no`、`pmt_activity.store_no → mch_store.store_no`、`pmt_activity_audience.entity_no → mch_entity.entity_no`、`pmt_activity_goods.entity_no → mch_entity.entity_no`、`pmt_period.entity_no → mch_entity.entity_no`、`pmt_enrollment.entity_no → mch_entity.entity_no`、`pmt_enrollment_goods.goods_no → prd_goods.goods_no`、`pmt_activity_participant.user_no → usr_account.user_no`、`pmt_activity_reservation.user_no → usr_account.user_no`、`pmt_activity_reservation.entity_no → mch_entity.entity_no`、`pmt_activity_reservation.store_no → mch_store.store_no`、`pmt_effect_projection.entity_no → mch_entity.entity_no`、`pmt_effect_projection.store_no → mch_store.store_no`、`pmt_benefit_intent.user_no → usr_account.user_no`、`pmt_recharge_intent.recharge_no → sv_recharge.recharge_no（同时匹配 pmt_recharge_intent.tenant_no = sv_recharge.tenant_no）`、`pmt_recharge_intent.entity_no → mch_entity.entity_no`、`pmt_migration_decision.plan_no → ent_migration_plan.plan_no（同时匹配 pmt_migration_decision.tenant_no = ent_migration_plan.tenant_no）`、`pmt_migration_decision.entity_no → mch_entity.entity_no`、`pmt_migration_return.entity_no → mch_entity.entity_no`、`pmt_migration_return.order_no → ord_pay_group.pay_group_no`、`pmt_pay_coupon_projection.instance_no → ent_instance.instance_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_instance.tenant_no）`、`pmt_pay_coupon_projection.user_no → usr_account.user_no`、`pmt_pay_coupon_projection.entity_no → mch_entity.entity_no`、`pmt_pay_coupon_projection.target_template_no → ent_template.template_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_template.tenant_no）`、`pmt_pay_coupon_projection.template_version_no → ent_template.version_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_template.tenant_no）`、`pmt_pay_coupon_projection.grant_no → ent_grant.grant_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_grant.tenant_no）`、`pmt_sv_release_link.management_no → mch_management_space.management_no`、`pmt_sv_release_link.store_no → mch_store.store_no`、`pmt_sv_release_link.entity_no → mch_entity.entity_no`、`pmt_sv_release_link.issuer_no → sv_issuer.issuer_no`、`pmt_sv_release_link.release_no → sv_release.release_no`、`pmt_sv_approval.store_no → mch_store.store_no`、`pmt_sv_approval.management_no → mch_management_space.management_no`、`pmt_brand_activity_owner.management_no → mch_management_space.management_no`、`pmt_brand_activity_owner.brand_no → mch_brand.brand_no`、`pmt_brand_activity_owner.entity_no → mch_entity.entity_no`、`pmt_brand_coupon_source.management_no → mch_management_space.management_no`、`pmt_brand_coupon_source.brand_no → mch_brand.brand_no`、`pmt_brand_coupon_source.entity_no → mch_entity.entity_no`、`pmt_brand_coupon_command.command_no → mch_resource_command.command_no`、`pmt_brand_coupon_command.management_no → mch_management_space.management_no`、`pmt_brand_coupon_command.brand_no → mch_brand.brand_no`、`pmt_brand_coupon_command.entity_no → mch_entity.entity_no`、`pmt_brand_marketing_command.management_no → mch_management_space.management_no`、`pmt_brand_marketing_command.brand_no → mch_brand.brand_no`、`pmt_brand_marketing_command.entity_no → mch_entity.entity_no`、`pmt_brand_cost_rule.management_no → mch_management_space.management_no`、`pmt_brand_cost_rule.brand_no → mch_brand.brand_no`、`pmt_brand_cost_rule.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_rule.tenant_no = mch_entity.tenant_no）`、`pmt_brand_cost_snapshot.management_no → mch_management_space.management_no`、`pmt_brand_cost_snapshot.brand_no → mch_brand.brand_no`、`pmt_brand_cost_snapshot.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_snapshot.tenant_no = mch_entity.tenant_no）`、`pmt_brand_cost_source.order_no → ord_pay_group.pay_group_no`、`pmt_brand_cost_source.sub_order_no → ord_store_order.store_order_no`、`pmt_brand_cost_source.store_no → mch_store.store_no`、`pmt_brand_cost_statement.management_no → mch_management_space.management_no`、`pmt_brand_cost_statement.brand_no → mch_brand.brand_no`、`pmt_brand_cost_statement.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_statement.tenant_no = mch_entity.tenant_no）`、`pmt_brand_cost_statement.expense_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_statement.tenant_no = mch_entity.tenant_no）`、`pmt_brand_cost_statement.statement_no → pts_store_statement.position_no`、`pmt_brand_cost_fact.event_no → sys_outbox.event_no`、`pmt_brand_cost_fact.expense_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_fact.tenant_no = mch_entity.tenant_no）`、`pmt_brand_cost_fact.statement_no → pts_store_statement.position_no`、`pmt_coupon_version.coupon_no → mkt_coupon.coupon_no`、`pmt_coupon_version.entity_no → mch_entity.entity_no`、`pmt_quota.quota_no → sv_issue_quota.quota_no`、`pmt_quota.user_no → usr_account.user_no`、`pmt_reservation.quota_no → sv_issue_quota.quota_no`、`pmt_reservation.user_no → usr_account.user_no`、`pmt_reservation.entity_no → mch_entity.entity_no`、`pmt_reservation.store_no → mch_store.store_no`、`pmt_invite.inviter_user_no → usr_account.user_no`、`pmt_invite.store_no → mch_store.store_no`、`pmt_group.goods_no → prd_goods.goods_no`、`pmt_group.sku_no → prd_sku.sku_no`、`pmt_group.entity_no → mch_entity.entity_no`、`pmt_group.pickup_no → cmt_pickup_point.pickup_no`、`pmt_group_member.user_no → usr_account.user_no`、`pmt_group_member.sub_order_no → ord_store_order.store_order_no`

### 系统 `sys_*`（41 张）

![系统表关系](../diagrams/db-sys.svg)

| 表 | 说明 |
|---|---|
| `sys_audit_log` | 操作审计（append-only） |
| `sys_channel_category_rule` | 端 × 品类 可售规则（iOS IAP 约束等） |
| `sys_idempotent` | 幂等记录：下单/支付/退款/核销必接 |
| `sys_industry` | 行业注册表：商家的基础属性，平台维护。通道准入（能否小微）按它判 |
| `sys_legal_form` | 法律形态注册表（小微/个体户/企业）：表管通道映射与资质要求，类型管取值 |
| `sys_outbox` | 事务性发件箱：业务与事件同事务落库 |
| `sys_pay_channel` | 支付通道注册表：取值域与能力位。积分抵扣是否可用由 supports_subsidy 决定 |
| `sys_ops_staff` | 平台运营账号（与商家账号 mch_account 是两套人，键 staff_no 从此只有一个含义） |
| `sys_auth_code` | 类目授权码：按码授权，不按类目节点 |
| `sys_setting` | 平台可调参数：一行一组，值为 JSON |
| `sys_region` | 行政区划：省/市/区县/街道四级，国家统计局口径 |
| `sys_function` | 功能（菜单分区） |
| `sys_function_point` | 功能点（菜单叶子 / 可授权的最小动作） |
| `sys_role` | 角色 |
| `sys_role_point` | 角色 × 功能点。**后端未实现的功能点照样建关联** —— 补齐那天翻个状态就能用，不用重配角色 |
| `sys_role_member` | 人员 × 角色。**唯一键含 role_code —— 这就是「一人多角色」的落点**。B 端真源仍是 mch_store_role（V18 已为多角色放宽唯一键），这里只装运营端 |
| `sys_notify_log` | 短信/邮件发送记录 |
| `sys_job_run` | 定时任务运行记录（一个任务一行） |
| `sys_merchant_plan_def` | 增值包档位定义 |
| `sys_media_asset` | 图片资产记账：空间统计与回收清单的唯一依据 |
| `sys_media_purge_batch` | 图片回收批次：一次人工确认对应一行 |
| `sys_pay_channel_rate` | 通道费率：通道 × 支付方式 × 主体形态，按生效时间分版本 |
| `sys_event_consumed` | 事件级幂等：一个事件在一个消费者上只生效一次 |
| `sys_market` | 市场主数据。归 pay —— 币种与账期口径是资金域的知识 |
| `sys_pay_channel_market` | 通道在哪些市场可用。无行=不限市场 |
| `sys_banned_word` | 平台禁售词：商品标题提审前置校验 |
| `sys_sequence` | 号段序列表（ADR-035）：订单号等自增序列的 DB 游标 |
| `sys_outbox_stream` | — |
| `sys_outbox_delivery` | — |
| `sys_outbox_operation` | — |
| `sys_app_version` | App 版本策略（最新版 / 最低支持版 / 更新说明 / 商店地址） |
| `sys_store_industry` | 平台行业与子行业：子行业决定建店经营类型，不影响方案 |
| `sys_auth_captcha_state` | — |
| `sys_auth_captcha_rate` | — |
| `sys_api_resource` | 网关接口资源：一条链接在哪、要什么权限 |
| `sys_api_resource_point` | 网关接口资源涉及的权限码 |
| `sys_ops_api_key` | — |
| `sys_approval` | 轻量审批：谁对哪个业务对象提了申请、谁批的、结果 |
| `sys_dict_item` | 统一字典：经营类型与子行业、进件行业、主体类型、市场、行政区划、计量单位、类目授权码、渠道产品、支付渠道、支付产品各是一个字典类型 |
| `sys_api_action_rule` | — |
| `sys_number_range` | 发号计数：一个前缀或名字一行 |

**跨域引用**：`sys_idempotent.user_no → usr_account.user_no`、`sys_ops_staff.merchant_no → mch_entity.entity_no`、`sys_ops_staff.community_no → cmt_community.community_no`、`sys_ops_staff.pickup_no → cmt_pickup_point.pickup_no`、`sys_region.owner_entity_no → mch_entity.entity_no`、`sys_role.entity_no → mch_entity.entity_no`、`sys_role_point.entity_no → mch_entity.entity_no`、`sys_media_asset.entity_no → mch_entity.entity_no`、`sys_media_asset.store_no → mch_store.store_no`、`sys_approval.entity_no → mch_entity.entity_no`、`sys_approval.store_no → mch_store.store_no`、`sys_approval.instance_no → ent_instance.instance_no（同时匹配 sys_approval.tenant_no = ent_instance.tenant_no）`、`sys_dict_item.owner_entity_no → mch_entity.entity_no`

### 储值 `sv_*`（29 张）

![储值表关系](../diagrams/db-sv.svg)

| 表 | 说明 |
|---|---|
| `sv_account` | 金额储值账户，不持有活动预算 |
| `sv_recharge` | 充值实收与活动凭证快照 |
| `sv_lot` | 金额充值批次与历史使用约定 |
| `sv_voucher` | 金额变化不可变凭证 |
| `sv_entry` | 金额凭证的批次分录 |
| `sv_user_store_index` | 目录投影，无余额冗余 |
| `sv_posting_line` | 储值请求权与商家义务的内部平衡分录 |
| `sv_hold_allocation` | 储值预占分配，状态统一在ent_use_intent |
| `sv_recharge_plan` | 门店独立固定金额储值方案 |
| `sv_recharge_plan_version` | 储值方案不可变金额和使用范围 |
| `sv_statement` | 储值与核销收支展示投影，资金真源仍为凭证 |
| `sv_customer_identity` | 可信人档与已验证登录账号绑定，不存资金 |
| `sv_issuer` | — |
| `sv_issuer_version` | — |
| `sv_issuer_store_access` | — |
| `sv_release` | — |
| `sv_release_tier` | — |
| `sv_issue_quota` | — |
| `sv_issue_quota_reservation` | — |
| `sv_customer_issuer_index` | — |
| `sv_issue_policy` | — |
| `sv_issue_policy_version` | — |
| `sv_clearing_entry` | — |
| `sv_settlement_bill` | — |
| `sv_settlement_bill_item` | — |
| `sv_settlement_payment` | — |
| `sv_settlement_event` | — |
| `sv_activity_daily_summary` | — |
| `sv_financial_membership_change` | — |

**跨域引用**：`sv_account.user_no → usr_account.user_no`、`sv_account.entity_no → mch_entity.entity_no`、`sv_account.store_no → mch_store.store_no`、`sv_recharge.activity_no → pmt_activity.activity_no`、`sv_recharge.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_recharge.tenant_no = pmt_activity_version.tenant_no）`、`sv_recharge.user_no → usr_account.user_no`、`sv_recharge.entity_no → mch_entity.entity_no`、`sv_recharge.store_no → mch_store.store_no`、`sv_recharge.collection_entity_no → mch_entity.entity_no`、`sv_recharge.settlement_entity_no → mch_entity.entity_no`、`sv_recharge.quota_reservation_no → pmt_reservation.reservation_no（同时匹配 sv_recharge.tenant_no = pmt_reservation.tenant_no）`、`sv_lot.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_lot.tenant_no = pmt_activity_version.tenant_no）`、`sv_lot.recharge_store_no → mch_store.store_no`、`sv_lot.collection_entity_no → mch_entity.entity_no`、`sv_lot.settlement_entity_no → mch_entity.entity_no`、`sv_voucher.usage_no → ent_usage.usage_no（同时匹配 sv_voucher.tenant_no = ent_usage.tenant_no）`、`sv_voucher.after_sale_no → ord_after_sale.after_sale_no`、`sv_user_store_index.user_no → usr_account.user_no`、`sv_user_store_index.entity_no → mch_entity.entity_no`、`sv_user_store_index.store_no → mch_store.store_no`、`sv_recharge_plan.entity_no → mch_entity.entity_no`、`sv_recharge_plan.store_no → mch_store.store_no`、`sv_statement.user_no → usr_account.user_no`、`sv_statement.entity_no → mch_entity.entity_no`、`sv_statement.store_no → mch_store.store_no`、`sv_statement.operating_entity_no → mch_entity.entity_no`、`sv_statement.settlement_entity_no → mch_entity.entity_no`、`sv_customer_identity.user_no → usr_account.user_no`、`sv_issuer_version.settlement_entity_no → mch_entity.entity_no`、`sv_issuer_store_access.store_no → mch_store.store_no`、`sv_issuer_store_access.operating_entity_no → mch_entity.entity_no`、`sv_release.activity_no → pmt_activity.activity_no`、`sv_release.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_release.tenant_no = pmt_activity_version.tenant_no）`、`sv_issue_quota.store_no → mch_store.store_no`、`sv_issue_policy.management_no → mch_management_space.management_no`、`sv_clearing_entry.usage_no → ent_usage.usage_no（同时匹配 sv_clearing_entry.tenant_no = ent_usage.tenant_no）`、`sv_clearing_entry.recharge_store_no → mch_store.store_no`、`sv_clearing_entry.payer_entity_no → mch_entity.entity_no`、`sv_clearing_entry.payee_entity_no → mch_entity.entity_no`、`sv_settlement_bill.payer_entity_no → mch_entity.entity_no`、`sv_settlement_bill.payee_entity_no → mch_entity.entity_no`、`sv_settlement_payment.payment_no → stl_payment.payment_no`、`sv_settlement_payment.payer_entity_no → mch_entity.entity_no`、`sv_settlement_payment.payee_entity_no → mch_entity.entity_no`、`sv_settlement_event.event_no → sys_outbox.event_no`、`sv_settlement_event.command_no → mch_resource_command.command_no`、`sv_activity_daily_summary.activity_no → pmt_activity.activity_no`、`sv_financial_membership_change.change_no → mch_brand_change.change_no`、`sv_financial_membership_change.store_no → mch_store.store_no`、`sv_financial_membership_change.operating_entity_no → mch_entity.entity_no`

### 统一打印 `prn_*`（25 张）

![统一打印表关系](../diagrams/db-prn.svg)

| 表 | 说明 |
|---|---|
| `prn_device` | — |
| `prn_template` | — |
| `prn_route` | — |
| `prn_job` | — |
| `prn_attempt` | — |
| `prn_agent` | 门店本地执行代理及配对状态 |
| `prn_printer` | 物理打印机主档及当前连接 |
| `prn_credential_version` | 云端连接的加密凭据历史与保留闸门 |
| `prn_printer_runtime` | 单物理机投递仲裁与未决任务闸门 |
| `prn_template_catalog` | 模板头及已发布版本指针 |
| `prn_template_version` | 不可变打印模板版本 |
| `prn_route_catalog` | 门店场景路由集头及版本指针 |
| `prn_route_version` | 不可变有序路由规则与目标快照 |
| `prn_scene_policy` | 门店场景触发监控与通知策略 |
| `prn_policy_version` | 不可变场景策略历史，供历史业务事实对账 |
| `prn_request` | 可靠打印需求，包括未能生成任务的需求 |
| `prn_batch` | 打印需求的一次初打或补打加印批次 |
| `prn_receipt` | 验签通过后的原始回执和查询证据收件箱 |
| `prn_operation` | 业务写命令的幂等台账及异步结果 |
| `prn_incident` | 去重故障待办与恢复状态 |
| `prn_store_stream` | 每门店变更流提交有序的序列分配锁 |
| `prn_action_log` | 关键状态变更与人工操作追加审计 |
| `prn_reconcile_cursor` | 业务事实对账游标与租约 |
| `prn_simulation_run` | 独立模拟执行账，不产生生产打印任务 |
| `prn_export_task` | PDF生成任务及私有文件记账 |

**跨域引用**：`prn_device.entity_no → mch_entity.entity_no`、`prn_device.store_no → mch_store.store_no`、`prn_template.entity_no → mch_entity.entity_no`、`prn_template.store_no → mch_store.store_no`、`prn_route.entity_no → mch_entity.entity_no`、`prn_route.store_no → mch_store.store_no`、`prn_job.entity_no → mch_entity.entity_no`、`prn_job.store_no → mch_store.store_no`、`prn_job.template_version_no → ent_template.version_no（同时匹配 prn_job.tenant_no = ent_template.tenant_no）`、`prn_attempt.entity_no → mch_entity.entity_no`、`prn_attempt.store_no → mch_store.store_no`、`prn_agent.entity_no → mch_entity.entity_no`、`prn_agent.store_no → mch_store.store_no`、`prn_printer.entity_no → mch_entity.entity_no`、`prn_printer.store_no → mch_store.store_no`、`prn_credential_version.entity_no → mch_entity.entity_no`、`prn_printer_runtime.entity_no → mch_entity.entity_no`、`prn_template_catalog.entity_no → mch_entity.entity_no`、`prn_template_catalog.store_no → mch_store.store_no`、`prn_template_version.entity_no → mch_entity.entity_no`、`prn_template_version.template_version_no → ent_template.version_no（同时匹配 prn_template_version.tenant_no = ent_template.tenant_no）`、`prn_route_catalog.entity_no → mch_entity.entity_no`、`prn_route_catalog.store_no → mch_store.store_no`、`prn_route_version.entity_no → mch_entity.entity_no`、`prn_scene_policy.entity_no → mch_entity.entity_no`、`prn_scene_policy.store_no → mch_store.store_no`、`prn_policy_version.entity_no → mch_entity.entity_no`、`prn_request.entity_no → mch_entity.entity_no`、`prn_request.store_no → mch_store.store_no`、`prn_request.order_no → ord_pay_group.pay_group_no`、`prn_request.sub_order_no → ord_store_order.store_order_no`、`prn_batch.entity_no → mch_entity.entity_no`、`prn_batch.store_no → mch_store.store_no`、`prn_receipt.entity_no → mch_entity.entity_no`、`prn_operation.entity_no → mch_entity.entity_no`、`prn_operation.store_no → mch_store.store_no`、`prn_incident.entity_no → mch_entity.entity_no`、`prn_incident.store_no → mch_store.store_no`、`prn_store_stream.entity_no → mch_entity.entity_no`、`prn_store_stream.store_no → mch_store.store_no`、`prn_action_log.entity_no → mch_entity.entity_no`、`prn_action_log.store_no → mch_store.store_no`、`prn_reconcile_cursor.entity_no → mch_entity.entity_no`、`prn_reconcile_cursor.store_no → mch_store.store_no`、`prn_simulation_run.entity_no → mch_entity.entity_no`、`prn_simulation_run.store_no → mch_store.store_no`、`prn_export_task.entity_no → mch_entity.entity_no`、`prn_export_task.store_no → mch_store.store_no`

### 支付权益 `ent_*`（25 张）

![支付权益表关系](../diagrams/db-ent.svg)

| 表 | 说明 |
|---|---|
| `ent_template` | 卡券模板：每行一版；发出的券按当时那一版执行 |
| `ent_issue_policy` | 支付发行授权控制，不等同core营销预算 |
| `ent_issue_recipient` | 支付模板个人发行限制，防并发多领 |
| `ent_grant` | 发放记录：发给了谁、因为什么 |
| `ent_instance` | 持有的卡券：顾客手里的一张，剩多少 |
| `ent_ledger` | 卡券流水：每次增减 |
| `ent_issue_batch` | 批量发放：一次发给一批人 |
| `ent_period_bucket` | 服务日额度计数，跨日释放回原bucket |
| `ent_use_intent` | 使用意向：下单时占住哪张券 |
| `ent_use_allocation` | 券卡预占分配，金额折扣分摊不是金额余额 |
| `ent_usage` | 使用记录：用了哪张卡券、抵了多少 |
| `ent_use_proposal` | 核销预览及报价，创建不扣减资产 |
| `ent_use_reversal` | 既有订单券受限内部补偿，不开放储值退款 |
| `ent_code_token` | 券码定位凭证，存摘要不存明码 |
| `ent_sale_reservation` | 付款前发行容量预留，不创建权益实例 |
| `ent_owner_registry` | 迁移时明确唯一权威归属，不靠查不到兜底 |
| `ent_migration_stage` | 加密源证据暂存，非导入许可 |
| `ent_migration_alias` | 冻结双源同号认领，不是接管许可 |
| `ent_legacy_coupon_operation` | 旧ORDER券跨店准备确认与真实源回补 |
| `ent_migration_plan` | 固定加密迁入目标清单，非提交或导入许可 |
| `ent_migration_import` | 支付原子迁入回执，无新发放消息 |
| `ent_migration_asset` | 原实例与迁入基线映射，归档行不建金融实例 |
| `ent_migration_usage` | 原PMT核销到真实历史展示记录的不可变映射 |
| `ent_migration_return` | 迁入前真实核销的支付次数回补回执，不是现金退款 |
| `ent_legacy_coupon_issue` | 原券入口与正常支付发行批次的固定关联 |

**跨域引用**：`ent_template.entity_no → mch_entity.entity_no`、`ent_template.store_no → mch_store.store_no`、`ent_template.issuer_no → sv_issuer.issuer_no`、`ent_template.activity_no → pmt_activity.activity_no`、`ent_template.management_no → mch_management_space.management_no`、`ent_template.brand_no → mch_brand.brand_no`、`ent_template.cost_rule_version_no → pmt_brand_cost_rule.rule_version_no（同时匹配 ent_template.tenant_no = pmt_brand_cost_rule.tenant_no）`、`ent_template.review_no → rvw_review.review_no`、`ent_issue_recipient.user_no → usr_account.user_no`、`ent_grant.activity_no → pmt_activity.activity_no`、`ent_grant.activity_version_no → pmt_activity_version.version_no（同时匹配 ent_grant.tenant_no = pmt_activity_version.tenant_no）`、`ent_grant.user_no → usr_account.user_no`、`ent_grant.entity_no → mch_entity.entity_no`、`ent_grant.store_no → mch_store.store_no`、`ent_grant.quota_reservation_no → pmt_reservation.reservation_no（同时匹配 ent_grant.tenant_no = pmt_reservation.tenant_no）`、`ent_instance.user_no → usr_account.user_no`、`ent_instance.entity_no → mch_entity.entity_no`、`ent_instance.store_no → mch_store.store_no`、`ent_instance.order_no → ord_pay_group.pay_group_no`、`ent_issue_batch.entity_no → mch_entity.entity_no`、`ent_issue_batch.segment_no → mbr_segment.segment_no`、`ent_use_intent.user_no → usr_account.user_no`、`ent_use_intent.entity_no → mch_entity.entity_no`、`ent_use_intent.store_no → mch_store.store_no`、`ent_usage.activity_no → pmt_activity.activity_no`、`ent_usage.activity_version_no → pmt_activity_version.version_no（同时匹配 ent_usage.tenant_no = pmt_activity_version.tenant_no）`、`ent_usage.after_sale_no → ord_after_sale.after_sale_no`、`ent_usage.user_no → usr_account.user_no`、`ent_usage.entity_no → mch_entity.entity_no`、`ent_usage.store_no → mch_store.store_no`、`ent_usage.sub_order_no → ord_store_order.store_order_no`、`ent_use_proposal.user_no → usr_account.user_no`、`ent_use_proposal.entity_no → mch_entity.entity_no`、`ent_use_reversal.after_sale_no → ord_after_sale.after_sale_no`、`ent_code_token.user_no → usr_account.user_no`、`ent_code_token.entity_no → mch_entity.entity_no`、`ent_sale_reservation.user_no → usr_account.user_no`、`ent_sale_reservation.entity_no → mch_entity.entity_no`、`ent_migration_stage.entity_no → mch_entity.entity_no`、`ent_migration_alias.entity_no → mch_entity.entity_no`、`ent_legacy_coupon_operation.checkout_no → ord_legacy_coupon_checkout.checkout_no（同时匹配 ent_legacy_coupon_operation.tenant_no = ord_legacy_coupon_checkout.tenant_no）`、`ent_legacy_coupon_operation.user_no → usr_account.user_no`、`ent_legacy_coupon_operation.entity_no → mch_entity.entity_no`、`ent_legacy_coupon_operation.source_order_no → ord_pay_group.pay_group_no（同时匹配 ent_legacy_coupon_operation.tenant_no = ord_pay_group.tenant_no）`、`ent_migration_plan.entity_no → mch_entity.entity_no`、`ent_migration_import.entity_no → mch_entity.entity_no`、`ent_migration_return.return_no → pmt_migration_return.return_no（同时匹配 ent_migration_return.tenant_no = pmt_migration_return.tenant_no）`、`ent_migration_return.user_no → usr_account.user_no`、`ent_migration_return.entity_no → mch_entity.entity_no`、`ent_legacy_coupon_issue.entity_no → mch_entity.entity_no`

### 支付支持 `pay_*`（14 张）

![支付支持表关系](../diagrams/db-pay.svg)

| 表 | 说明 |
|---|---|
| `pay_risk_shadow_log` | 资金风控影子期日志。影子期专用，定阈值后可删 |
| `pay_setting` | 支付域设置。归 pay —— D2 拆库时跟着支付域走 |
| `pay_ent_command_dedup` | 写接口幂等结果，与本域业务变更同事务 |
| `pay_ent_outbox` | pay权益事件发件箱；core统一Outbox负责最终投递 |
| `pay_ent_inbox` | pay跨域事件幂等收件箱 |
| `pay_ent_source_fence` | 防止已取消来源被晚到的prepare再次预占 |
| `pay_ent_exception` | 受控异常处置与对账差异 |
| `pay_ent_exception_action` | 异常原号恢复动作审计 |
| `pay_ent_recon_run` | pay分量纲对账批次；只记录差异不自动调平 |
| `pay_ent_recon_diff` | pay对账差异事实；恢复始终指向原操作 |
| `pay_document_sequence` | — |
| `pay_document_number` | — |
| `pay_platform_collection_head` | — |
| `pay_platform_collection_profile` | — |

**跨域引用**：`pay_risk_shadow_log.entity_no → mch_entity.entity_no`、`pay_ent_outbox.event_no → sys_outbox.event_no`、`pay_ent_inbox.event_no → sys_outbox.event_no`、`pay_ent_source_fence.user_no → usr_account.user_no`、`pay_ent_source_fence.entity_no → mch_entity.entity_no`、`pay_ent_exception.entity_no → mch_entity.entity_no`、`pay_ent_exception_action.entity_no → mch_entity.entity_no`、`pay_ent_recon_run.entity_no → mch_entity.entity_no`、`pay_ent_recon_diff.entity_no → mch_entity.entity_no`

### 通知 `notify_*`（9 张）

![通知表关系](../diagrams/db-notify.svg)

| 表 | 说明 |
|---|---|
| `notify_channel` | 触达渠道注册表 |
| `notify_push_task` | 平台营销广播推送任务 |
| `notify_stored_value_task` | — |
| `notify_message` | 站内消息 |
| `notify_template` | 消息模板。停用即刻生效，引用它的推送发不出去 |
| `notify_scene_channel` | 场景×通道触达配置 |
| `notify_push_token` | App 推送设备绑定 |
| `notify_subscribe` | 订阅消息授权 |
| `notify_ticket` | 客服工单 |

**跨域引用**：`notify_stored_value_task.usage_no → ent_usage.usage_no（同时匹配 notify_stored_value_task.tenant_no = ent_usage.tenant_no）`、`notify_stored_value_task.event_no → sys_outbox.event_no`、`notify_stored_value_task.store_no → mch_store.store_no`、`notify_message.store_no → mch_store.store_no`、`notify_message.entity_no → mch_entity.entity_no`、`notify_subscribe.user_no → usr_account.user_no`、`notify_ticket.user_no → usr_account.user_no`、`notify_ticket.order_no → ord_pay_group.pay_group_no`、`notify_ticket.store_no → mch_store.store_no`

### 物流 `lgs_*`（9 张）

![物流表关系](../diagrams/db-lgs.svg)

| 表 | 说明 |
|---|---|
| `lgs_carrier_code` | 承运商在各物流渠道的编码。渠道的 covers(carrier) = 这里有没有它这一行；加一家渠道 = 插几行，不改表 |
| `lgs_channel_subscription` | Per-channel subscription status for an immutable shipment identity |
| `lgs_kd100_sub_attempt` | Kuaidi100 /poll attempts shared across orders |
| `lgs_push_event` | Verified raw channel callbacks and routing decisions |
| `lgs_precheck_cache` | Short-lived tracking-number precheck result |
| `lgs_update_log` | Waybill update attempts and state changes by source |
| `lgs_waybill` | 快递运单记录（平台侧） |
| `lgs_waybill_node` | 快递轨迹节点（append-only） |
| `lgs_carrier` | 第三方运力接入配置（一期只存不接） |

**跨域引用**：`lgs_push_event.event_no → sys_outbox.event_no`、`lgs_waybill.entity_no → mch_entity.entity_no`、`lgs_waybill.store_no → mch_store.store_no`

### 共享业务事实 `biz_*`（1 张）

![共享业务事实表关系](../diagrams/db-biz.svg)

| 表 | 说明 |
|---|---|
| `biz_print_fact` | 业务终态冻结的不可变打印附属事实 |

**跨域引用**：`biz_print_fact.entity_no → mch_entity.entity_no`、`biz_print_fact.store_no → mch_store.store_no`、`biz_print_fact.pay_group_no → ord_pay_group.pay_group_no`、`biz_print_fact.store_order_no → ord_store_order.store_order_no`

## 三、逐表详情

见网页版 [数据库-ER图.html](./数据库-ER图.html) —— 查看各表的字段、类型、索引、关联。
Markdown 里铺开会有近两千行，那不是给人读的。

## 四、不可按名字连线的列

以下列名不能按全局同名编号直接关联；已证明的限定引用列在下一节，其余不画无条件边：

| 列 | 为什么 |
|---|---|
| `client_order_no` | 客户端订单号投影到门店订单，受租户和门店约束，不能用作全局关联键。 |
| `pay_fact_no` | 活动预留确认或释放的权威结果号，由参与或释放协议决定具体来源。 |
| `approval_no` | pmt_sv_approval 持有本地储值活动审批编号；approval_link 保存外部 OpsKit 审批编号。两套编号分别发放。 |
| `pay_order_no` | payment_collection_receipt与payment_collection_stream保存独立PAY服务签发的订单号；必须按environment+pay_order_no关联，不是本地商城订单或本地表的单列外键。 |
| `print_fact_no` | 订单支付事实由ord_print_fact持有，退款和充值事实由biz_print_fact持有；完整打印引用按sourceType、租户、主体、门店、场景和版本选择来源，不能仅按同名编号跨表join。 |
| `trace_no` | 营销归因链路追踪与打印操作审计追踪各自由来源系统产生，不能按同号跨域连接。 |
| `receipt_no` | payment_collection_receipt是独立PAY事件投影的本地幂等收据（environment+event_id），不属于支付/打印收据族；stl_payment支付收据、ent_migration_return旧券恢复凭证、prn_receipt打印设备回执独立发号，按来源族及tenant限定；恢复按tenant+return_no引用pmt_migration_return，不能仅按receipt_no跨族关联。 ord_channel_fulfillment_evidence.receipt_no是渠道实物交接证据的本地不可变回执，不是设备回执或资金收据。 |
| `route_no` | 打印管理路由目录与统一投递目标路由是不同层级；管理版本引用catalog，投递路由仍由统一服务持有。 |
| `policy_version_no` | 储值发行政策版本与打印场景政策版本各自发布，必须结合来源表选择所属版本族。 |
| `source_event_no` | 来源协议键：sys_outbox 需 (source_system,source_event_no)；pmt_effect_projection 还接收旧申请号，不能全局连接 outbox。；统一扩展：来源系统各自产生的事件号；必须结合source_system及原始来源，不能仅按同名跨系统关联。 |
| `rule_no` | 风控、分账费率与资源班表规则属于不同域，不可按同名编号关联。；统一扩展：stl_fee_rule是结算费率规则；ord_price_quote_allocation保存本次试算规则标识，两套规则目录独立。 |
| `subject_no` | 角色成员与报价/人工改价都使用主体多态编号；需同时核验各自subject_type，不能当成单一外键。 |
| `link_no` | 会员来源关联号与业务人员账号关联号分别属于各自表，不可按列名关联。；统一扩展：会员来源、旧会员迁移关系与储值活动发布/审批各有独立关联记录；编号仅在对应关系族内有效。 |
| `attempt_no` | 物流订阅尝试与打印投递尝试独立生成，不能混为同一次执行。 |
| `entry_no` | pts_ledger_entry 是积分账分录，ent_ledger 是权益账分录，各自独立发号，不可跨账关联。；统一扩展：pts_ledger_entry积分分录与ent_ledger权益分录是不同账本，不共用分录身份。 |
| `binding_no` | 订单积分接线与品牌门店有效期绑定是不同聚合，不能按同名连接。 |
| `adjustment_no` | 积分人工调整与订单人工改价分别有自己的命令/审计身份。 |
| `line_no` | prd_stock_alignment_line 是库存批次局部行序；sv_posting_line 是 tenant+voucher 内局部行序，不是全局业务身份。；统一扩展：库存对齐行与储值过账行只在各自父单据内编号，不能作为全局行身份。 ord_invoice_data_fill.line_no 是子单内按订单行 id 升序的序号（0 = 整单买受人），只在 sub_order_no 内有意义。 |
| `allocation_no` | 储值冻结批次分配与报价金额分摊有不同对象、数量和金额语义。 |
| `target_no` | 权益所有者注册与储值发行政策的目标都是多态范围，必须结合target_type及所属域。 |
| `document_no` | Core与Pay分别分配业务展示单号；通知保存来源单号，必须结合来源系统/单据类型，不能假定单一主表。 |
| `active_revision_no` | 行业模板与门店配置各自引用自己的不可变发布版本，按源表指定目标。 |
| `previous_revision_no` | 行业模板版本与门店配置版本各自形成历史链，不能跨版本族关联。 |
| `draft_revision_no` | 储值发布和Core活动审批冻结对应活动的草稿标识，必须连同activity_no及来源版本解释，非全库通用版本键。 |
| `policy_no` | SKU定价策略、储值发行管控、人工改价策略是独立政策族，不能按同名跨域关联。 打印场景与渠道应收准入也是各自独立政策族；渠道导入只引用本tenant/entity/store/channel_store_key的ord_channel_policy。 |
| `bridge_actor_no` | 打印桥接认证主体标识，需结合可信桥接凭证与租户核验；不是用户或运营账号表的通用外键。 |
| `voucher_no` | 积分 pts_voucher 与储值 sv_voucher 独立发号；仅登记四条同族引用，禁止根互连或跨族关联。；统一扩展：积分凭证与储值凭证是独立账本；须按来源表选择pts_voucher或sv_voucher，禁止跨账本按号猜关联。 |
| `quote_no` | 营销 mkt_quote、订单定价 ord_price_quote、结算 ord_checkout_quote 及渠道导入 ord_channel_quote 四族独立发号；按源表选择同族根并匹配 tenant_no，禁止根互连或裸号跨族连接。operation.current_quote_no 仅标识结算报价，不能代替 revision/hash/caller 校验。 |
| `plan_no` | pts_topup_plan 按 (plan_no,period_key) 定义独立计划；pmt_migration_decision 与 ent_migration_import 引用 tenant 内 ent_migration_plan；sv_recharge、sv_recharge_plan_version 与 sv_statement 引用 tenant 内 sv_recharge_plan。三族不可裸号互连。 ord_food_stock_bridge_command保存门店本地食材计划的来源身份及动作幂等记录，不属于积分、储值或旧券迁移计划。 |
| `grant_no` | 普通发放路径 ent_instance.grant_no → ent_grant.grant_no；MIGRATION_BASELINE 实例来自 ent_migration_asset.baseline_no，未创建 ent_grant，因此不画无条件实例边。仅售卡承诺和券投影可限定引用 ent_grant。；mch_management_grant 是独立经营管理授权族；服务执行及其库存retention保留服务grant上下文，不连接 ent_grant。 |
| `trade_no` | stl_payment 与 ord_payment_resolution 保存渠道交易号快照；该号仅在 pay_channel 范围内唯一，不能脱离渠道直接关联。 |
| `source_shipment_no` | lgs_waybill 与 lgs_channel_subscription 保存同一个上游发货身份的快照；更新订阅必须同时匹配 source_shipment_version，不能把历史订阅行当作当前运单主记录。 |
| `parent_no` | cmt_community.parent_no是社区层级，prd_category.parent_no是商品类目层级；各自树内引用，不能按全局名字连线。 |
| `provider_no` | 通道回执需结合通道、资金方向与原请求。 |
| `scope_no` | 角色授权范围与积分开关统计范围，须按各自范围类型解释；mkt_counter_campaign_fence 按 tenant_no+scope_kind 判别：ENTITY 对应经营主体 mch_entity.entity_no，PLATFORM 为固定 PLATFORM 哨兵，无无条件 FK。；统一扩展：角色授权范围与积分开关统计范围，须按各自范围类型解释。；mbr_member 的 scope_no 与 mbr_scope_member 同义，按本行 scope_type 解释：ENTITY 行为空，BRAND 行是品牌号，STORE 行是门店号（TDD-会员模型合并-范围会员并入）。 |
| `revision_no` | 商品版本与积分账单版本，各自独立。 零售选品版本只在entity/store/selection内有效；渠道交接证据revision_no属于履约动作修订，不是商品、选品或账单版本。 |
| `holder_no` | 积分持有人多态编号，必须结合 holder_type。 |
| `position_no` | 积分持仓与业务岗位分配的编号分别属于各自表，必须结合所属业务。；统一扩展：不同种类积分持仓的多态编号，必须结合持仓类型。 |
| `ticket_no` | 积分资金指令与客服工单的独立编号，不可直接关联。 |
| `migration_batch_no` | 旧券迁移批次按tenant/sourceSystem/sourceTemplateNo限定，不是全局迁移主键；目标原子导入主键是import_no。 |
| `aggregate_no` | 订单状态聚合与Pay Outbox的多态聚合号，各自携带聚合类型。 |
| `diff_no` | 结算差异stl_recon_diff与权益差异pay_ent_recon_diff分别发号。 |
| `current_version_no` | pmt_activity指活动版本，ent_template指权益模板版本，须按所属表限定。 |
| `biz_no` | 通道消息、储值凭证和权益异常各自按biz_type解释的多态业务号。 外部记账保留来源业务值、通知按biz_type保存业务引用，两者均不构成通用业务主表。 |
| `account_no` | mch_payout_account为银行出款账户；sv_account为储值账户。 |
| `version_no` | 活动版本和权益模板版本各自发号；活动子表指pmt_activity_version，ent_template每行一版、自持权益版本；mbr_segment是人群规则在本人群内的版本序号（从1起），须与segment_no一起定位。 |
| `resource_no` | 共用人员或物理资源在mch_resource；幂等结果与对账差异按各自资源类型解释，不可仅按同名字段关联。；统一扩展：幂等结果和对账差异按对应资源类型解释，不是同一实体。 实际资源段/桶引用tenant/entity内的mch_resource；品牌受众和费用快照保存营销资源与版本，须按其资源类型解释，不能连到人员或物理资源。 |
| `actor_no` | 审计操作人可为商家账号、运营或系统，必须结合actor_type解释。mch_pay_service_application按actor_realm区分OPERATOR/MERCHANT，不是任何账号族的通用外键。 零售选品、外部记账、品牌受众及营销命令保存原授权上下文中的操作人审计值，不因同名字段就归入统一账号族。 POS 员工 PIN 和恢复挑战按 subject_kind 及 tenant/entity/store 解释 actor_no。 |
| `decision_no` | Core订单源决定与旧券迁移永久源决定分别发号。 渠道售后ord_channel_after_sale是另一决定族，仅同族明细按tenant/entity/store/admission限定引用。 |
| `reservation_no` | 活动资源占用与Pay售卡承诺分别发号，关联必须结合业务协议。 |
| `source_decision_no` | Core订单源决定或迁移源决定，由source协议与purpose限定。 |
| `operation_no` | 统一使用意图或旧券原操作号，由protocol决定根表，不能仅按号合并。 |
| `intent_no` | 活动发权益与储值充值协调意图分别发号。 |
| `source_template_no` | 旧MKT或PMT根号，须同时校验source_system与tenant，禁止同号猜测。 |
| `source_instance_no` | 原旧券实例号，须同时校验source_system与tenant，禁止跨来源连接。 |
| `source_usage_no` | 原历史流水号，须同时校验source_system与source_instance_no。 |
| `waybill_no` | 两边是**同一个快递运单号**，但它**不是外键**：运单号只在承运商内唯一，lgs_waybill 按（承运商, 运单号）登记；ord_shipment（订单服务 2.0 发货单，V401）记的是商家录入的号。<br>  只按 waybill_no join 会把两家快递撞号的单连到一起 —— 要连必须带上承运商（ord_shipment.carrier = lgs_waybill.carrier）。 |
| `flow_no` | stl_points_pool 的是**积分池流水号**（平台自己发号，记池子的每一次增减）；stl_bank_flow 的是**银行给的流水号**（人工从网银导出，是出款对账的外部判据）。<br>  两者的发号方不同、值域也不同，按名字 join 会把一笔积分变动连到一笔银行付款上。<br>  与银行流水真正对勾的是 stl_bill.payment_ref —— 那一列才是同一个号。 |
| `slot_no` | mch_appointment_slot 是**预约时段**（到店服务：周三 14:00–15:00 这一格）；mkt_content_slot 是**内容位**（运营：首页第一屏那个楼层）。<br>  两族毫不相干，只是中文都能叫「位」。按名字 join 会把某个商家的预约时段连到一个首页楼层上，而两边都有 slot_no 且都非空 —— 连错了不报错。 |
| `sort_no` | 字典项等表各自的**排序序号**，不是任何东西的键：sys_market 是国家/地区在选择器里的顺序，mkt_content_slot 是同类内容位之间的先后。<br>  同名同义（都是「小的在前」）但**没有共同的定义域**，按它 join 只会得到笛卡尔积。 |
| `message_no` | payment_collection_stream.message_no指向notify_message.message_no，必须结合支付环境与已授权scope_key验证事件可见性；stl_channel_message 是**渠道报文**（支付：通道推给我方的回调、我方发给通道的调用）；notify_message 是**站内消息**（通知：发给用户看的那条）。<br>  两族毫不相干，只是都叫「消息」。按名字 join 会把一条支付回调连到某个用户的收件箱上，而两边都有 message_no 且都非空 —— 连错了不会报错，只会安静地少几行或多几行。 |
| `batch_no` | ful_batch 是**到货批次**（履约：一车货到自提点）；sys_media_purge_batch 是**媒体清理批次**（运维：一次对象存储回收）。<br>  两族毫不相干，只是都叫「批次」。按名字 join 会把一次清理任务连到一车货上。 |
| `user_coupon_no` | mkt_user_coupon 与 pmt_user_coupon 是**两套并行的券模型**：<br>  mkt_* 是 marketing 那一族（CouponServiceImpl 用它），pmt_* 是 promotion 那一族（OpsPromotionServiceImpl 用它）。<br>  **只有 pmt_* 登记进了数据域**，mkt_* 没有 —— 所以按名字混用两族，除了连错行，还会让一半查询悄悄不受数据域约束。 |
| `issue_no` | 同 user_coupon_no：mkt_coupon_issue 与 pmt_coupon_issue 各自建了唯一键，是两族。<br>  pmt_user_coupon 里的 issue_no 指的是 pmt_coupon_issue —— 同族内是外键，跨族不是。 |
| `tax_no` | **它根本不是编号，是纳税人识别号这个业务值**（ord_invoice_request 开票抬头填的、stl_settle_invoice 结算发票上印的）。两张表都没给它建唯一键。<br>  同一个纳税人识别号本来就该在多张表里重复出现，按它 join 得到的是笛卡尔积。 |
| `receiver_no` | notify_message 与 notify_push_token 都是「收件人编号」，但**都是多态的**：<br>  真正的含义由同表的 receiver_type 决定 —— USER 时是 usr_user.user_no，STAFF 时是 mch_staff.staff_no（两族编号，取值空间不重叠但也不保证）。<br>  所以它不是任何一张表的外键，按名字 join 会把店员的设备连到买家身上：**推送发错人**，而且不报错。要连必须带上 receiver_type 一起连。 |
| `request_no` | mkt_request 是求团需求单号；stl_split_log 是分账幂等号；ord_invoice_request 是开票申请单号。这些编号族互不相干。<br>  建表时已发现约束名会撞车并加了 uk_split_request_no 前缀，但列名的撞车还在。 主体购买request_no按typed创建者限定，门店认领request_no按原老板限定，均为各自原命令幂等号，不与其他请求族按同号关联。mch_pay_service_application按tenant_no/source_caller/source_scope限定支付资料原申请键，摘要另绑定主体及typed操作人，不与来源事件号或其他请求族关联。 门店开设以tenant+actor_key+request_no、主体创建以tenant+user_no+request_no记录各自幂等请求，均不是其他请求族的外键。 |
| `invoice_no` | **三个方向的票，这是最危险的一组同名**：<br>  stl_purchase_invoice 是**进项**（供应商开给平台，决定平台能不能列支成本）；<br>  ord_invoice_request 是**销项·对消费者**（平台开给买家，ADR-017 §3.4 条件 2，决定归集资金模式成不成立）；<br>  stl_settle_invoice 是**销项·对商家**（平台开给商家的结算凭证，P-12.2.4）。<br>  义务人、方向、法律后果各不相同 —— 按名字 join 出来的「发票」会把进项当销项，而三边都有值、都不报错。 |
| `express_no` | ord_store_order 是发货快递单号；ord_after_sale 是用户退货的快递单号。方向相反。 |
| `apply_no` | mch_entity_apply 是商家入驻申请单；cmt_community_apply 是商家提报新社区的单子。<br>  两者都是「某人申请某事」，但申请的对象完全不同 —— 按名字 join 会把入驻单连到社区提报上。 |
| `ref_no` | stl_points_pool 是积分池指向的业务单据；mch_store_audit 是审核单指向的业务记录（kind=SERVICE_AREA 时是 mch_service_area.area_no）。<br>  两者都是「指针列」，但**指向的表由同行的另一列决定**（前者看 pool 类型，后者看 kind）——所以谁都不能登记成外键，按名字 join 必然连错，且不报错。 |
| `operator_no` | ord_status_log 与 ful_verify_log 各自记录操作人，不是同一张表的外键。 主体购买动作operator_no为运营审核身份，只作原动作审计，不是其他业务操作人的通用外键。 门店零售单补开票资料稽核（ord_invoice_data_fill）的 operator_no 是补填的商家操作人，只作稽核。 |
| `template_no` | **同一个列名下有独立的模板族**：notify_template 是消息模板，notify_message.template_no 引用它；prd_spec_template.template_no 是商品规格模板，ent_template/ent_template_version是支付权益模板；三族互不相干。<br>  按名字 join 会把「发过哪条推送」连到「用了哪个规格模板」上 —— 两边都有值，不报错。<br>  没改名是因为两族在各自的域里都叫得通；登记在这里，是为了让下一个人先看到这句话。<br>  注意 notify_message → notify_template 这一跳**没有守卫** —— LINEAGE 只管资金账与积分账，触达链路断了的后果（推送发不出去）不在这个文件的职责里。 |
| `txn_no` | mch_deposit_txn.txn_no 是保证金流水号（平台代管商家资金，将来要退还）；<br>  mch_debt_txn.txn_no 是商家欠款流水号（平台垫付后向商家追偿）。<br>  两者都是各自表的唯一业务键（各自建了 uk），资金方向相反 ——按名字 join 会把保证金扣款连到欠款追偿上，而两边都有值、不报错。 |
| `source_no` | mbr_member_source.source_no 是会员引荐来源码（记录「这个会员从哪个推广渠道来」，建了全局唯一键）；<br>  mch_debt_txn.source_no 是欠款来源单号（指向售后单号或结算单号，可为空，由 source_type 决定含义）。<br>  两者都是「来源」但完全不同义 —— 按名字 join 会把会员拉新来源连到商家欠款上。 渠道导入及来源守卫按source_system/source_version限定原渠道来源；零售来源、品牌券来源独立持有身份。品牌费用按tenant+source_type+source_no限定费用来源，仅费用事实和品牌券命令登记同族关系。 |
| `log_no` | mch_staff_log.log_no 是员工操作日志的流水号；<br>  pay_risk_shadow_log.log_no 是支付风控影子模式拦截记录的流水号（只记录、不真拦）。<br>  两者都是各自表的唯一业务键，所属域完全不同 —— 按名字 join 会把员工操作连到风控影子记录上。 |
| `unit_no` | 资源持有单元与手工服务永久数量单元独立发号，仅 ord_service_execution 以 tenant/entity/store 引用本族数量单元。；prd_execution_retention 与 prd_execution_retention_route 保存服务数量单元原号及其完整原权威上下文，不能当作资源持有单元号。 |
| `action_no` | 手工收款声明动作与服务执行动作是两个不可变命名空间，不按同名号跨族关联。 mch_plan_purchase_action由tenant+order_no+action_no限定，核款/对账命令不与其他业务动作连接。 |
| `source_line_no` | 结算原始行由 ord_checkout_line 持有，服务数量单元须同时核对 tenant/caller/operation/order/subOrder。；ord_price_quote_line.source_line_no 是报价来源行标识，须遵循来源协议，非结算行的无条件外键。 |
| `source_operation_no` | 原始结算操作别名须核对完整作用域；仅服务数量单元登记带 caller/entity/store 的精确引用。 |
| `declaration_no` | 收款声明与声明动作属于原收款族；执行尝试仅以 tenant/entity/store 绑定原声明，不建立跨族全局别名。 |
| `owner_no` | 通知渠道的owner_no按owner_type解释；资源归属头在mch_booking_owner，不能按同名字段跨域关联。 实际占用mch_resource_occupation引用tenant/entity/store内的资源归属头，不能连接通知渠道。 |
| `source_order_no` | 来源协议决定根：ent_usage 的 SERVICE_USE 指向服务单，ORDER_USE/STORE_USE 指向 ord_store_order.store_order_no；不能无条件连接 ord_pay_group。仅 ent_legacy_coupon_operation（旧表，正式的会员营销库没有）引用 tenant 内 ord_pay_group.pay_group_no。 |
| `tier_no` | 档位仅在 (tenant_no,version_no) 内唯一；pmt_activity_reservation 须同时匹配 tenant_no 与 version_no 才能引用 pmt_recharge_tier。；sv_recharge、sv_lot、sv_release_tier 保存各自活动/版本/发布上下文中的档位，不能只按tier_no连接全局根。 |
| `catalog_no` | 目录仅在主体内唯一；prd_store_catalog_version 须同时匹配 tenant_no 与 entity_no 才能引用 prd_store_catalog。 |
| `actor_account_no` | 支付 ord_checkout_payment_request 与 stl_payment_operation 保存解析后的 mch_account.mch_account_no（包括 USR 路径）；mch_staff_log 历史保存 login userNo，禁止全局连商家账号。 |
| `execution_no` | 普通退款义务条件路径 ord_refund_obligation.execution_no → ord_refund_execution.execution_no；PRF- + after_sale_no 路径指 ord_points_refund_execution.after_sale_no，不能画无条件普通执行边。 实际资源占用引用tenant/entity/store内的ord_service_execution，不连接退款执行。 |
| `claim_no` | mch_store_entity_claim是门店经营主体认领回执；mch_plan_purchase_claim是主体额度包付款申报，分别按tenant+原门店/订单及各自编号授权，不能按claim_no跨族关联。 |
| `snapshot_no` | ord_card_sale_snapshot 是售卡冻结快照；mbr_brand_audience_snapshot 是品牌受众快照，两族独立发号，不可按同名跨族连接。 |
| `legal_entity_no` | V651/V652 的品牌法人主体引用 tenant 内 mch_entity.entity_no；只登记已审计的品牌与受众快照来源。 |
| `occupation_no` | V621 实际占用根在 mch_resource_occupation；数量单元、段及桶投影须同时匹配 tenant_no 与 entity_no。 |
| `start_command_no` | V621 实际占用及数量单元引用原 START 命令 mch_resource_command.command_no，必须保留 tenant_no/entity_no；不能连到其他命令族。 |
| `logical_demand_no` | V621 逻辑需求标识仅在 tenant_no/entity_no/occupation_no 内解释；同一需求可有多个数量单元和段，并非独立全局根键，不画单列 FK。 |
| `issuer_entity_no` | V652 品牌费用规则、冻结快照及账单的发行主体引用 tenant 内 mch_entity.entity_no；只登记已审计来源。 |
| `rule_version_no` | V652 品牌费用规则版本由 pmt_brand_cost_rule 持有；快照须同时匹配 tenant/management/brand/issuer_entity，不能跨品牌套用规则。 |
| `expense_entity_no` | V652 品牌费用账单及事实的费用承担主体引用 tenant 内 mch_entity.entity_no；不是发行主体的别名。 |
| `buyer_no` | 结算、人工服务及行业订单来源的 USER 买家引用 tenant 内 usr_account.user_no；mch_plan_purchase 按 buyer_kind 解释，不能无条件连用户账号。 |
| `guest_no` | 访客根由行业库ind_guest_registration持有（旧表mbr_guest_registration待删）；已审计订单/结算/手工服务来源仅按tenant/entity/store引用本店登记，访客号本身不能授予认领权。 |
| `confirmation_operation_no` | 库存原锁与执行retention保存确认操作协议标识；一个操作可覆盖多条原锁，原始行及确认hash仍须核验，不存在可按单列连接的确认操作主表。 |
| `owner_user_no` | mch_entity是历史创建者审计值，不能替代mch_account真实成员授权；门店认领保存原所有人作用域。mch_operating_entity明确保存tenant内真实USR所有人，仅该来源登记usr_account引用。 |
| `preparation_no` | 积分退款准备行与渠道导入准备属于独立流程；渠道导入只按tenant/entity/store/admission引用ord_channel_preparation，不能连接积分退款行。 |
| `authorization_no` | ord_ent_authorization是本地权益本人授权；ord_external_certificate_use是外部凭证消费授权，独立发号且不代表本地权益资产，不跨族关联。 |
| `record_no` | sv_statement是储值账单展示记录；ord_offline_record是商家自报外部记账，两族独立；仅外部记账事件按tenant引用自身记录。 |
| `party_no` | retail_channel_party持有原零售渠道当事人；retail_channel_order_source按tenant/entity/store/channel_store_key引用它。ord_industry_order_source由source_type解释渠道当事人，不能全局绑定零售方。 |
| `fulfillment_no` | ord_industry_fulfillment持有行业履约身份；渠道交接证据须同时匹配tenant/entity/store/order/sub_order才引用本次履约，不能脱离原单据上下文。 |
| `planned_resource_command_no` | 服务执行的规划资源命令身份；资源归属头、各次命令与实际占用保存同一规划绑定及hash，不等于mch_resource_command.command_no。真正执行命令另有start_command_no，不画按规划号到命令表的裸FK。 |
| `resource_command_no` | ord_service_execution与库存retention保存ExecutionReference.plannedResourceCommandNo的原规划身份，并绑定规划hash；不是实际START命令command_no，不应伪造到mch_resource_command的外键。 |
| `retention_no` | 保留组的确定性身份；prd_execution_retention以tenant+retention_no+original_row_id保存多条原始库存行，路由头以tenant+retention_no持有整组，不存在按retention_no单列唯一的库存原行根。 |
| `source_confirmation_no` | 执行retention及路由保存原库存来源确认凭证；须结合原权威、原始行、confirmation操作与证据hash核验，既不是结算confirmation_no，也不是可裸号连接的本地主表。 |
| `admission_no` | 原渠道导入身份由ord_channel_import持有；报价、准备、售后及资金历史只在tenant/entity/store内引用原导入，不是手工服务声明或其他准入族的别名。 |
| `selection_no` | 零售选品身份仅在entity/store内唯一；版本与草稿引用本店rtl_channel_selection，原商品价格与媒体仍归各自领域所有。 |

## 五、带作用域的限定引用

以下逻辑引用必须同时匹配列出的作用域，不能只按编号 join。条件型路径见上一节。现有域图未覆盖 sv/ent/pay 等前缀，本列表保留其限定语义。

- `mkt_quote_revision.quote_no → mkt_quote.quote_no（同时匹配 mkt_quote_revision.tenant_no = mkt_quote.tenant_no）`
- `mch_entity.ownership_change_no → mch_store_entity_claim.claim_no（同时匹配 mch_entity.tenant_no = mch_store_entity_claim.tenant_no）`
- `mch_store.ownership_change_no → mch_store_entity_claim.claim_no（同时匹配 mch_store.tenant_no = mch_store_entity_claim.tenant_no）`
- `pmt_coupon.template_version_no → ent_template.version_no（同时匹配 pmt_coupon.tenant_no = ent_template.tenant_no）`
- `pmt_user_coupon.template_version_no → ent_template.version_no（同时匹配 pmt_user_coupon.tenant_no = ent_template.tenant_no）`
- `pmt_coupon_issue.template_version_no → ent_template.version_no（同时匹配 pmt_coupon_issue.tenant_no = ent_template.tenant_no）`
- `pmt_apply.activity_version_no → pmt_activity_version.version_no（同时匹配 pmt_apply.tenant_no = pmt_activity_version.tenant_no）`
- `ord_create_intent.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_create_intent.tenant_no = mbr_guest_registration.tenant_no；ord_create_intent.entity_no = mbr_guest_registration.entity_no；ord_create_intent.store_no = mbr_guest_registration.store_no）`
- `ord_create_intent.confirmation_no → ord_checkout_confirmation.confirmation_no（同时匹配 ord_create_intent.tenant_no = ord_checkout_confirmation.tenant_no）`
- `ent_template.cost_rule_version_no → pmt_brand_cost_rule.rule_version_no（同时匹配 ent_template.tenant_no = pmt_brand_cost_rule.tenant_no）`
- `ord_card_sale_snapshot.template_version_no → ent_template.version_no（同时匹配 ord_card_sale_snapshot.tenant_no = ent_template.tenant_no）`
- `pmt_activity_scope.activity_version_no → pmt_activity_version.version_no（同时匹配 pmt_activity_scope.tenant_no = pmt_activity_version.tenant_no）`
- `pmt_activity_reservation.tier_no → pmt_recharge_tier.tier_no（同时匹配 pmt_activity_reservation.tenant_no = pmt_recharge_tier.tenant_no；pmt_activity_reservation.version_no = pmt_recharge_tier.version_no）`
- `ent_grant.template_version_no → ent_template.version_no（同时匹配 ent_grant.tenant_no = ent_template.tenant_no）`
- `ent_grant.activity_version_no → pmt_activity_version.version_no（同时匹配 ent_grant.tenant_no = pmt_activity_version.tenant_no）`
- `ent_grant.quota_reservation_no → pmt_reservation.reservation_no（同时匹配 ent_grant.tenant_no = pmt_reservation.tenant_no）`
- `ent_instance.template_version_no → ent_template.version_no（同时匹配 ent_instance.tenant_no = ent_template.tenant_no）`
- `ent_ledger.instance_no → ent_instance.instance_no（同时匹配 ent_ledger.tenant_no = ent_instance.tenant_no）`
- `ent_issue_batch.template_version_no → ent_template.version_no（同时匹配 ent_issue_batch.tenant_no = ent_template.tenant_no）`
- `ent_period_bucket.instance_no → ent_instance.instance_no（同时匹配 ent_period_bucket.tenant_no = ent_instance.tenant_no）`
- `ent_use_intent.instance_no → ent_instance.instance_no（同时匹配 ent_use_intent.tenant_no = ent_instance.tenant_no）`
- `ent_use_intent.usage_no → ent_usage.usage_no（同时匹配 ent_use_intent.tenant_no = ent_usage.tenant_no）`
- `ent_use_allocation.instance_no → ent_instance.instance_no（同时匹配 ent_use_allocation.tenant_no = ent_instance.tenant_no）`
- `ent_usage.activity_version_no → pmt_activity_version.version_no（同时匹配 ent_usage.tenant_no = pmt_activity_version.tenant_no）`
- `ent_usage.instance_no → ent_instance.instance_no（同时匹配 ent_usage.tenant_no = ent_instance.tenant_no）`
- `ent_use_reversal.usage_no → ent_usage.usage_no（同时匹配 ent_use_reversal.tenant_no = ent_usage.tenant_no）`
- `ent_use_reversal.instance_no → ent_instance.instance_no（同时匹配 ent_use_reversal.tenant_no = ent_instance.tenant_no）`
- `ent_code_token.instance_no → ent_instance.instance_no（同时匹配 ent_code_token.tenant_no = ent_instance.tenant_no）`
- `prd_entitlement_binding.template_version_no → ent_template.version_no（同时匹配 prd_entitlement_binding.tenant_no = ent_template.tenant_no）`
- `sv_recharge.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_recharge.tenant_no = pmt_activity_version.tenant_no）`
- `sv_recharge.plan_no → sv_recharge_plan.plan_no（同时匹配 sv_recharge.tenant_no = sv_recharge_plan.tenant_no）`
- `sv_recharge.quota_reservation_no → pmt_reservation.reservation_no（同时匹配 sv_recharge.tenant_no = pmt_reservation.tenant_no）`
- `sv_lot.recharge_no → sv_recharge.recharge_no（同时匹配 sv_lot.tenant_no = sv_recharge.tenant_no）`
- `sv_lot.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_lot.tenant_no = pmt_activity_version.tenant_no）`
- `sv_voucher.usage_no → ent_usage.usage_no（同时匹配 sv_voucher.tenant_no = ent_usage.tenant_no）`
- `sv_entry.voucher_no → sv_voucher.voucher_no（同时匹配 sv_entry.tenant_no = sv_voucher.tenant_no）`
- `sv_entry.lot_no → sv_lot.lot_no（同时匹配 sv_entry.tenant_no = sv_lot.tenant_no）`
- `sv_posting_line.voucher_no → sv_voucher.voucher_no（同时匹配 sv_posting_line.tenant_no = sv_voucher.tenant_no）`
- `pmt_recharge_intent.recharge_no → sv_recharge.recharge_no（同时匹配 pmt_recharge_intent.tenant_no = sv_recharge.tenant_no）`
- `sv_hold_allocation.lot_no → sv_lot.lot_no（同时匹配 sv_hold_allocation.tenant_no = sv_lot.tenant_no）`
- `ent_sale_reservation.grant_no → ent_grant.grant_no（同时匹配 ent_sale_reservation.tenant_no = ent_grant.tenant_no）`
- `pay_ent_exception_action.exception_no → pay_ent_exception.exception_no（同时匹配 pay_ent_exception_action.tenant_no = pay_ent_exception.tenant_no）`
- `pay_ent_recon_diff.recon_no → pay_ent_recon_run.recon_no（同时匹配 pay_ent_recon_diff.tenant_no = pay_ent_recon_run.tenant_no）`
- `pay_ent_recon_diff.exception_no → pay_ent_exception.exception_no（同时匹配 pay_ent_recon_diff.tenant_no = pay_ent_exception.tenant_no）`
- `ent_legacy_coupon_operation.checkout_no → ord_legacy_coupon_checkout.checkout_no（同时匹配 ent_legacy_coupon_operation.tenant_no = ord_legacy_coupon_checkout.tenant_no）`
- `ent_legacy_coupon_operation.instance_no → ent_instance.instance_no（同时匹配 ent_legacy_coupon_operation.tenant_no = ent_instance.tenant_no）`
- `ent_legacy_coupon_operation.source_order_no → ord_pay_group.pay_group_no（同时匹配 ent_legacy_coupon_operation.tenant_no = ord_pay_group.tenant_no）`
- `ent_migration_plan.stage_no → ent_migration_stage.stage_no（同时匹配 ent_migration_plan.tenant_no = ent_migration_stage.tenant_no）`
- `ent_migration_plan.alias_no → ent_migration_alias.alias_no（同时匹配 ent_migration_plan.tenant_no = ent_migration_alias.tenant_no）`
- `pmt_migration_decision.plan_no → ent_migration_plan.plan_no（同时匹配 pmt_migration_decision.tenant_no = ent_migration_plan.tenant_no）`
- `ent_migration_import.plan_no → ent_migration_plan.plan_no（同时匹配 ent_migration_import.tenant_no = ent_migration_plan.tenant_no）`
- `ent_migration_asset.import_no → ent_migration_import.import_no（同时匹配 ent_migration_asset.tenant_no = ent_migration_import.tenant_no）`
- `ent_migration_asset.instance_no → ent_instance.instance_no（同时匹配 ent_migration_asset.tenant_no = ent_instance.tenant_no）`
- `ent_migration_usage.import_no → ent_migration_import.import_no（同时匹配 ent_migration_usage.tenant_no = ent_migration_import.tenant_no）`
- `ent_migration_usage.usage_no → ent_usage.usage_no（同时匹配 ent_migration_usage.tenant_no = ent_usage.tenant_no）`
- `ent_migration_usage.instance_no → ent_instance.instance_no（同时匹配 ent_migration_usage.tenant_no = ent_instance.tenant_no）`
- `ent_migration_return.return_no → pmt_migration_return.return_no（同时匹配 ent_migration_return.tenant_no = pmt_migration_return.tenant_no）`
- `ent_migration_return.usage_no → ent_usage.usage_no（同时匹配 ent_migration_return.tenant_no = ent_usage.tenant_no）`
- `ent_migration_return.instance_no → ent_instance.instance_no（同时匹配 ent_migration_return.tenant_no = ent_instance.tenant_no）`
- `ent_legacy_coupon_issue.target_template_no → ent_template.template_no（同时匹配 ent_legacy_coupon_issue.tenant_no = ent_template.tenant_no）`
- `ent_legacy_coupon_issue.template_version_no → ent_template.version_no（同时匹配 ent_legacy_coupon_issue.tenant_no = ent_template.tenant_no）`
- `pmt_pay_coupon_projection.instance_no → ent_instance.instance_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_instance.tenant_no）`
- `pmt_pay_coupon_projection.target_template_no → ent_template.template_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_template.tenant_no）`
- `pmt_pay_coupon_projection.template_version_no → ent_template.version_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_template.tenant_no）`
- `pmt_pay_coupon_projection.grant_no → ent_grant.grant_no（同时匹配 pmt_pay_coupon_projection.tenant_no = ent_grant.tenant_no）`
- `sv_recharge_plan_version.plan_no → sv_recharge_plan.plan_no（同时匹配 sv_recharge_plan_version.tenant_no = sv_recharge_plan.tenant_no）`
- `sv_statement.voucher_no → sv_voucher.voucher_no（同时匹配 sv_statement.tenant_no = sv_voucher.tenant_no）`
- `sv_statement.plan_no → sv_recharge_plan.plan_no（同时匹配 sv_statement.tenant_no = sv_recharge_plan.tenant_no）`
- `notify_stored_value_task.usage_no → ent_usage.usage_no（同时匹配 notify_stored_value_task.tenant_no = ent_usage.tenant_no）`
- `mch_brand.legal_entity_no → mch_entity.entity_no（同时匹配 mch_brand.tenant_no = mch_entity.tenant_no）`
- `ord_pricing_template.active_revision_no → ord_pricing_template_revision.revision_no（同时匹配 ord_pricing_template.tenant_no = ord_pricing_template_revision.tenant_no）`
- `ord_store_pricing_config.active_revision_no → ord_store_pricing_revision.revision_no（同时匹配 ord_store_pricing_config.tenant_no = ord_store_pricing_revision.tenant_no）`
- `sv_release.activity_version_no → pmt_activity_version.version_no（同时匹配 sv_release.tenant_no = pmt_activity_version.tenant_no）`
- `sv_issue_quota_reservation.recharge_no → sv_recharge.recharge_no（同时匹配 sv_issue_quota_reservation.tenant_no = sv_recharge.tenant_no）`
- `ord_price_quote_line.quote_no → ord_price_quote.quote_no（同时匹配 ord_price_quote_line.tenant_no = ord_price_quote.tenant_no）`
- `ord_price_quote_allocation.quote_no → ord_price_quote.quote_no（同时匹配 ord_price_quote_allocation.tenant_no = ord_price_quote.tenant_no）`
- `ord_pricing_funding_source.quote_no → ord_price_quote.quote_no（同时匹配 ord_pricing_funding_source.tenant_no = ord_price_quote.tenant_no）`
- `ord_industry_order_source.buyer_no → usr_account.user_no（同时匹配 ord_industry_order_source.tenant_no = usr_account.tenant_no）`
- `ord_industry_order_source.quote_no → ord_price_quote.quote_no（同时匹配 ord_industry_order_source.tenant_no = ord_price_quote.tenant_no）`
- `sv_issue_policy_version.policy_no → sv_issue_policy.policy_no（同时匹配 sv_issue_policy_version.tenant_no = sv_issue_policy.tenant_no）`
- `pmt_sv_release_link.activity_version_no → pmt_activity_version.version_no（同时匹配 pmt_sv_release_link.tenant_no = pmt_activity_version.tenant_no）`
- `prn_job.template_version_no → ent_template.version_no（同时匹配 prn_job.tenant_no = ent_template.tenant_no）`
- `ord_manual_price_adjustment.policy_no → ord_manual_price_policy.policy_no（同时匹配 ord_manual_price_adjustment.tenant_no = ord_manual_price_policy.tenant_no）`
- `sv_clearing_entry.usage_no → ent_usage.usage_no（同时匹配 sv_clearing_entry.tenant_no = ent_usage.tenant_no）`
- `sv_clearing_entry.lot_no → sv_lot.lot_no（同时匹配 sv_clearing_entry.tenant_no = sv_lot.tenant_no）`
- `prn_template_version.template_version_no → ent_template.version_no（同时匹配 prn_template_version.tenant_no = ent_template.tenant_no）`
- `prn_route_version.route_no → prn_route_catalog.route_no（同时匹配 prn_route_version.tenant_no = prn_route_catalog.tenant_no）`
- `prn_request.policy_version_no → prn_policy_version.policy_version_no（同时匹配 prn_request.tenant_no = prn_policy_version.tenant_no）`
- `prd_store_catalog_version.catalog_no → prd_store_catalog.catalog_no（同时匹配 prd_store_catalog_version.tenant_no = prd_store_catalog.tenant_no；prd_store_catalog_version.entity_no = prd_store_catalog.entity_no）`
- `ord_checkout_operation.buyer_no → usr_account.user_no（同时匹配 ord_checkout_operation.tenant_no = usr_account.tenant_no）`
- `ord_checkout_operation.current_quote_no → ord_checkout_quote.quote_no（同时匹配 ord_checkout_operation.tenant_no = ord_checkout_quote.tenant_no）`
- `ord_checkout_operation.confirmation_no → ord_checkout_confirmation.confirmation_no（同时匹配 ord_checkout_operation.tenant_no = ord_checkout_confirmation.tenant_no）`
- `ord_checkout_operation.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_checkout_operation.tenant_no = mbr_guest_registration.tenant_no；ord_checkout_operation.entity_no = mbr_guest_registration.entity_no；ord_checkout_operation.store_no = mbr_guest_registration.store_no）`
- `ord_checkout_confirmation.quote_no → ord_checkout_quote.quote_no（同时匹配 ord_checkout_confirmation.tenant_no = ord_checkout_quote.tenant_no）`
- `ord_checkout_confirmation.buyer_no → usr_account.user_no（同时匹配 ord_checkout_confirmation.tenant_no = usr_account.tenant_no）`
- `ord_checkout_confirmation.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_checkout_confirmation.tenant_no = mbr_guest_registration.tenant_no；ord_checkout_confirmation.entity_no = mbr_guest_registration.entity_no；ord_checkout_confirmation.store_no = mbr_guest_registration.store_no）`
- `ord_checkout_payment_request.buyer_no → usr_account.user_no（同时匹配 ord_checkout_payment_request.tenant_no = usr_account.tenant_no）`
- `ord_checkout_payment_request.actor_account_no → mch_account.mch_account_no（同时匹配 ord_checkout_payment_request.tenant_no = mch_account.tenant_no）`
- `stl_payment_operation.buyer_no → usr_account.user_no（同时匹配 stl_payment_operation.tenant_no = usr_account.tenant_no）`
- `stl_payment_operation.actor_account_no → mch_account.mch_account_no（同时匹配 stl_payment_operation.tenant_no = mch_account.tenant_no）`
- `ord_manual_service_admission.buyer_no → usr_account.user_no（同时匹配 ord_manual_service_admission.tenant_no = usr_account.tenant_no）`
- `ord_manual_service_admission.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_manual_service_admission.tenant_no = mbr_guest_registration.tenant_no；ord_manual_service_admission.entity_no = mbr_guest_registration.entity_no；ord_manual_service_admission.store_no = mbr_guest_registration.store_no）`
- `ord_service_execution_unit.source_operation_no → ord_checkout_operation.operation_no（同时匹配 ord_service_execution_unit.tenant_no = ord_checkout_operation.tenant_no；ord_service_execution_unit.caller = ord_checkout_operation.caller；ord_service_execution_unit.entity_no = ord_checkout_operation.entity_no；ord_service_execution_unit.store_no = ord_checkout_operation.store_no）`
- `ord_service_execution_unit.order_no → ord_pay_group.pay_group_no（同时匹配 ord_service_execution_unit.tenant_no = ord_pay_group.tenant_no）`
- `ord_service_execution_unit.sub_order_no → ord_store_order.store_order_no（同时匹配 ord_service_execution_unit.tenant_no = ord_store_order.tenant_no；ord_service_execution_unit.order_no = ord_store_order.pay_group_no；ord_service_execution_unit.entity_no = ord_store_order.entity_no；ord_service_execution_unit.store_no = ord_store_order.store_no）`
- `ord_service_execution_unit.source_line_no → ord_checkout_line.source_line_no（同时匹配 ord_service_execution_unit.tenant_no = ord_checkout_line.tenant_no；ord_service_execution_unit.caller = ord_checkout_line.caller；ord_service_execution_unit.source_operation_no = ord_checkout_line.operation_no；ord_service_execution_unit.sub_order_no = ord_checkout_line.sub_order_no）`
- `ord_service_execution_unit.current_execution_no → ord_service_execution.execution_no（同时匹配 ord_service_execution_unit.tenant_no = ord_service_execution.tenant_no；ord_service_execution_unit.entity_no = ord_service_execution.entity_no；ord_service_execution_unit.store_no = ord_service_execution.store_no；ord_service_execution_unit.unit_no = ord_service_execution.unit_no）`
- `ord_service_execution.unit_no → ord_service_execution_unit.unit_no（同时匹配 ord_service_execution.tenant_no = ord_service_execution_unit.tenant_no；ord_service_execution.entity_no = ord_service_execution_unit.entity_no；ord_service_execution.store_no = ord_service_execution_unit.store_no）`
- `ord_service_execution.prepare_action_no → ord_service_execution_action.action_no（同时匹配 ord_service_execution.tenant_no = ord_service_execution_action.tenant_no；ord_service_execution.entity_no = ord_service_execution_action.entity_no；ord_service_execution.store_no = ord_service_execution_action.store_no；ord_service_execution.execution_no = ord_service_execution_action.execution_no）`
- `ord_service_execution.declaration_no → ord_manual_service_admission.declaration_no（同时匹配 ord_service_execution.tenant_no = ord_manual_service_admission.tenant_no；ord_service_execution.entity_no = ord_manual_service_admission.entity_no；ord_service_execution.store_no = ord_manual_service_admission.store_no）`
- `ord_service_execution.confirmation_no → ord_checkout_confirmation.confirmation_no（同时匹配 ord_service_execution.tenant_no = ord_checkout_confirmation.tenant_no）`
- `ord_service_execution_action.execution_no → ord_service_execution.execution_no（同时匹配 ord_service_execution_action.tenant_no = ord_service_execution.tenant_no；ord_service_execution_action.entity_no = ord_service_execution.entity_no；ord_service_execution_action.store_no = ord_service_execution.store_no）`
- `ord_channel_import.quote_no → ord_channel_quote.quote_no（同时匹配 ord_channel_import.tenant_no = ord_channel_quote.tenant_no；ord_channel_import.entity_no = ord_channel_quote.entity_no；ord_channel_import.store_no = ord_channel_quote.store_no；ord_channel_import.admission_no = ord_channel_quote.admission_no）`
- `ord_channel_import.policy_no → ord_channel_policy.policy_no（同时匹配 ord_channel_import.tenant_no = ord_channel_policy.tenant_no；ord_channel_import.entity_no = ord_channel_policy.entity_no；ord_channel_import.store_no = ord_channel_policy.store_no；ord_channel_import.channel_store_key = ord_channel_policy.channel_store_key）`
- `ord_channel_import.preparation_no → ord_channel_preparation.preparation_no（同时匹配 ord_channel_import.tenant_no = ord_channel_preparation.tenant_no；ord_channel_import.entity_no = ord_channel_preparation.entity_no；ord_channel_import.store_no = ord_channel_preparation.store_no；ord_channel_import.admission_no = ord_channel_preparation.admission_no）`
- `ord_channel_quote.admission_no → ord_channel_import.admission_no（同时匹配 ord_channel_quote.tenant_no = ord_channel_import.tenant_no；ord_channel_quote.entity_no = ord_channel_import.entity_no；ord_channel_quote.store_no = ord_channel_import.store_no）`
- `ord_channel_preparation.admission_no → ord_channel_import.admission_no（同时匹配 ord_channel_preparation.tenant_no = ord_channel_import.tenant_no；ord_channel_preparation.entity_no = ord_channel_import.entity_no；ord_channel_preparation.store_no = ord_channel_import.store_no）`
- `rtl_channel_selection.revision_no → rtl_channel_selection_revision.revision_no（同时匹配 rtl_channel_selection.entity_no = rtl_channel_selection_revision.entity_no；rtl_channel_selection.store_no = rtl_channel_selection_revision.store_no；rtl_channel_selection.selection_no = rtl_channel_selection_revision.selection_no）`
- `rtl_channel_selection_revision.selection_no → rtl_channel_selection.selection_no（同时匹配 rtl_channel_selection_revision.entity_no = rtl_channel_selection.entity_no；rtl_channel_selection_revision.store_no = rtl_channel_selection.store_no）`
- `rtl_channel_selection_draft.selection_no → rtl_channel_selection.selection_no（同时匹配 rtl_channel_selection_draft.entity_no = rtl_channel_selection.entity_no；rtl_channel_selection_draft.store_no = rtl_channel_selection.store_no）`
- `retail_channel_import_guard.import_no → ent_migration_import.import_no（同时匹配 retail_channel_import_guard.tenant_no = ent_migration_import.tenant_no）`
- `retail_channel_order_source.import_no → ent_migration_import.import_no（同时匹配 retail_channel_order_source.tenant_no = ent_migration_import.tenant_no）`
- `retail_channel_order_source.party_no → retail_channel_party.party_no（同时匹配 retail_channel_order_source.tenant_no = retail_channel_party.tenant_no；retail_channel_order_source.entity_no = retail_channel_party.entity_no；retail_channel_order_source.store_no = retail_channel_party.store_no；retail_channel_order_source.channel_store_key = retail_channel_party.channel_store_key）`
- `ord_channel_after_sale.admission_no → ord_channel_import.admission_no（同时匹配 ord_channel_after_sale.tenant_no = ord_channel_import.tenant_no；ord_channel_after_sale.entity_no = ord_channel_import.entity_no；ord_channel_after_sale.store_no = ord_channel_import.store_no）`
- `ord_channel_after_sale_line.decision_no → ord_channel_after_sale.decision_no（同时匹配 ord_channel_after_sale_line.tenant_no = ord_channel_after_sale.tenant_no；ord_channel_after_sale_line.entity_no = ord_channel_after_sale.entity_no；ord_channel_after_sale_line.store_no = ord_channel_after_sale.store_no；ord_channel_after_sale_line.admission_no = ord_channel_after_sale.admission_no）`
- `ord_channel_after_sale_line.admission_no → ord_channel_import.admission_no（同时匹配 ord_channel_after_sale_line.tenant_no = ord_channel_import.tenant_no；ord_channel_after_sale_line.entity_no = ord_channel_import.entity_no；ord_channel_after_sale_line.store_no = ord_channel_import.store_no）`
- `ord_channel_funding_history.admission_no → ord_channel_import.admission_no（同时匹配 ord_channel_funding_history.tenant_no = ord_channel_import.tenant_no；ord_channel_funding_history.entity_no = ord_channel_import.entity_no；ord_channel_funding_history.store_no = ord_channel_import.store_no）`
- `ord_channel_fulfillment_evidence.fulfillment_no → ord_industry_fulfillment.fulfillment_no（同时匹配 ord_channel_fulfillment_evidence.tenant_no = ord_industry_fulfillment.tenant_no；ord_channel_fulfillment_evidence.entity_no = ord_industry_fulfillment.entity_no；ord_channel_fulfillment_evidence.store_no = ord_industry_fulfillment.store_no；ord_channel_fulfillment_evidence.order_no = ord_industry_fulfillment.order_no；ord_channel_fulfillment_evidence.sub_order_no = ord_industry_fulfillment.sub_order_no）`
- `mch_resource_occupation.owner_no → mch_booking_owner.owner_no（同时匹配 mch_resource_occupation.tenant_no = mch_booking_owner.tenant_no；mch_resource_occupation.entity_no = mch_booking_owner.entity_no；mch_resource_occupation.store_no = mch_booking_owner.store_no）`
- `mch_resource_occupation.execution_no → ord_service_execution.execution_no（同时匹配 mch_resource_occupation.tenant_no = ord_service_execution.tenant_no；mch_resource_occupation.entity_no = ord_service_execution.entity_no；mch_resource_occupation.store_no = ord_service_execution.store_no）`
- `mch_resource_occupation.start_command_no → mch_resource_command.command_no（同时匹配 mch_resource_occupation.tenant_no = mch_resource_command.tenant_no；mch_resource_occupation.entity_no = mch_resource_command.entity_no）`
- `mch_resource_occupation_unit.occupation_no → mch_resource_occupation.occupation_no（同时匹配 mch_resource_occupation_unit.tenant_no = mch_resource_occupation.tenant_no；mch_resource_occupation_unit.entity_no = mch_resource_occupation.entity_no）`
- `mch_resource_occupation_unit.start_command_no → mch_resource_command.command_no（同时匹配 mch_resource_occupation_unit.tenant_no = mch_resource_command.tenant_no；mch_resource_occupation_unit.entity_no = mch_resource_command.entity_no）`
- `mch_resource_occupation_segment.occupation_no → mch_resource_occupation.occupation_no（同时匹配 mch_resource_occupation_segment.tenant_no = mch_resource_occupation.tenant_no；mch_resource_occupation_segment.entity_no = mch_resource_occupation.entity_no）`
- `mch_resource_occupation_segment.resource_no → mch_resource.resource_no（同时匹配 mch_resource_occupation_segment.tenant_no = mch_resource.tenant_no；mch_resource_occupation_segment.entity_no = mch_resource.entity_no）`
- `mch_resource_occupation_bucket.occupation_no → mch_resource_occupation.occupation_no（同时匹配 mch_resource_occupation_bucket.tenant_no = mch_resource_occupation.tenant_no；mch_resource_occupation_bucket.entity_no = mch_resource_occupation.entity_no）`
- `mch_resource_occupation_bucket.resource_no → mch_resource.resource_no（同时匹配 mch_resource_occupation_bucket.tenant_no = mch_resource.tenant_no；mch_resource_occupation_bucket.entity_no = mch_resource.entity_no）`
- `ord_offline_record_event.record_no → ord_offline_record.record_no（同时匹配 ord_offline_record_event.tenant_no = ord_offline_record.tenant_no）`
- `mch_operating_entity.owner_user_no → usr_account.user_no（同时匹配 mch_operating_entity.tenant_no = usr_account.tenant_no）`
- `mbr_brand_audience_snapshot.legal_entity_no → mch_entity.entity_no（同时匹配 mbr_brand_audience_snapshot.tenant_no = mch_entity.tenant_no）`
- `pmt_brand_coupon_source.cost_rule_version_no → pmt_brand_cost_rule.rule_version_no（同时匹配 pmt_brand_coupon_source.tenant_no = pmt_brand_cost_rule.tenant_no）`
- `pmt_brand_coupon_command.source_no → pmt_brand_coupon_source.source_no（同时匹配 pmt_brand_coupon_command.tenant_no = pmt_brand_coupon_source.tenant_no；pmt_brand_coupon_command.management_no = pmt_brand_coupon_source.management_no；pmt_brand_coupon_command.brand_no = pmt_brand_coupon_source.brand_no；pmt_brand_coupon_command.entity_no = pmt_brand_coupon_source.entity_no）`
- `pmt_brand_cost_rule.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_rule.tenant_no = mch_entity.tenant_no）`
- `pmt_brand_cost_snapshot.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_snapshot.tenant_no = mch_entity.tenant_no）`
- `pmt_brand_cost_snapshot.rule_version_no → pmt_brand_cost_rule.rule_version_no（同时匹配 pmt_brand_cost_snapshot.tenant_no = pmt_brand_cost_rule.tenant_no；pmt_brand_cost_snapshot.management_no = pmt_brand_cost_rule.management_no；pmt_brand_cost_snapshot.brand_no = pmt_brand_cost_rule.brand_no；pmt_brand_cost_snapshot.issuer_entity_no = pmt_brand_cost_rule.issuer_entity_no）`
- `pmt_brand_cost_statement.issuer_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_statement.tenant_no = mch_entity.tenant_no）`
- `pmt_brand_cost_statement.expense_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_statement.tenant_no = mch_entity.tenant_no）`
- `pmt_brand_cost_fact.source_no → pmt_brand_cost_source.source_no（同时匹配 pmt_brand_cost_fact.tenant_no = pmt_brand_cost_source.tenant_no；pmt_brand_cost_fact.source_type = pmt_brand_cost_source.source_type）`
- `pmt_brand_cost_fact.expense_entity_no → mch_entity.entity_no（同时匹配 pmt_brand_cost_fact.tenant_no = mch_entity.tenant_no）`
- `sys_approval.instance_no → ent_instance.instance_no（同时匹配 sys_approval.tenant_no = ent_instance.tenant_no）`
- `ord_pos_activity_line.apply_no → pmt_apply.apply_no（同时匹配 ord_pos_activity_line.tenant_no = pmt_apply.tenant_no）`
- `ord_pos_activity_line.activity_version_no → pmt_activity_version.version_no（同时匹配 ord_pos_activity_line.tenant_no = pmt_activity_version.tenant_no）`
- `pmt_reservation.tier_no → pmt_recharge_tier.tier_no（同时匹配 pmt_reservation.tenant_no = pmt_recharge_tier.tenant_no；pmt_reservation.version_no = pmt_recharge_tier.version_no）`
- `pmt_invite.activity_version_no → pmt_activity_version.version_no（同时匹配 pmt_invite.tenant_no = pmt_activity_version.tenant_no）`
- `ord_pay_group.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_pay_group.tenant_no = mbr_guest_registration.tenant_no；ord_pay_group.entity_no = mbr_guest_registration.entity_no；ord_pay_group.store_no = mbr_guest_registration.store_no）`
- `ord_store_order.guest_no → mbr_guest_registration.guest_no（同时匹配 ord_store_order.tenant_no = mbr_guest_registration.tenant_no；ord_store_order.entity_no = mbr_guest_registration.entity_no；ord_store_order.store_no = mbr_guest_registration.store_no）`
