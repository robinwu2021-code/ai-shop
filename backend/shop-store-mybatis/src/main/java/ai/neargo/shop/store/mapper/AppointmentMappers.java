package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdAppointment;
import ai.neargo.shop.store.entity.OrdAppointmentItem;
import ai.neargo.shop.store.entity.OrdAppointmentRevision;
import ai.neargo.shop.store.entity.OrdAppointmentCommand;

/**
 * 预约单：预约、内容、修订、资源命令。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class AppointmentMappers {

    private AppointmentMappers() {
    }

    /** {@code ord_appointment} */
    public interface AppointmentMapper extends TradeTableMapper<OrdAppointment> {
    }

    /** {@code ord_appointment_item} */
    public interface AppointmentItemMapper extends TradeTableMapper<OrdAppointmentItem> {
    }

    /** {@code ord_appointment_revision} */
    public interface AppointmentRevisionMapper extends TradeTableMapper<OrdAppointmentRevision> {
    }

    /** {@code ord_appointment_command} */
    public interface AppointmentCommandMapper extends TradeTableMapper<OrdAppointmentCommand> {
    }
}
