<!-- 由 trade-dev-inventory.py 生成，README 引用本段 -->
- 交易域表 279 张（非设计表 174 张）；Mapper 640 个（句柄库与设计库不符 30 个）；服务层类 1441 个；入口 Controller 462 个、端点 2371 个。

**端点分布（端 × 行业）**

| 端 \ 行业 | 零售 | 美业 | 餐饮 |
|---|---:|---:|---:|
| B端 | 762 | 32 | 216 |
| 运营端 | 427 | 0 | 3 |
| C端 | 145 | 2 | 29 |
| 内部 | 327 | 46 | 328 |
| 支付 | 25 | 0 | 0 |
| 其他 | 17 | 0 | 12 |

**设计表 → Mapper**（n_trade + n_industry 共 109 张）：N 个实体Mapper共表，收为一个 10；实体Mapper在行业插件，移到基座 4；已完成 41；已有 41；待建实体Mapper 13

**方案覆盖**（按类、Mapper、端点计数；一个对象可属多个方案）

| 方案 | 分组 | 名称 | 内容 | 涉及类 | 涉及 Mapper | 涉及端点 |
|---|---|---|---|---:|---:|---:|
| T0 | 主干 | 报价单一入口（A0） | 一套 ord_price_quote(_line/_allocation)；拆 CheckoutServiceImpl | 14 | 7 | 111 |
| T1 | 主干 | 开单单一入口与订单行组装（A1） | 一个开单服务 + 一个订单行组装器；ord_item_component | 102 | 25 | 348 |
| T2 | 主干 | 收款 ord_payment（A2） | ord_payment 实体与收款服务；后付走 WAIT_OFFLINE_PAY；耗卡资产抵扣 | 47 | 6 | 179 |
| T3 | 主干 | 履约与执行统一（A3） | ord_fulfillment(_unit) / ord_execution；服务执行并入履约推进 | 4 | 3 | 70 |
| T4 | 主干 | 售后统一（A4） | ord_after_sale(_item) / ord_refund_obligation；改应收并入售后「修改」 | 39 | 14 | 149 |
| T5 | 主干 | 事件回路与去回调（A5、M7） | 行业订阅订单事件；基座不再同步回调行业 | 8 | 0 | 58 |
| T6 | 主干 | 来源容器（M4、M5） | 到店单 ord_visit、预约单 ord_appointment 由基座提供，插件经端口 | 2 | 3 | 27 |
| T7 | 主干 | 状态机唯一入口（M1、L6） | 清旁路写；状态短值 | 4 | 0 | 11 |
| T8 | 主干 | 大类拆分（单类 ≤200 行） | 按业务能力拆 Service | 439 | 0 | 385 |
| H1 | 主干 | 模块句柄改绑 | Mapper 的句柄库与设计库不符（会员营销、评价、物流、打印等），按代码与81库对账 §六 改绑 | 0 | 30 | 0 |
| P1 | 商品 | 商品模型对齐 ADR-068（M2） | industry_code/ext、sku_kind、OPTION 列、6 张无实体表 | 71 | 38 | 173 |
| R2b | 零售 | 收货地址 | usr_address 设计缺口 | 2 | 1 | 52 |
| R2c | 零售 | 结账报价落库 | 见结账与报价-需求重整与清单 | 23 | 10 | 126 |
| R2d | 零售 | 权益/改价/费用分摊 | → ord_price_quote_allocation | 18 | 9 | 50 |
| R2e | 零售 | 计价定义 | → ord_pricing_definition | 7 | 7 | 28 |
| R2f | 零售 | 退役与卡券 | 库存同步表、旧券 | 19 | 12 | 64 |
| R3 | 零售 | S4 其余旧表 | 收款、售后、来源并入设计表 | 74 | 22 | 192 |
| R4 | 零售 | S5 履约与执行旧表 | → ord_fulfillment(_unit)/ord_execution | 53 | 13 | 135 |
| R5 | 零售 | S7 预约与资源 | mch_* → rsv_* | 14 | 20 | 23 |
| R6 | 零售 | S6 渠道、S8 社区团购询价 | → chn_* / cmt_* / rfq_* | 29 | 23 | 247 |
| B1 | 美业 | 到店登记 | ind_guest_registration | 1 | 1 | 0 |
| B2 | 美业 | 预约资源写入与恢复 | 预约单经基座端口（T6）+ rsv_booking | 1 | 9 | 0 |
| B3 | 美业 | 服务执行 | 并入 T3 | 2 | 0 | 10 |
| B4 | 美业 | 结账收款 | 经 T0/T1/T2 | 3 | 0 | 31 |
| F1 | 餐饮 | 商品类 fnb_* 并入 prd_* | db-split-manifest 已裁定去向 | 18 | 25 | 100 |
| F2 | 餐饮 | 台账 → 到店单 | fnb_check → ord_visit（T6） | 13 | 4 | 259 |
| F3 | 餐饮 | 后付走 WAIT_OFFLINE_PAY | 删 acceptUnpaid 旁路（T2/T7） | 1 | 0 | 99 |
| F4 | 餐饮 | 订单行明细 → ord_item_component | fnb_order_modifier/_component | 20 | 7 | 231 |
| F5 | 餐饮 | 金额列登记为只读快照（M6） | fnb_settlement 等 | 15 | 6 | 158 |
