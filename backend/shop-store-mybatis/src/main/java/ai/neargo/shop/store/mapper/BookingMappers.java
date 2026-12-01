package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.RsvResource;
import ai.neargo.shop.store.entity.RsvScheduleRule;
import ai.neargo.shop.store.entity.RsvPersonnelSkill;
import ai.neargo.shop.store.entity.RsvResourceBucket;
import ai.neargo.shop.store.entity.RsvBooking;
import ai.neargo.shop.store.entity.RsvBookingUnit;
import ai.neargo.shop.store.entity.RsvBookingSegment;

/**
 * 预约资源：资源、班表、服务资格、时段容量、占用与单元、分段。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class BookingMappers {

    private BookingMappers() {
    }

    /** {@code rsv_resource} */
    public interface ResourceMapper extends TradeTableMapper<RsvResource> {
    }

    /** {@code rsv_schedule_rule} */
    public interface ScheduleRuleMapper extends TradeTableMapper<RsvScheduleRule> {
    }

    /** {@code rsv_personnel_skill} */
    public interface PersonnelSkillMapper extends TradeTableMapper<RsvPersonnelSkill> {
    }

    /** {@code rsv_resource_bucket} */
    public interface ResourceBucketMapper extends TradeTableMapper<RsvResourceBucket> {
    }

    /** {@code rsv_booking} */
    public interface BookingMapper extends TradeTableMapper<RsvBooking> {
    }

    /** {@code rsv_booking_unit} */
    public interface BookingUnitMapper extends TradeTableMapper<RsvBookingUnit> {
    }

    /** {@code rsv_booking_segment} */
    public interface BookingSegmentMapper extends TradeTableMapper<RsvBookingSegment> {
    }
}
