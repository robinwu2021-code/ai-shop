#!/usr/bin/env python3
"""门店交易库 n_trade、行业库 n_industry 的建库建表语句：在字段草案生成的基础 DDL 上套用零售域第二段已定的改动。

用法：
    python3 scripts/gen-retail-ddl.py <基础 DDL 目录>          # 生成
    python3 scripts/gen-retail-ddl.py <基础 DDL 目录> --check  # 只核对产物是否最新

基础 DDL 是 ai-shop-slim 的 docs/technical/design/schema/ddl/05-n_trade.sql、06-n_industry.sql（字段草案生成，
14 个库共用一个生成器，那边不动）。改动的依据：
    docs/technical/零售域-第二段建议方案与表清单.md   A1（D1–D7 统一修法）、A2、A3、A4、A6、B1–B3、C
    docs/technical/零售域-状态短值换值表.md           状态列注释里的取值
美业服务执行的表取自 docs/technical/design/schema/retail-ddl/beauty-execution-tables.sql。
餐饮（TDD-餐饮域迁移新库）：餐饮在行业库的 26 张一律取 retail-ddl/food-industry-tables.sql 的定稿结构（与代码测过的一致）；
其中门店设备、厨房事件、语音指令取代基础 DDL 的 fnb_kds_event，ADR-068 修订一、二收回的 8 张按位置补上；
平台库去掉搬走的 mch_store_device。
服务定义（TDD-美业域迁移新库 §2.8，用户 2026-11-28 定）：交易库新增 prd_service_definition，取自
retail-ddl/service-definition-tables.sql，接在 prd_fulfillment_requirement 之后；后者加 definition_version。
连锁（连锁-交接 §3，与 .61 实际结构一致，2026-11-29 核对）：交易库 prd_goods 加来源与改价开关（D5、D6）、
ord_price_quote_allocation 加优惠承担主体（D8）；平台库 mch_hq_release 挂连锁（D2），补 mch_settlement_designation（D3，
取自 retail-ddl/chain-platform-tables.sql，接在 mch_hq_release_store 之后）。
店长授权单（S-4）：平台库补 mch_manager_grant，取自 retail-ddl/manager-grant-tables.sql，接在 mch_pos_staff_pin 之后。
商家端独立登录（TDD-商家端独立登录与员工帐号 W1）：平台库补 mch_login、mch_login_credential，取自
retail-ddl/merchant-login-tables.sql，接在 mch_login_log 之后；成员、主体等表加 login_no 列（merchant_login()）。
打印事实（用户 2026-12-08）：交易库新增 biz_print_fact，取自 retail-ddl/print-fact-tables.sql，接在 rfq_quote 之后。
产物：ddl-target/inputs/01-n_base.sql（规划输入）、ddl/05-n_trade.sql、ddl/06-n_industry.sql。
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import order_store_rename  # noqa: E402
OUT = ROOT / 'docs/technical/design/schema/ddl'
BEAUTY = ROOT / 'docs/technical/design/schema/retail-ddl/beauty-execution-tables.sql'
FOOD_DEVICE = ROOT / 'docs/technical/design/schema/retail-ddl/food-industry-tables.sql'
CHAIN_PLATFORM = ROOT / 'docs/technical/design/schema/retail-ddl/chain-platform-tables.sql'
MANAGER_GRANT = ROOT / 'docs/technical/design/schema/retail-ddl/manager-grant-tables.sql'
MERCHANT_LOGIN = ROOT / 'docs/technical/design/schema/retail-ddl/merchant-login-tables.sql'
# 设备出口（TDD-餐饮域迁移新库 §2.8）：行业库里被取代的表 -> 取代它的表（放在原位置）
INDUSTRY_REPLACED = {'fnb_kds_subscription': ['ind_store_device', 'fnb_kds_subscription'],
                     'fnb_kds_event': ['fnb_kitchen_event', 'fnb_kds_voice_command']}
INDUSTRY_ADDED = {  # ADR-068 修订一、二收回行业库的表：接在哪张表之后
    'fnb_kitchen_ticket': ['fnb_kitchen_task'],
    'fnb_table': ['fnb_table_occupancy', 'fnb_table_operation', 'fnb_reservation', 'fnb_reservation_table',
                  'fnb_service_slot', 'fnb_capacity_claim', 'fnb_service_calendar'],
}
PLATFORM_MOVED = 'mch_store_device'  # 平台库搬到行业库的表
SERVICE_DEFINITION = ROOT / 'docs/technical/design/schema/retail-ddl/service-definition-tables.sql'
APPOINTMENT_COMMAND = ROOT / 'docs/technical/design/schema/retail-ddl/appointment-command-tables.sql'
PRINT_FACT = ROOT / 'docs/technical/design/schema/retail-ddl/print-fact-tables.sql'
TERMINAL_PAYMENT = ROOT / 'docs/technical/design/schema/retail-ddl/terminal-payment-tables.sql'
TRADE_ADDED_SOURCES = [SERVICE_DEFINITION, PRINT_FACT, TERMINAL_PAYMENT]
TRADE_ADDED = {  # 交易库新增的表（取自定稿结构文件，原样保留）：接在哪张表之后
    'prd_fulfillment_requirement': ['prd_service_definition'],
    # 打印事实（用户 2026-12-08，Pocket 04-B12打印方案与表清单）：由平台服务库移来，与业务同事务冻结，接在最后一张表之后
    'rfq_quote': ['biz_print_fact'],
    # 指定终端收款尝试（用户 2026-12-10 批准，审查单-交易库-ord_terminal_payment）：接在收款记录之后
    'ord_payment': ['ord_terminal_payment'],
    # 预约的资源命令 ord_appointment_command（APPOINTMENT_COMMAND）不再建：ADR-068 修订三取消了宿主与美业之间的命令协议
}
# ADR-068 修订三（用户 2026-12-04，TDD-美业预约收口行业库 §2.1）：资源预约与美业预约单整段移到行业库，排在最后。
# 在全部列规则、键规则、审计列补齐之后再移，所以移过去的结构与原来在交易库时逐字一致，只改下面列出的几处。
BOOKING_TO_INDUSTRY = {
    'rsv_resource': 'rsv_resource', 'rsv_schedule_rule': 'rsv_schedule_rule',
    'rsv_personnel_skill': 'rsv_personnel_skill', 'rsv_resource_bucket': 'rsv_resource_bucket',
    'rsv_booking': 'rsv_booking', 'rsv_booking_unit': 'rsv_booking_unit', 'rsv_booking_segment': 'rsv_booking_segment',
    'ord_appointment': 'bty_appointment', 'ord_appointment_item': 'bty_appointment_item',
    'ord_appointment_revision': 'bty_appointment_revision',
}
BOOKING_DROP_COLUMNS = {'bty_appointment_revision': ['next_retry_at', 'applying_key']}  # 只为跨方「在途」存在
BOOKING_ADD_COLUMNS = {  # 接在哪一列之后
    'rsv_booking_segment': ('updated_by', [
        "`source_appointment_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段所属有效预约占用的来源单号'",
        "`resource_personnel_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '未结束段当前有效资源的技师号，区别于开段快照'",
    ]),
    'bty_appointment_revision': ('plan_hash', [
        "`request_key_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '请求键摘要：同一门店同一动作同一键只受理一次（防重，取代 n_common 统一防重）；系统发起的修订为空'",
        "`request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规范化请求体摘要：同键重放时比对，不同即冲突'",
    ]),
}
BOOKING_ADD_KEYS = {
    'rsv_booking_segment': [
        "  KEY `idx_rcs_busy` (`tenant_no`,`entity_no`,`resource_no`,(COALESCE(GREATEST(actual_end_at,IF(cleaning_from IS NULL,actual_end_at,cleaning_completed_at)),CAST('9999-12-31 23:59:59.999' AS DATETIME(3))))) INVISIBLE",
        "  KEY `idx_rcs_overdue` (`tenant_no`,`deleted`,`actual_end_at`,`expected_end_at` DESC,`id`,`entity_no`,`source_appointment_no`,`resource_personnel_no`,`source_group_ref`) INVISIBLE",
    ],
    'bty_appointment_revision': [
        "  UNIQUE KEY `uk_bty_appointment_revision_request` (`tenant_no`, `entity_no`, `store_no`, `action`, `request_key_hash`)",
        "  KEY `idx_bty_appointment_revision_expiry` (`tenant_no`, `status`, `expires_at`)",
    ],
}
BOOKING_COMMENTS = {  # (表, 原注释片段) -> 新片段
    ('bty_appointment', "资源占用编号（平台基础库的预约占位）"): "资源占用编号（本库 rsv_booking.hold_no）",
    ('bty_appointment', "资源占用走平台基础的预约"): "资源占用在本库 rsv_booking",
    ('bty_appointment_revision',
     "版本状态：DRAFT 草稿、APPLYING 在途（资源命令已发）、CONFIRMED 已生效、REJECTED 资源拒绝、RELEASING 待释放、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃"):
        "版本状态：DRAFT 草稿、CONFIRMED 已生效、REJECTED 资源拒绝、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃",
    ('bty_appointment_revision', "；转在途与许可时核对预约单仍是这一版"): "；确认时核对预约单仍是这一版",
    ('bty_appointment_revision', "冻结的资源计划（原样作资源命令载荷）"): "冻结的资源计划（确认时按它写 rsv_booking）",
}
STATUS = ROOT / 'docs/technical/零售域-状态短值换值表.md'

# ---------- 表的去留（B1、B3、C1） ----------
TRADE_TO_INDUSTRY = {  # 交易库移到行业库：旧名 -> 新名
    'ord_assignment': 'ind_assignment',
    'ord_queue_ticket': 'fnb_queue_ticket',
    'ord_custody': 'fnb_custody',
    'ord_custody_movement': 'fnb_custody_movement',
    'ord_commission_rule': 'ind_commission_rule',
}
TRADE_DROP = {
    'ord_address': '收货地址属于用户资料，归平台基础库（C1）',
    'prd_spec_value_usage': '并入 prd_spec_usage（C1）',
}
TABLE_COMMENT = {
    'ind_assignment': '人员指派与交接：谁在负责这张到店单、这个服务任务；美业服务参与、餐饮服务交接与责任都记在这里，交接就是换一条',
    'ind_commission_rule': '提成规则：按什么算、多少；每行一版，带生效起止，提成按当时那一版算。提成在行业库计提，不进账务结算库（只管支付收款）',
}

# ---------- 加列（B2 等） ----------
ADD_COLUMNS = {
    # 订单改造 D2（2026-12-15，TDD-订单改造D2-门店订单加列与双写）：门店订单带上付款、渠道、履约；顺序见设计 DDL
    'ord_sub_order': [
        "`order_channel` varchar(16) NOT NULL DEFAULT 'STORE' COMMENT '下单渠道：STORE 门店、ONLINE 自家线上、PLATFORM 外部平台；建单时写定'",
        "`pay_state` varchar(20) NOT NULL DEFAULT 'UNPAID' COMMENT '付款状态（页面用，不参与状态机）：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID'",
        "`pay_stage` varchar(16) NOT NULL DEFAULT 'NONE' COMMENT '待付款的子阶段：NONE 普通、POINTS_PENDING 等积分确认、OFFLINE 等线下付款；付清后为 NONE'",
        "`progress` varchar(20) NOT NULL DEFAULT 'NONE' COMMENT '履约状态（页面用）：NONE 门店单、NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED'",
        "`pay_summary` varchar(64) DEFAULT NULL COMMENT '付款方式摘要：CARD、QR、LINK、CASH，分次用 + 连接'",
        "`checkout_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '启动结帐时间；列表排序、按日期筛'",
        "`currency` varchar(8) NOT NULL DEFAULT 'TWD' COMMENT '币种，ISO 4217 代码'",
        "`paid_at` bigint DEFAULT NULL COMMENT '付款成功时间（毫秒时间戳）'",
        "`pay_deadline_at` bigint DEFAULT NULL COMMENT '付款截止时间（毫秒时间戳），超过自动取消'",
        "`payable_sealed_at` bigint DEFAULT NULL COMMENT '应付金额封存时间（毫秒时间戳）：发起收款后禁止改价'",
        "`pay_scene` varchar(16) DEFAULT NULL COMMENT '下单端：MP_WECHAT、MP_ALIPAY、IOS、ANDROID、H5、POS'",
        "`receipt_provenance` varchar(24) DEFAULT NULL COMMENT '收款依据来源：PAY_DOMAIN 支付库回执、MERCHANT_DECLARED 商家自报线下收款'",
        "`offline_confirmed_by` varchar(32) DEFAULT NULL COMMENT '线下收款的确认人（B 端操作员编号）'",
        "`offline_confirmed_at` bigint DEFAULT NULL COMMENT '线下收款的确认时间（毫秒时间戳）'",
        "`client_order_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '客户端（POS/小程序）生成的本地单号，用于对账与离线补传'",
        "`invoice_timing` varchar(16) DEFAULT NULL COMMENT '开票时机：ON_PAID 付款即开、MANUAL 手动开、LATER 稍后开；空表示跟门店开票设定'",
        "`replaces_store_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '这张门店订单替代的原门店订单号（原单刷卡结果不明、另开新单）'",
        "`points_integrated` tinyint NOT NULL DEFAULT 0 COMMENT '是否已接入积分抵扣/发放计算：1 是、0 否'",
        "`ready_at` datetime(3) DEFAULT NULL COMMENT '已备好时间（线上订单）；算 progress 的 READY_* 用'",
        # 订单改造 K3（2026-12-15）：单店不再建合并支付单，零售建单去重的操作号搬到门店订单
        "`operation_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '建单操作号：零售为建单幂等键的摘要，同一操作只建一张单（订单改造 K3，从 ord_pay_group 搬来）'",
        # 店内备注（TDD-线上单当面收款与备注取消 §2.3，n_trade V18）；接在 remark 之后
        "`store_remark` varchar(255) DEFAULT NULL COMMENT '店内备注，商家填写，顾客看不到'",
    ],
    # 连锁第三期 D5、D6：门店商品记来自哪件总部商品、哪次下发；总部商品上记门店能否改价（连锁-交接 §3.2）
    'prd_goods': [
        "`source_goods_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来自哪件总部商品；空 = 本店自建'",
        "`source_revision_no` int DEFAULT NULL COMMENT '套用的总部商品修订号'",
        "`source_release_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来自哪次总部下发（mch_hq_release）'",
        "`store_price_editable` tinyint NOT NULL DEFAULT 0 COMMENT '总部商品上：下发后门店能否改价，1 能 / 0 不能'",
    ],
    # 连锁第四期 D8：优惠由哪个主体承担（连锁-交接 §3.3）
    'ord_price_quote_allocation': [
        "`bearer_entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '承担这笔优惠的主体；跨主体时清分直接取'",
        # TDD-试算与报价统一 §6.11
        "`benefit_name` varchar(128) DEFAULT NULL COMMENT '下单时的优惠名称快照：活动名、券名、等级名，活动改名不跟着变；人工优惠为空，原因在 reason'",
    ],
    # 服务的要求挂服务定义版本，非服务留空；revision_no 仍只表示商品修订号（用户 2026-11-28 定，TDD-美业域迁移新库 §2.8）
    'prd_fulfillment_requirement': [
        "`definition_version` int DEFAULT NULL COMMENT '所属服务定义版本（prd_service_definition）；服务的要求挂这一列，非服务为空'",
    ],
    'ord_price_quote': [
        "`confirmation_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '顾客确认编号（原柜台结账确认）'",
        "`confirmed_at` datetime(3) DEFAULT NULL COMMENT '顾客确认时间'",
        "`confirmed_by` varchar(64) DEFAULT NULL COMMENT '确认人'",
        # TDD-T0报价接主干开单 §2.2：报价引擎复核报价要用（12-09）
        "`facts_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '计价输入事实摘要：复核报价时与重算结果比对'",
        "`request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '报价请求（来源 + 意图）摘要：复核报价时与重算结果比对'",
    ],
    # 22 号 D2：保留原单另开新单时，新单记它替代了哪张原单（审查单-交易库-ord_order-replaces_order_no-2026-12-14）
    'ord_order': [
        "`replaces_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '这张门店销售单替代的原单号（OD）：原单刷卡结果不明、保留原单另开新单时由收银端带上；原单之后才付成功的那笔判为异常收款 DUPLICATE_AFTER_REORDER'",
    ],
    # 上线清单 D2（2026-12-16，发布脚本 51）：旧库已有、新库漏建，实体在读写；D2「防重列不进业务表」要等售后改用统一防重后再删
    'ord_after_sale': [
        "`source_request_key` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源请求键（SHA-256）：行业发起的售后按它防重，与 source_system 一起唯一；顾客自助为空'",
        "`source_request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源请求内容摘要（SHA-256）：同键重放时比对，不同即冲突'",
    ],
    # 订单改造 V2（2026-12-15，TDD-订单改造V2V3-餐饮结帐与先付）：餐饮后付结帐一桌合成一张门店订单，行记来源批次
    'ord_item': [
        "`coupon_share_minor` bigint DEFAULT NULL COMMENT '本行承担的券抵扣（分），下单时写定；没用券或旧单为空'",
        "`source_batch_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源批次：行业结帐汇总行来自哪一次加菜（餐饮 fnb_order_batch.batch_no，订单改造 V2）；其余为空'",
    ],
    'ord_payment': [
        "`request_key` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '调用方业务身份键（同一来源同一键只记一笔）'",
        "`offline_request_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '线下记账原请求摘要'",
        "`offline_history` json NULL COMMENT '线下记账创建、更正、作废和退款留痕'",
        # 扫码篇 AS-4（2026-12-16）：门店代收行记 near-pay 收款入口；n_trade 模块迁移 V2
        "`pay_entry` varchar(32) DEFAULT NULL COMMENT 'near-pay 收款入口：CARD_TERMINAL 终端刷卡 / SCAN_CUSTOMER 扫顾客付款码 / SHOW_QR 显示收款码 / STATIC_QR 门店固定码 / PAY_LINK 付款链接 / ONLINE_CHECKOUT 线上结帐（门店代收行；扫码篇 AS-4，退款行沿用原收款行）'",
    ],
    'ord_refund_obligation': [
        "`input_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '义务输入摘要（防重放）'",
    ],
    'ord_after_sale_item': [
        "`coupon_return_minor` bigint NOT NULL DEFAULT 0 COMMENT '本行本次退回的券额（分）：分到本行的券额按已退件数累计取整，补贴结算与对账用'",
    ],
    'ord_execution': [
        "`source_type` varchar(16) DEFAULT NULL COMMENT '执行来源：ORDER 订单、MANUAL 手工受理'",
        "`source_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源编号'",
    ],
    'ord_fulfillment': [
        "`evidence_json` json NULL COMMENT '渠道履约证据（原渠道履约关联与证据账本）'",
    ],
    'rsv_booking': [
        "`current_key` varchar(64) COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`is_current` = 1) then `source_no` end)) STORED COMMENT '当前占用的仲裁键：当前行等于来源编号，否则为空（取代 mch_booking_owner）'",
    ],
    # 限量与临时停售（TDD-限量与临时停售 §2.1，V16）：同一范围至多一条在生效
    'prd_sales_quota': [
        "`active_key` varchar(160) COLLATE utf8mb4_bin GENERATED ALWAYS AS (CASE WHEN `status` = 'ACTIVE' AND `deleted` = 0 THEN CONCAT_WS('|', `mode`, `store_no`, `sku_no`, COALESCE(CONCAT(`business_date`, ''), ''), COALESCE(`order_source`, ''), COALESCE(`fulfillment`, '')) END) STORED COMMENT '生效中 = 方式|门店|SKU|营业日|来源|履约，解除后为空；配合唯一键保证同一范围的规则至多一条在生效'",
    ],
    'prd_stock_lock': [
        "`source_manifest_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '来源清单摘要'",
        "`lifecycle_version` int NOT NULL DEFAULT 0 COMMENT '生命周期版本'",
        "`confirmation_operation_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '确认操作号'",
        "`claim_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '餐饮限量领用编号（并入）'",
        # 用户 2026-12-23 批准（deploy/ume/food-tables/06）
        "`claim_qty` decimal(18,6) DEFAULT NULL COMMENT '限量占用的小数数量（称重菜）；空表示数量就是 qty'",
    ],
    'prd_spec_usage': [
        "`value_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '规格值编号；为空表示整个维度（并入原规格值使用范围）'",
        "`label_override` varchar(64) DEFAULT NULL COMMENT '改叫的名字'",
        "`favorite` tinyint NOT NULL DEFAULT 0 COMMENT '是否常用'",
    ],
    'prd_store_catalog': [
        # 不用 json 类型：MySQL 会把 JSON 规范化（键排序、去空白），读回来的文本与写入时不同，
        # 快照摘要按写入文本算，读出即对不上（商品领域迁移批次 2-g，用户 2026-11-28 确认改 DDL）
        "`frozen_content` mediumtext NULL COMMENT '冻结内容（结账对账用）：发布时的原文，快照摘要按它算'",
        "`snapshot_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '快照摘要'",
    ],
    # 美业服务参与并入指派表（B-4，B-6 同步）：参与原有的「有效门店任职」与「原计划安排」两个号
    'ind_assignment': [
        "`employment_assignment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '人员当时有效的门店任职号（美业服务参与）'",
        "`planned_assignment_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '对应的预约计划安排号（美业服务参与）'",
    ],
    # 预约修订承担一次变更的整个生命周期（TDD-美业域迁移新库 §2.6 第 4–6 项，用户 2026-11-28 定方向 A）：收掉美业的预约准备、
    # 当前行、预约操作、资源围栏 4 张；每条资源命令一行另在 ord_appointment_command（收掉资源意向、资源决策）。请求防重走统一防重
    'ord_appointment_revision': [
        "`change_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '变更号：这次变更对外的编号（出参的 operationNo）；草稿在受理时取号，取消、爽约的修订也有'",
        "`based_on_revision` bigint DEFAULT NULL COMMENT '草稿基于的预约单版本（ord_appointment.version，新约为 0）；转在途与许可时核对预约单仍是这一版'",
        "`actor_kind` varchar(32) DEFAULT NULL COMMENT '发起人类型（同一发起方下的细分，如店主、员工、顾客本人）'",
        "`action` varchar(24) DEFAULT NULL COMMENT '这次变更做什么：CREATE 新约、CHANGE 改约、RECEPTION_CHANGE 到店后改、CANCEL 取消、NO_SHOW 爽约'",
        "`frozen_plan` longtext NULL COMMENT '冻结的资源计划（原样作资源命令载荷）；取消、爽约的修订沿用当前那一版的计划'",
        "`plan_hash` char(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '资源计划摘要，核对回执用'",
        "`reject_code` varchar(64) DEFAULT NULL COMMENT '资源拒绝或释放的原因码'",
        "`next_retry_at` datetime(3) DEFAULT NULL COMMENT '在途或待释放时下次重试时刻；后台按它扫描，用行锁抢占'",
        "`applying_key` varchar(32) COLLATE utf8mb4_bin GENERATED ALWAYS AS ((case when (`status` in ('APPLYING','RELEASING')) then `appointment_no` end)) STORED COMMENT '同一预约只有一个变更在途的闸门：在途或待释放时等于预约单号，否则为空'",
    ],
    'ord_appointment': [
        "`work_order_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '已开的服务工单（行业库）；预约侧的护栏看这一列'",
        # 取消与爽约的凭证（原来只记在美业操作日志里，日志退役后归回预约；TDD-美业域迁移新库 §2.6 第 12 项，用户 2026-11-28 定）
        "`cancel_evidence_ref` varchar(128) DEFAULT NULL COMMENT '取消或爽约的凭证引用（如登记爽约时的证明材料）；没有为空'",
    ],
}

# ---------- 改列（整行替换基础 DDL 里的列定义） ----------
REPLACE_COLUMNS = {
    # 订单改造 D3（2026-12-15）：状态列放宽到 24，只写长名（WAIT_FULFILL、WAIT_OFFLINE_PAY、POINTS_PENDING）；注释见 COMMENT_OVERRIDES
    ('ord_order', 'status'): "`status` varchar(24) NOT NULL DEFAULT 'WAIT_PAY' COMMENT ''",
    # 订单领域 C1（2026-12-16）：订单类型必填；旧单由 n_trade V4 回填
    ('ord_sub_order', 'order_kind'): "`order_kind` varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT '订单类型：NORMAL 业务订单（有商品、服务或结账单）、QUICK_PAY 快捷支付（只输金额收款）、DINE_BATCH 堂食一次下单（加菜一次一单，钱由结账单收）；SERVICE_USE 预留给卡项服务核销单，暂无写入'",
    # 订单领域 R4（2026-12-17，n_trade V5）：代码最长写 19 位
    ('ord_after_sale', 'status'): "`status` varchar(24) NOT NULL DEFAULT 'APPLIED' COMMENT ''",
    ('ord_sub_order', 'status'): "`status` varchar(24) NOT NULL DEFAULT 'WAIT_PAY' COMMENT ''",
    # 订单改造 K3：单店门店订单没有合并支付单，终端收款、退款尝试只在多店时记合并支付单号
    ('ord_terminal_payment', 'pay_group_no'): "`pay_group_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '合并支付单号；单店门店订单为空（订单改造 K3）'",
    ('ord_terminal_refund', 'pay_group_no'): "`pay_group_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '合并支付单号；单店门店订单为空（订单改造 K3）'",
    # 取消原因放宽到 500：取消与爽约请求的原因最长 500 字，原来只记在美业操作日志里（TDD-美业域迁移新库 §2.6 第 12 项）
    ('ord_appointment', 'cancel_reason'): "`cancel_reason` varchar(500) DEFAULT NULL COMMENT '取消或爽约原因'",
    ('ord_appointment_revision', 'status'): "`status` varchar(10) DEFAULT NULL COMMENT '版本状态：DRAFT 草稿、APPLYING 在途（资源命令已发）、"
                                            "CONFIRMED 已生效、REJECTED 资源拒绝、RELEASING 待释放、SUPERSEDED 已被新版取代、EXPIRED 草稿过期、DISCARDED 已放弃'",
    # 租户号默认 MAIN：实体为空时插入不带这一列，没有默认值就写不进去（与行业库其余表对齐；餐饮的 11 张在定稿 DDL 里已改）
    ('bty_service_step', 'tenant_no'): "`tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户号'",
    # 美业服务参与并入指派表（B-4）：对象类型加 TASK
    ('ind_assignment', 'target_type'): "`target_type` varchar(24) DEFAULT NULL COMMENT '指派对象类型：VISIT 到店单、"
                                       "ITEM 订单行、UNIT 履约单元、APPOINTMENT_ITEM 预约项目行、TASK 美业服务任务'",
}

# ---------- 唯一约束（B2、附录一的降级与无处安放） ----------
ADD_UNIQUE = {
    'ord_payment': [('record_no',), ('entity_no', 'source', 'request_key'), ('pay_order_no', 'store_order_no'), ('redemption_no',), ('reversal_no',)],
    'ord_refund_obligation': [('execution_no', 'kind', 'source_no')],
    'ord_execution': [('execution_no',), ('unit_no', 'attempt_no')],
    'ord_fulfillment': [('fulfillment_no',)],
    'rsv_booking': [('entity_no', 'hold_no'), ('entity_no', 'store_no', 'source_type', 'current_key')],
    'ord_visit_attendee': [('attendee_no',)],
    'ord_sub_order': [('sub_order_no',)],
    'ord_order': [('order_no',)],
    'prd_stock_lock': [('restriction_no', 'batch_no'), ('claim_no',)],
    'prd_sales_quota': [('active_key',)],
    'prd_spec_usage': [('scope_type', 'scope_ref', 'dim_no', 'value_no')],
    'ind_assignment': [('assignment_no',)],
    'chn_order': [('channel_store_key', 'external_order_key')],
    'chn_connection': [('connection_no',)],
    'ord_appointment': [('tenant_no', 'entity_no', 'work_order_no')],
    'ord_split_share': [('share_no',)],
    # 商品归属门店（ADR-031）：同一主体两家店的同码商品是两个 SKU，所以唯一到 SKU；一店一码由应用查重
    'prd_sku_barcode': [('sku_no', 'barcode')],
    'ord_cart_item': [('cart_item_no',)],
    'ord_item': [('sub_order_no', 'line_no')],
    'prd_catalog_item_sku': [('catalog_item_no', 'sku_no')],
    # 商品领域迁移批次 2-g（用户 2026-11-28 确认）：目录按版本一行，保留定时生效；版本号即并发闸门
    'prd_store_catalog': [('tenant_no', 'entity_no', 'catalog_no', 'version_no'), ('tenant_no', 'catalog_version_no')],
    # 门店级的上下架行（原 prd_store_goods）：目录版本号存空串，一店一商品一行
    'prd_catalog_item': [('tenant_no', 'store_no', 'goods_no', 'catalog_version_no')],
    'prd_fulfillment_requirement': [('requirement_no', 'revision_no')],
    'ind_commission_rule': [('rule_no', 'version_no')],
    'ord_appointment_revision': [('tenant_no', 'entity_no', 'preview_no'), ('tenant_no', 'entity_no', 'change_no'),
                                 ('tenant_no', 'entity_no', 'applying_key')],
}
# 去掉的唯一约束：prd_store_catalog 一店一行装不下按版本存的目录（定时生效要并存多版）
DROP_KEYS = {
    'ord_sub_order': ['idx_pickup_code', 'idx_entity_status'],  # V26、V31，保留全局核销码和主体状态时间索引
    'prd_store_catalog': ['uk_prd_catalog_no', 'uk_prd_catalog_scope'],
}
# 指定名字的普通索引（与 .61 上的索引名一致）
# 指定名字的唯一键（订单改造 K3：本地单号去重从 ord_pay_group 搬到门店订单，ER §ord_store_order uk_store_client_no）
NAMED_UNIQUE = {
    'ord_after_sale': [('uk_after_sale_source_request', ('source_system', 'source_request_key'))],
    'ord_sub_order': [('uk_store_client_no', ('tenant_no', 'store_no', 'client_order_no'))],
}
NAMED_INDEX = {
    # 订单改造 D4（2026-12-15，订单调用链与查询方案 §6 I1–I3、I5、I6）：订单页、现金标签的查询
    'ord_sub_order': [('idx_store_channel_time', ('tenant_no', 'store_no', 'order_channel', 'checkout_at', 'id')), ('idx_store_kind_time', ('tenant_no', 'store_no', 'order_channel', 'order_kind', 'checkout_at', 'id')), ('idx_store_channel_paystate', ('tenant_no', 'store_no', 'order_channel', 'pay_state', 'checkout_at', 'id')), ('idx_store_progress', ('tenant_no', 'store_no', 'progress', 'created_at', 'id')), ('idx_store_operation', ('tenant_no', 'store_no', 'operation_no'))],
    'ord_payment': [('idx_payment_store_order', ('tenant_no', 'sub_order_no')), ('idx_payment_store_method_time', ('tenant_no', 'store_no', 'method', 'received_at', 'id'))],
    'prd_goods': [('idx_goods_source', ('source_goods_no', 'store_no'))],
    'ord_order': [('idx_order_replaces', ('tenant_no', 'store_no', 'replaces_order_no'))],
}
ADD_INDEX = {
    'prd_sales_quota': [('store_no', 'sku_no', 'status')],
    'prd_stock_lock': [('batch_no',)],
    'prd_sku_barcode': [('entity_no', 'barcode')],
    'prd_fulfillment_requirement': [('goods_no', 'definition_version')],
    'ind_assignment': [('target_type', 'target_no'), ('entity_no', 'store_no', 'planned_start_at')],
    'ord_visit_attendee': [('check_no',)],
    'ord_appointment_revision': [('tenant_no', 'status', 'next_retry_at')],
}

# ---------- D5、D6、D7 的列规则 ----------
WIDE = re.compile(r'^(created_by|updated_by|confirmed_by|actor_no|operator_no|request_key|client_order_no|channel_order_no'
                  r'|external_[a-z_]+|[a-z_]*_external_[a-z_]+|[a-z_]*_ref|trade_no|pay_trade_no|pay_order_no|out_trade_no'
                  r'|channel_store_key|external_order_key)$')
NULL_MEANS = re.compile(r"COMMENT '[^']*(空表示|未配时|可不填)")
MONEY_COUNT = re.compile(r'^([a-z_]*_minor|[a-z_]*_qty|qty|quantity|[a-z_]*_count|count|[a-z_]*_units|units|persons'
                         r'|party_size|seats|capacity|[a-z_]*_persons)$')
BIN_COLLATE = re.compile(r'^([a-z_]*_no|[a-z_]*_key|[a-z_]*_hash|code|[a-z_]*_code)$')


def status_map():
    text = STATUS.read_text(encoding='utf-8')
    body = text[text.index('## 3 换值表'):text.index('## 4 ')]
    pairs = re.findall(r'^\| `([A-Z_]+)` \| \d+ \| `([A-Z_]+)`', body, re.M)
    return dict(pairs)


def parse(sql):
    head, tables = [], {}
    order = []
    pos = 0
    for m in re.finditer(r'CREATE TABLE `(\w+)` \((.*?)\n\)([^;]*);', sql, re.S):
        if not order:
            head = sql[:m.start()].rstrip('\n').split('\n')
        name, inner, tail = m.group(1), m.group(2), m.group(3)
        items = [l for l in re.split(r',\n(?=\s*(?:`|PRIMARY|UNIQUE|KEY|FULLTEXT|CONSTRAINT|INDEX))', inner.strip('\n'))]
        cols = [i for i in items if i.strip().startswith('`')]
        keys = [i for i in items if not i.strip().startswith('`')]
        tables[name] = {'cols': cols, 'keys': keys, 'tail': tail}
        order.append(name)
        pos = m.end()
    return head, tables, order


def col_name(line):
    return re.match(r'\s*`(\w+)`', line).group(1)


# 状态 / 用途列注释跟上代码（27 号文档 §11.1 第 3 项，2026-12-14；.61 由 37-trade-status-comments.sql 同步）。
# 已是短值，换值表不再改它们；基础 DDL 的旧注释整条换掉。终端收款 / 退款两张表的注释在 retail-ddl/terminal-payment-tables.sql。
COMMENT_OVERRIDES = {
    # 订单领域 R4（2026-12-17，n_trade V5）：按代码实际写入的值
    ('ord_after_sale', 'status'): '状态：APPLIED 已申请、NEGOTIATING 协商中、WAIT_RETURN 等买家寄回、RETURNING 已寄回、WAIT_RECEIPT 待商家收货确认、REFUNDING 退款中、WAIT_OFFLINE_REFUND 待商家线下退款、OFFLINE_REFUNDED 商家已线下退待买家确认、REFUNDED 已退款、REJECTED 已驳回、ARBITRATING 平台介入、CLOSED 已关闭（撤销或超时）',
    ('ord_refund_obligation', 'kind'): '义务类型：CASH 退现金、CARD 原路退刷卡、COLLECT 原路退收款码或付款链接、COUPON 退券、POINTS 退还/扣回积分、STORED_VALUE 退储值、ENTITLEMENT 退卡项权益、STOCK 回补库存',
    ('ord_sub_order', 'fulfillment'): '履约方式：EXPRESS 快递、MERCHANT_DELIVERY 商家自送、STORE_PICKUP 到店自提、NEIGHBOR_PICKUP 邻里自提、DINE_IN 堂食、CHANNEL_DELIVERY 外部平台配送、STORE_VERIFY 到店核销服务',
    # Q5（订单改造 2026-12-15）：受理方式、顾客类型按代码实际写入的值
    ('ord_order', 'admission_kind'): '受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入',
    ('ord_order', 'customer_kind'): '顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客',
    ('ord_sub_order', 'admission_kind'): '受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入',
    ('ord_sub_order', 'customer_kind'): '顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客',
    ('ord_order', 'status'): '合并支付单状态：WAIT_PAY 待付款、POINTS_PENDING 待积分确认、WAIT_OFFLINE_PAY 待线下付款、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）、WAIT_CHANNEL_PAY 外部渠道单（钱由外部平台收，不进支付状态机）；旧行可能是同义的短写 TO_PAY、TO_POINTS、TO_OFF_PAY',
    ('ord_sub_order', 'status'): '门店订单状态：WAIT_PAY 待付款、WAIT_FULFILL 已付款待履约、FULFILLING 履约中、COMPLETED 已完成（门店销售单付清即完成）、CANCELLED 已取消、CLOSED 售后关闭（旧值，暂无写入）、REFUNDED 已全额退款；旧行可能是同义的短写 TO_PAY、TO_FULFILL',
    ('ord_payment', 'purpose'): '用途：PAY 付款、DEPOSIT 订金、DEPOSIT_APPLY 订金抵扣、AR_TRANSFER 转挂账、REFUND 门店终端退款（负数金额；note 记 VOID 撤销 / REFUND 退款 / RETURN 退回异常收款）',
    ('ord_payment', 'refund_no'): 'near-pay 退款单号（purpose=REFUND 的行；与 request_key 相同，超过 32 位时只写 request_key）',
}


def fix_column(table, line, statuses):
    name = col_name(line)
    ln = line
    # D6：乐观锁、时间精度
    if name == 'version':
        ln = re.sub(r'`version` int\b', '`version` bigint', ln)
    if name == 'created_at':
        ln = re.sub(r'`created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP\b',
                    '`created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)', ln)
    if name == 'updated_at':
        ln = re.sub(r'`updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP\b',
                    '`updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)', ln)
    # D5：外部来源号、人员列放宽到 64
    if WIDE.match(name) or (table, name) == ('ord_payment', 'biz_no'):
        ln = re.sub(r'`%s` varchar\((\d+)\)' % name,
                    lambda m: '`%s` varchar(%d)' % (name, max(64, int(m.group(1)))), ln)
    # D6：金额与计数不为空、默认 0。例外：注释写明「空」有含义的（空表示…、未配时…、可不填）保持可空 ——
    # 0 与空含义不同（团购价 0 元 ≠ 未开拼团，可售量 0 ≠ 按规则换算），用户 2026-11-27 确认
    if MONEY_COUNT.match(name) and not NULL_MEANS.search(ln) and re.search(r'`%s` (bigint|int|smallint|tinyint|decimal\([0-9,]+\))( unsigned)? DEFAULT NULL' % name, ln):
        ln = re.sub(r'(`%s` (?:bigint|int|smallint|tinyint|decimal\([0-9,]+\))(?: unsigned)?) DEFAULT NULL' % name,
                    r'\1 NOT NULL DEFAULT 0', ln)
    # D7：编号、键、摘要按二进制比较
    if BIN_COLLATE.match(name) and re.search(r'`%s` (var)?char\(\d+\) (DEFAULT|NOT|NULL)' % name, ln):
        ln = re.sub(r'(`%s` (?:var)?char\(\d+\)) ' % name, r'\1 COLLATE utf8mb4_bin ', ln)
    # D4：状态列注释里的取值换成短值
    if re.search(r'`%s` varchar\(10\)' % name, ln):
        for long, short in statuses.items():
            ln = re.sub(r'\b%s\b' % long, short, ln)
    if (table, name) in COMMENT_OVERRIDES:
        ln = re.sub(r"COMMENT '[^']*'", lambda m: "COMMENT '%s'" % COMMENT_OVERRIDES[(table, name)], ln, count=1)
    return ln


def fix_keys(table, keys, cols):
    out = []
    names = {col_name(c) for c in cols}
    have = set()
    for k in keys:
        dm = re.search(r'KEY `([^`]+)`', k)
        if dm and dm.group(1) in DROP_KEYS.get(table, []):
            continue
        k2 = k
        m = re.match(r'(\s*)KEY `(uk_[^`]+)` \((.*)\)$', k)
        if m:  # D1：以 uk_ 命名的一律是唯一约束
            k2 = '%sUNIQUE KEY `%s` (%s)' % (m.group(1), m.group(2), m.group(3))
        cm = re.search(r'\((.*)\)$', k2)
        if cm and ('UNIQUE' in k2):
            have.add(tuple(re.findall(r'`(\w+)`', cm.group(1))))
        out.append(k2)
    for cols_ in ADD_UNIQUE.get(table, []):
        missing = [c for c in cols_ if c not in names]
        if missing:
            raise SystemExit('%s: unique key columns missing %s' % (table, missing))
        if cols_ in have or (('tenant_no',) + cols_) in have:
            continue
        out.append('  UNIQUE KEY `uk_%s_%s` (%s)' % (table, '_'.join(c[:12] for c in cols_)[:40], ', '.join('`%s`' % c for c in cols_)))
    for iname, cols_ in NAMED_UNIQUE.get(table, []):
        missing = [c for c in cols_ if c not in names]
        if missing:
            raise SystemExit('%s: unique key columns missing %s' % (table, missing))
        out.append('  UNIQUE KEY `%s` (%s)' % (iname, ', '.join('`%s`' % c for c in cols_)))
    for iname, cols_ in NAMED_INDEX.get(table, []):
        missing = [c for c in cols_ if c not in names]
        if missing:
            raise SystemExit('%s: index columns missing %s' % (table, missing))
        out.append('  KEY `%s` (%s)' % (iname, ', '.join('`%s`' % c for c in cols_)))
    for cols_ in ADD_INDEX.get(table, []):
        out.append('  KEY `idx_%s_%s` (%s)' % (table, '_'.join(c[:12] for c in cols_)[:40], ', '.join('`%s`' % c for c in cols_)))
    return out


OLD_SCHEMA = ROOT / 'backend/shop-app/src/test/resources/schema-test.sql'
# 不照搬旧库的默认值：旧库的市场、币种默认是大陆时期的 CN / CNY，当前主场景是台湾（部署配置
# SHOP_DEFAULT_MARKET=TW，正式库订单币种全是 TWD）。代码里的「本市场」读同一个部署配置，不写死。
DEFAULT_OVERRIDES = {'market': "'TW'", 'currency': "'TWD'"}
MANIFEST = ROOT / 'docs/technical/design/schema/db-split-manifest.csv'


def old_defaults():
    """旧库每张表的列默认值：表 -> 列 -> (默认值, 是否 NOT NULL)。

    来源是按旧迁移重放出来的 schema-test.sql（可复现、离线可查）。字段草案生成器没有带默认值，
    而代码大量依赖库里的默认值（插入时不写 tenant_no、status、audit_status……），丢了就是行为变了。
    新表名到旧表名按拆库清单的「清理后表名」和本文件的 TRADE_TO_INDUSTRY 反查。
    """
    import csv
    old = {}
    pat = re.compile(r'CREATE TABLE IF NOT EXISTS (\w+)\s*\((.*?)\n\);', re.S)
    for m in pat.finditer(OLD_SCHEMA.read_text(encoding='utf-8')):
        cols = {}
        for line in m.group(2).split('\n'):
            c = re.match(r'\s*`?(\w+)`?\s+\S+(.*)', line)
            if not c or c.group(1).upper() in ('PRIMARY', 'UNIQUE', 'KEY', 'CONSTRAINT', 'INDEX'):
                continue
            d = re.search(r"DEFAULT\s+('(?:[^']|'')*'|[-\w.()]+)", c.group(2), re.I)
            cols[c.group(1).lower()] = (d.group(1) if d else None, 'NOT NULL' in c.group(2).upper())
        old[m.group(1)] = cols
    sources = {}
    with open(MANIFEST, encoding='utf-8') as f:
        for row in csv.DictReader(f):
            new = (row.get('清理后表名') or '').strip()
            if new and row.get('处置') in ('保留', '改归属', '改名'):
                sources.setdefault(new, []).append(row['表'])
    for old_name, new_name in TRADE_TO_INDUSTRY.items():
        sources.setdefault(new_name, []).append(old_name)
    return {'tables': old, 'sources': sources}


def restore_default(table, line, olddefs, statuses):
    """新列没有默认值、旧库同名列有字面量默认值时补回（不改类型；旧列 NOT NULL 就一并补上）。"""
    name = col_name(line)
    if re.search(r'AUTO_INCREMENT|GENERATED ALWAYS', line, re.I):
        return line
    if re.search(r"\bDEFAULT\s+(?!NULL\b)", line, re.I):
        return line
    found = None
    for src in [table] + olddefs['sources'].get(table, []):
        col = olddefs['tables'].get(src, {}).get(name)
        if col and col[0] is not None and col[0].upper() != 'NULL':
            found = col
            break
    if not found:
        return line
    value, not_null = found
    if re.search(r'CURRENT_TIMESTAMP|NOW\(', value, re.I):
        return line                         # 时间列由公共字段规则管，不在这里补
    value = {'TRUE': '1', 'FALSE': '0'}.get(value.upper(), value)
    q = re.match(r"'([A-Z_]+)'$", value)
    if q and q.group(1) in statuses:       # 默认值是被换成短值的状态，跟着换
        value = "'%s'" % statuses[q.group(1)]
    if name in DEFAULT_OVERRIDES:          # 旧库是大陆时期的默认值，按当前主场景改（用户 2026-11-27）
        value = DEFAULT_OVERRIDES[name]
    body = re.sub(r'\s+DEFAULT\s+NULL\b', '', line, flags=re.I)
    m = re.match(r"(\s*`\w+`\s+\w+(?:\([^)]*\))?(?:\s+unsigned)?)((?:\s+(?:CHARACTER SET|COLLATE)\s+\w+)*)(\s+NOT NULL)?(.*)$",
                 body)
    if not m:
        return line
    head, charset, nn, rest = m.group(1), m.group(2) or '', m.group(3), m.group(4) or ''
    nn = ' NOT NULL' if (nn or not_null) else ''
    return '%s%s%s DEFAULT %s%s' % (head, charset, nn, value, rest)


def ensure_deleted(t):
    if not any(col_name(c) == 'deleted' for c in t['cols']):
        i = next(k for k, c in enumerate(t['cols']) if col_name(c) == 'version')
        t['cols'].insert(i, "  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常、1 已删除'")


AUDIT_COLUMNS = {  # 交易库每张表都带的审计列（用户 2026-12-01：实体统一继承 BaseEntity，缺列的表补齐）
    'tenant_no': "`tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号'",
    'deleted': "`deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 = 正常，1 = 已删除'",
    'version': "`version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号，每次修改加 1'",
}


def ensure_audit(t):
    """tenant_no 接在 id 后；deleted 放在 version 前（没有 version 时放在 created_at 前）；version 接在 deleted 后"""
    def names():
        return [col_name(c) for c in t['cols']]
    if 'tenant_no' not in names():
        t['cols'].insert(names().index('id') + 1, '  ' + AUDIT_COLUMNS['tenant_no'])
    if 'deleted' not in names():
        n = names()
        t['cols'].insert(n.index('version') if 'version' in n else n.index('created_at'), '  ' + AUDIT_COLUMNS['deleted'])
    if 'version' not in names():
        t['cols'].insert(names().index('deleted') + 1, '  ' + AUDIT_COLUMNS['version'])


def render(name, t):
    tail = t['tail']
    if name in TABLE_COMMENT:
        tail = re.sub(r"COMMENT='[^']*'", "COMMENT='%s'" % TABLE_COMMENT[name], tail)
    return 'CREATE TABLE `%s` (\n%s\n)%s;\n' % (name, ',\n'.join(t['cols'] + t['keys']), tail)


def move_booking(trade, torder, ind, iorder):
    """ADR-068 修订三：资源预约与美业预约单移到行业库（见 BOOKING_TO_INDUSTRY 处的说明）。"""
    for old, new in BOOKING_TO_INDUSTRY.items():
        if new in ind:
            raise SystemExit('booking table already in industry: ' + new)
        t = trade.pop(old)
        torder.remove(old)
        if old != new:
            t['keys'] = [k.replace('`uk_' + old + '_', '`uk_' + new + '_').replace('`idx_' + old + '_', '`idx_' + new + '_')
                         for k in t['keys']]
        ind[new] = t
        iorder.append(new)
    renamed = {o: n for o, n in BOOKING_TO_INDUSTRY.items() if o != n}
    for new in renamed.values():  # 注释里互相引用的表名一起改（长名先换，免得 ord_appointment 吃掉 _revision）
        t = ind[new]
        for o in sorted(renamed, key=len, reverse=True):
            t['cols'] = [re.sub(r'\b%s\b' % o, renamed[o], c) for c in t['cols']]
    for name, columns in BOOKING_DROP_COLUMNS.items():
        t = ind[name]
        for column in columns:
            if not any(col_name(c) == column for c in t['cols']):
                raise SystemExit('booking drop column: unknown %s.%s' % (name, column))
        t['cols'] = [c for c in t['cols'] if col_name(c) not in columns]
        t['keys'] = [k for k in t['keys'] if not any('`%s`' % c in k for c in columns)]
    for name, (after, cols) in BOOKING_ADD_COLUMNS.items():
        t = ind[name]
        k = next(k for k, c in enumerate(t['cols']) if col_name(c) == after) + 1
        t['cols'][k:k] = ['  ' + c for c in cols]
    for name, keys in BOOKING_ADD_KEYS.items():
        ind[name]['keys'] += keys
    for (name, old), new in BOOKING_COMMENTS.items():
        t = ind[name]
        hits = [k for k, c in enumerate(t['cols']) if old in c]
        if len(hits) == 1:
            t['cols'][hits[0]] = t['cols'][hits[0]].replace(old, new)
        elif not hits and t['tail'].count(old) == 1:
            t['tail'] = t['tail'].replace(old, new)
        else:
            raise SystemExit('booking comment anchor not found once: %s %s' % (name, old))


def build(base_dir):
    statuses = status_map()
    th, trade, torder = parse((base_dir / '05-n_trade.sql').read_text(encoding='utf-8'))
    ih, ind, iorder = parse((base_dir / '06-n_industry.sql').read_text(encoding='utf-8'))
    # 表的去留
    moved = []
    for old, new in TRADE_TO_INDUSTRY.items():
        ind[new] = trade.pop(old)
        torder.remove(old)
        moved.append(new)
    for old in TRADE_DROP:
        trade.pop(old)
        torder.remove(old)
    iorder += moved
    _, beauty, border = parse(BEAUTY.read_text(encoding='utf-8'))
    for name in border:
        if name in ind:
            raise SystemExit('beauty table already in industry: ' + name)
        ind[name] = beauty[name]
    iorder += border
    # 剔除旧基础稿中的宴会方案，保留独立的出席确认。
    if 'fnb_banquet_plan' in ind:
        ind.pop('fnb_banquet_plan')
        iorder.remove('fnb_banquet_plan')
    # 设备出口：取代的表放在原位置，结构原样保留
    _, device, _ = parse(FOOD_DEVICE.read_text(encoding='utf-8'))
    for old, news in INDUSTRY_REPLACED.items():
        k = iorder.index(old)
        ind.pop(old)
        iorder[k:k + 1] = news
        for n in news:
            ind[n] = device[n]
    for after, news in INDUSTRY_ADDED.items():
        k = iorder.index(after) + 1
        iorder[k:k] = news
        for n in news:
            ind[n] = device[n]
    for name in ['fnb_operation_receipt', 'fnb_return_action', 'fnb_order_exception', 'fnb_order_line_portion', 'fnb_line_gift', 'fnb_print_fact', 'fnb_notice_rule', 'fnb_notice_delivery']:
        if name not in ind:
            iorder.append(name)
            ind[name] = device[name]
    # 其余餐饮表也以定稿结构为准（代码测过的结构，含按 ADR-068 第 4 条补回的防重列与唯一键）
    for n in device:
        if n not in ind:
            raise SystemExit('food table not placed in n_industry: ' + n)
        ind[n] = device[n]
    fixed = border + list(device)
    # 交易库新增的表：定稿结构原样并入
    added, aorder = {}, []
    for source in TRADE_ADDED_SOURCES:
        _, more, morder = parse(source.read_text(encoding='utf-8'))
        added.update(more)
        aorder += morder
    for after, news in TRADE_ADDED.items():
        k = torder.index(after) + 1
        torder[k:k] = news
        for n in news:
            if n in trade:
                raise SystemExit('trade table already exists: ' + n)
            trade[n] = added[n]
    fixed += aorder
    ensure_deleted(ind['ind_assignment'])
    # 改列
    for (name, column), line in REPLACE_COLUMNS.items():
        t = trade.get(name) or ind.get(name)
        k = next((k for k, c in enumerate(t['cols']) if col_name(c) == column), None) if t else None
        if k is None:
            raise SystemExit('replace column: unknown %s.%s' % (name, column))
        t['cols'][k] = '  ' + line + (',' if t['cols'][k].rstrip().endswith(',') else '')
    # 加列
    for name, cols in ADD_COLUMNS.items():
        t = trade.get(name) or ind.get(name)
        if t is None:
            raise SystemExit('add columns: unknown table ' + name)
        have = {col_name(c) for c in t['cols']}
        anchor = next((k for k, c in enumerate(t['cols']) if col_name(c) == 'version'), len(t['cols']))
        for c in cols:
            n = re.match(r'`(\w+)`', c).group(1)
            if n in have:
                raise SystemExit('%s.%s already exists' % (name, n))
            t['cols'].insert(anchor, '  ' + c)
            anchor += 1
    # 列规则与键
    olddefs = old_defaults()
    for tables in (trade, ind):
        for name, t in tables.items():
            if name in fixed:
                continue  # 美业执行表、设备出口表取自实际结构，列与约束原样保留
            t['cols'] = [fix_column(name, c, statuses) for c in t['cols']]
            t['cols'] = [restore_default(name, c, olddefs, statuses) for c in t['cols']]
            t['keys'] = fix_keys(name, t['keys'], t['cols'])
    for t in trade.values():
        ensure_audit(t)
    # V29 保留的三个读字段。序列中的建单意图表与同步触发器随 Flyway 安装。
    trade['ord_sub_order']['cols'].append(
        "  `dine_idem_key` varchar(128) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '后付点菜单的建单幂等键'")
    trade['ord_refund_obligation']['cols'] += [
        "  `entity_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '原门店订单所属主体编号'",
        "  `store_no` varchar(32) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '原门店订单所属门店编号'"]
    for table, key in {
        'ord_sub_order': 'idx_order_store_paid tenant_no store_no admission_kind paid_at',
        'ord_item': 'idx_item_batch_order source_batch_no sub_order_no',
        'ord_refund_obligation': 'idx_refund_store_time tenant_no entity_no store_no created_at',
    }.items():
        name, *columns = key.split()
        trade[table]['keys'].insert(1, '  KEY `%s` (`%s`)' % (name, '`, `'.join(columns)))
    sku_keys = trade['prd_sku']['keys']
    sku_keys[sku_keys.index('  KEY `idx_goods` (`goods_no`)')] = (
        '  KEY `idx_goods` (`goods_no`, `market`, `tenant_no`, `sku_no`, `deleted`, `status`, `price`, `barcode`, `updated_at`)')
    move_booking(trade, torder, ind, iorder)
    header = ('-- 门店交易库 n_trade：建库建表（零售域第二段定稿，ADR-068）。由 scripts/gen-retail-ddl.py 生成，不要手改。\n'
              '-- 基础：ai-shop-slim 字段草案生成的 05-n_trade.sql；改动：方案与表清单 A1–A6、B1–B2、C1，状态短值换值表。\n\n'
              'CREATE DATABASE IF NOT EXISTS `n_trade` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;\n'
              'USE `n_trade`;\n')
    trade_sql = header + '\n' + '\n'.join(render(n, trade[n]) for n in torder)
    # 订单改名 D1a（TDD-订单改名D1a-表与列）：门店订单 ord_store_order、合并支付单 ord_pay_group
    trade_sql = order_store_rename.rename_ddl(trade_sql)
    snapshot = ROOT / 'backend/shop-core/src/main/resources/db/n_trade/V32__snapshot_by_key.sql'
    trade_sql += '\n' + snapshot.read_text(encoding='utf-8')
    header = ('-- 行业库 n_industry：建库建表（零售域第二段定稿，ADR-068）。由 scripts/gen-retail-ddl.py 生成，不要手改。\n'
              '-- 基础：ai-shop-slim 字段草案生成的 06-n_industry.sql；加上从交易库移来的 5 张与美业服务执行的 9 张（B3、A6）；\n'
              '-- 餐饮（TDD-餐饮域迁移新库）：门店设备从平台库搬来，厨显订阅精简，厨房事件取代厨显事件；\n'
              '-- 制作任务、占台、换台记录、订位、订位占桌、时段、容量占用、营业日历按 ADR-068 修订一、二归行业库；\n'
              '-- 资源预约 rsv_* 与美业预约单 bty_appointment*（原交易库 ord_appointment*）按 ADR-068 修订三归行业库。\n\n'
              'CREATE DATABASE IF NOT EXISTS `n_industry` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;\n'
              'USE `n_industry`;\n')
    ind_sql = header + '\n' + '\n'.join(render(n, ind[n]) for n in iorder)
    # 只保留在用段的八个触发器。按当前迁移版本拼装全新库定义。
    beauty_db = ROOT / 'backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty'
    v18 = (beauty_db / 'V18__overdue_scope.sql').read_text(encoding='utf-8')
    v19 = (beauty_db / 'V19__reduce_booking_writes.sql').read_text(encoding='utf-8')
    ind_sql += '\n-- 仅维护未结束的使用段。\nDELIMITER $$\n'
    ind_sql += v18[v18.index('CREATE TRIGGER bty_segment_scope_bi'):v18.index('CREATE TRIGGER bty_booking_segment_ai')]
    ind_sql += v19[v19.index('CREATE TRIGGER bty_booking_segment_ai'):v19.index('DELIMITER ;')]
    ind_sql += v18[v18.index('CREATE TRIGGER bty_resource_segment_ai'):v18.index('DELIMITER ;') + len('DELIMITER ;\n')]
    ind_sql += v19[v19.index('\nDELIMITER $$', v19.index('DELIMITER ;')):]
    # 平台库：基础 DDL 原样，只去掉搬到行业库的门店设备
    platform = (base_dir / '01-n_base.sql').read_text(encoding='utf-8')
    m = re.search(r'CREATE TABLE `%s` \(.*?\n\)[^;]*;\n\n?' % PLATFORM_MOVED, platform, re.S)
    if m is None:
        raise SystemExit('platform: %s not found' % PLATFORM_MOVED)
    lines = platform[:m.start()].split('\n')
    lines.insert(2, '-- 门店设备 %s 已搬到行业库 ind_store_device（TDD-餐饮域迁移新库 §2.8），由 scripts/gen-retail-ddl.py 从基础 DDL 去掉。' % PLATFORM_MOVED)
    platform_sql = '\n'.join(lines) + platform[m.end():]
    # 连锁 D2：总部下发挂连锁，主体改为下发时冻结的总部主体（表为空）
    for a, b in (
            ("  `entity_no` varchar(32) DEFAULT NULL COMMENT '哪个主体（总部）发的',\n  `title` varchar(128)",
             "  `entity_no` varchar(32) DEFAULT NULL COMMENT '下发时的总部主体（冻结，取自 mch_brand.legal_entity_no）',\n"
             "  `brand_no` varchar(32) NOT NULL COMMENT '下发所属连锁（品牌号）',\n  `title` varchar(128)"),
            ("  PRIMARY KEY (`id`)\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='总部下发：",
             "  PRIMARY KEY (`id`),\n  KEY `ix_hq_release_brand` (`brand_no`, `status`)\n"
             ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='总部下发：")):
        if platform_sql.count(a) != 1:
            raise SystemExit('platform: mch_hq_release patch anchor not found once')
        platform_sql = platform_sql.replace(a, b)
    # 连锁 D3：结算指定，接在 mch_hq_release_store 之后
    m = re.search(r'CREATE TABLE `mch_hq_release_store` \(.*?\n\)[^;]*;\n', platform_sql, re.S)
    if m is None:
        raise SystemExit('platform: mch_hq_release_store not found')
    chain = CHAIN_PLATFORM.read_text(encoding='utf-8')
    chain = chain[chain.index('CREATE TABLE'):]
    platform_sql = platform_sql[:m.end()] + '\n' + chain + platform_sql[m.end():]
    # 店长授权单（S-4，n-base-four-domains/15），接在 mch_pos_staff_pin 之后
    m = re.search(r'CREATE TABLE `mch_pos_staff_pin` \(.*?\n\)[^;]*;\n', platform_sql, re.S)
    if m is None:
        raise SystemExit('platform: mch_pos_staff_pin not found')
    grant = MANAGER_GRANT.read_text(encoding='utf-8')
    grant = grant[grant.index('CREATE TABLE'):]
    platform_sql = platform_sql[:m.end()] + '\n' + grant + platform_sql[m.end():]
    platform_sql = merchant_login(platform_sql)
    return platform_sql, trade_sql, ind_sql, len(torder), len(iorder)


# 商家端独立登录 W1：(表, 锚点, 替换) —— 锚点在该表里必须恰好出现一次
MERCHANT_LOGIN_PATCHES = [
    ('mch_account', "  `entity_no` varchar(32) NOT NULL COMMENT '所属经营主体号',\n",
     "  `entity_no` varchar(32) NOT NULL COMMENT '所属经营主体号',\n"
     "  `login_no` varchar(32) DEFAULT NULL COMMENT '商家登录人（mch_login.login_no）：老板指全局登录人，员工指本主体登录人；回填后改 NOT NULL',\n"),
    ('mch_account', "  UNIQUE KEY `uk_mch_account_entity_employee_code` (`entity_no`, `employee_code`),\n",
     "  UNIQUE KEY `uk_mch_account_entity_employee_code` (`entity_no`, `employee_code`),\n"
     "  UNIQUE KEY `uk_mch_account_entity_login` (`entity_no`, `login_no`),\n"
     "  KEY `idx_mch_account_login` (`login_no`),\n"),
    ('mch_entity', "  KEY `idx_owner` (`owner_user_no`),\n",
     "  KEY `idx_owner` (`owner_user_no`),\n  KEY `idx_owner_login` (`owner_login_no`),\n"),
    ('mch_entity', "COMMENT '创建者（真实所有人）的用户号，仅作创建记录；登录身份以 mch_account 为准',\n",
     "COMMENT '创建者（真实所有人）的会员用户号，已冻结：商家端改用 owner_login_no',\n"
     "  `owner_login_no` varchar(32) DEFAULT NULL COMMENT '主体所有人的商家登录人号（mch_login.login_no）',\n"),
    ('mch_pos_staff_pin', "  PRIMARY KEY (`id`)\n",
     "  PRIMARY KEY (`id`),\n  UNIQUE KEY `uk_pos_staff_pin_actor` (`tenant_no`, `entity_no`, `store_no`, `subject_kind`, `actor_no`)\n"),
    ('mch_login_log', "  `event` varchar(24) NOT NULL COMMENT '事件类型：LOGIN 登录 / LOGOUT 退出 / OTP_SEND 发验证码 / SWITCH 切换主体 / TERMINAL_LOGIN 终端登录',\n",
     "  `event` varchar(24) NOT NULL COMMENT '事件类型：LOGIN 登录 / LOGOUT 退出 / OTP_SEND 发验证码 / SWITCH 切换主体 / TERMINAL_LOGIN 终端登录 / PHONE_CHANGE 换手机 / EMAIL_BIND 绑 Email / EMAIL_CHANGE 换 Email / DEREGISTER 注销（帐号设置类事件 reason 记脱敏的旧→新）',\n"),
    ('mch_login_log', "  `user_no` varchar(32) DEFAULT NULL COMMENT 'B 端账号号，登录失败未识别账号时可空',\n",
     "  `user_no` varchar(32) DEFAULT NULL COMMENT '主体号：老板为商家登录人 login_no，员工为 mch_account_no；登录失败未识别时可空',\n"),
    ('mch_session', "  `user_no` varchar(32) DEFAULT NULL COMMENT '会话所属的 B 端账号号',\n",
     "  `user_no` varchar(32) DEFAULT NULL COMMENT '会话主体号：subject_kind=USR 为商家登录人 login_no（老板），MCH 为 mch_account_no（员工）',\n"),
    ('mch_session', "COMMENT '会话主体类型，本表恒为 MCH（商户账号）',\n",
     "COMMENT '会话主体类型：USR 商家全局登录人（老板）/ MCH 商户成员（员工）',\n"),
    ('mch_trusted_device', "  `account_no` varchar(32) DEFAULT NULL COMMENT 'B 端账号',\n",
     "  `login_no` varchar(32) DEFAULT NULL COMMENT '商家登录人（mch_login.login_no）',\n"),
    ('mch_trusted_device', "  PRIMARY KEY (`id`)\n",
     "  PRIMARY KEY (`id`),\n  KEY `idx_trusted_device_login` (`login_no`)\n"),
]


def merchant_login(platform_sql):
    """商家端独立登录 W1：补两张表、各表加 login_no。"""
    for table, a, b in MERCHANT_LOGIN_PATCHES:
        m = re.search(r'CREATE TABLE `%s` \(.*?\n\)[^;]*;\n' % table, platform_sql, re.S)
        if m is None or m.group(0).count(a) != 1:
            raise SystemExit('platform: merchant login anchor not found once in ' + table)
        body = m.group(0).replace(a, b)
        platform_sql = platform_sql[:m.start()] + body + platform_sql[m.end():]
    m = re.search(r'CREATE TABLE `mch_login_log` \(.*?\n\)[^;]*;\n', platform_sql, re.S)
    login = MERCHANT_LOGIN.read_text(encoding='utf-8')
    login = login[login.index('CREATE TABLE'):]
    return platform_sql[:m.end()] + '\n' + login + platform_sql[m.end():]


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    base = Path(sys.argv[1])
    platform_sql, trade_sql, ind_sql, nt, ni = build(base)
    targets = {OUT.parent / 'ddl-target/inputs/01-n_base.sql': platform_sql, OUT / '05-n_trade.sql': trade_sql,
               OUT / '06-n_industry.sql': ind_sql}
    if '--check' in sys.argv:
        stale = [str(p) for p, s in targets.items() if not p.exists() or p.read_text(encoding='utf-8') != s]
        if stale:
            raise SystemExit('stale: ' + ', '.join(stale))
        print('ok: n_trade %d tables, n_industry %d tables' % (nt, ni))
        return
    OUT.mkdir(parents=True, exist_ok=True)
    for p, s in targets.items():
        p.write_text(s, encoding='utf-8')
    print('n_trade %d tables, n_industry %d tables' % (nt, ni))


if __name__ == '__main__':
    main()
