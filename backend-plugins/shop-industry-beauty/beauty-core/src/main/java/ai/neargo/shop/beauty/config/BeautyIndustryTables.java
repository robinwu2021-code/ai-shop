package ai.neargo.shop.beauty.config;

import java.util.Set;

/**
 * 美业在行业库的表（ADR-068、方案 A6；TDD-美业域迁移新库 §2.3）。行业句柄下的 Mapper 只能碰这些表。
 *
 * <p>A6 的三组合并（B-2 门店策略、B-3 工单上下文、B-4 服务参与）已完成：共用表按行业码、配置类型或对象类型只碰美业的行。
 */
public final class BeautyIndustryTables {
    private BeautyIndustryTables() {}

    public static final Set<String> NAMES =
            Set.of(
                    // 美业执行：A6 留在行业库
                    "bty_work_order",
                    "bty_service_task",
                    "bty_service_step",
                    // 做过的服务退款或补做（TDD-美业售后与按量退，V5）
                    "bty_service_aftersale",
                    "bty_trade_binding",
                    "bty_service_submission",
                    "bty_reception_operation",
                    // A6 原拟并入，读代码后保留独立表（用户 2026-11-28 定，TDD §8-Q1）
                    "bty_guest_claim_receipt",
                    "bty_arrival_challenge",
                    // 顾客的过敏提醒（TDD-美业过敏提醒，V13）
                    "bty_customer_allergy",
                    // 服务单码（TDD-美业顾客自助付款与加项确认，V14）
                    "bty_work_order_pass",
                    // 待确认的加项（同上，V15）
                    "bty_item_proposal",
                    "bty_source_allocation_guard",
                    // 行业共用表：门店策略头与修订（B-2 已并）
                    "ind_store_policy",
                    "ind_config_revision",
                    // 行业共用表：服务参与（B-4 已并，对象类型 TASK）
                    "ind_assignment",
                    // 行业共用表：散客登记（TDD-散客登记迁行业库，目前只有美业写）
                    "ind_guest_registration",
                    // 预约单、明细、修订（TDD-美业预约收口行业库 §2.5 B3，原交易库 ord_appointment*）
                    "bty_appointment",
                    "bty_appointment_item",
                    "bty_appointment_revision",
                    // 资源预约引擎（TDD-美业预约收口行业库 §2.5 B2，Mapper 在 booking.mapper.BookingMappers）
                    "rsv_resource",
                    "rsv_resource_bucket",
                    "rsv_booking",
                    "rsv_booking_unit",
                    "rsv_booking_segment",
                    "rsv_schedule_rule",
                    "rsv_personnel_skill");
}
