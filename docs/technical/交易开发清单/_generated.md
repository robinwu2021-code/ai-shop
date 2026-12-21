<!-- 由 trade-dev-inventory.py 生成，README 引用本段 -->
- 交易域表 249 张（非设计表 143 张）；Mapper 462 个（句柄库与设计库不符 32 个）；服务层类 1085 个；入口 Controller 410 个、端点 2041 个。

**端点分布（端 × 行业）**

| 端 \ 行业 | 零售 | 美业 | 餐饮 |
|---|---:|---:|---:|
| B端 | 766 | 43 | 213 |
| 运营端 | 345 | 0 | 3 |
| C端 | 138 | 2 | 29 |
| 内部 | 144 | 46 | 289 |
| 其他 | 22 | 0 | 1 |

**设计表 → Mapper**（n_trade + n_industry 共 111 张）：N 个实体Mapper共表，收为一个 5；已完成 34；已有 47；待建实体Mapper 18；有实体Mapper但句柄不对 7

**方案覆盖**（按类、Mapper、端点计数；一个对象可属多个方案）

| 方案 | 分组 | 名称 | 内容 | 涉及类 | 涉及 Mapper | 涉及端点 |
|---|---|---|---|---:|---:|---:|
| T0 | 主干 | 报价单一入口（A0） | 一套 ord_price_quote(_line/_allocation)；拆 CheckoutServiceImpl | 13 | 7 | 102 |
| T1 | 主干 | 开单单一入口与订单行组装（A1） | 一个开单服务 + 一个订单行组装器；ord_item_component | 51 | 15 | 217 |
| T2 | 主干 | 收款 ord_payment（A2） | ord_payment 实体与收款服务；后付走 WAIT_OFFLINE_PAY；耗卡资产抵扣 | 42 | 10 | 172 |
| T3 | 主干 | 履约与执行统一（A3） | ord_fulfillment(_unit) / ord_execution；服务执行并入履约推进 | 6 | 4 | 72 |
| T4 | 主干 | 售后统一（A4） | ord_after_sale(_item) / ord_refund_obligation；改应收并入售后「修改」 | 40 | 17 | 171 |
| T5 | 主干 | 事件回路与去回调（A5、M7） | 行业订阅订单事件；基座不再同步回调行业 | 8 | 0 | 58 |
| T6 | 主干 | 来源容器（M4、M5） | 到店单 ord_visit、预约单 ord_appointment 由基座提供，插件经端口 | 1 | 3 | 27 |
| T7 | 主干 | 状态机唯一入口（M1、L6） | 清旁路写；状态短值 | 2 | 0 | 11 |
| T8 | 主干 | 大类拆分（单类 ≤200 行） | 按业务能力拆 Service | 346 | 0 | 340 |
| H1 | 主干 | 模块句柄改绑 | Mapper 的句柄库与设计库不符（会员营销、评价、物流、打印等），按代码与81库对账 §六 改绑 | 0 | 32 | 0 |
| P1 | 商品 | 商品模型对齐 ADR-068（M2） | industry_code/ext、sku_kind、OPTION 列、6 张无实体表 | 70 | 31 | 169 |
| R2b | 零售 | 收货地址 | usr_address 设计缺口 | 2 | 1 | 48 |
| R2c | 零售 | 结账报价落库 | 见结账与报价-需求重整与清单 | 24 | 11 | 92 |
| R2d | 零售 | 权益/改价/费用分摊 | → ord_price_quote_allocation | 15 | 8 | 38 |
| R2e | 零售 | 计价定义 | → ord_pricing_definition | 7 | 7 | 28 |
| R2f | 零售 | 退役与卡券 | 库存同步表、旧券 | 19 | 12 | 59 |
| R3 | 零售 | S4 其余旧表 | 收款、售后、来源并入设计表 | 39 | 17 | 135 |
| R4 | 零售 | S5 履约与执行旧表 | → ord_fulfillment(_unit)/ord_execution | 23 | 13 | 117 |
| R5 | 零售 | S7 预约与资源 | mch_* → rsv_* | 0 | 7 | 0 |
| R6 | 零售 | S6 渠道、S8 社区团购询价 | → chn_* / cmt_* / rfq_* | 60 | 23 | 330 |
| B1 | 美业 | 到店登记 | ind_guest_registration | 1 | 1 | 0 |
| B2 | 美业 | 预约资源写入与恢复 | 预约单经基座端口（T6）+ rsv_booking | 0 | 0 | 0 |
| B3 | 美业 | 服务执行 | 并入 T3 | 2 | 0 | 10 |
| B4 | 美业 | 结账收款 | 经 T0/T1/T2 | 3 | 0 | 31 |
| F1 | 餐饮 | 商品类 fnb_* 并入 prd_* | db-split-manifest 已裁定去向 | 18 | 25 | 100 |
| F2 | 餐饮 | 台账 → 到店单 | fnb_check → ord_visit（T6） | 13 | 4 | 248 |
| F3 | 餐饮 | 后付走 WAIT_OFFLINE_PAY | 删 acceptUnpaid 旁路（T2/T7） | 1 | 0 | 99 |
| F4 | 餐饮 | 订单行明细 → ord_item_component | fnb_order_modifier/_component | 21 | 8 | 263 |
| F5 | 餐饮 | 金额列登记为只读快照（M6） | fnb_settlement 等 | 15 | 6 | 162 |
