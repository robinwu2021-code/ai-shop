package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.store.entity.OrdPayment;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.entity.OrdTerminalRefund;
import ai.neargo.shop.store.entity.OrdSplitPlan;
import ai.neargo.shop.store.entity.OrdPaymentRedemptionItem;
import ai.neargo.shop.store.entity.OrdSplitShare;

/**
 * 收款与分摊：收款记录、外部凭证核销明细、分摊方案与份额、指定终端收款与退款尝试。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link TradeTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class PaymentMappers {

    private PaymentMappers() {
    }

    /** {@code ord_payment} */
    public interface PaymentMapper extends TradeTableMapper<OrdPayment> {
    }

    /** {@code ord_terminal_payment} */
    public interface TerminalPaymentMapper extends TradeTableMapper<OrdTerminalPayment> {
    }

    /** {@code ord_terminal_refund} */
    public interface TerminalRefundMapper extends TradeTableMapper<OrdTerminalRefund> {
    }

    /** {@code ord_split_plan} */
    public interface SplitPlanMapper extends TradeTableMapper<OrdSplitPlan> {
    }

    /** {@code ord_payment_redemption_item} */
    public interface PaymentRedemptionItemMapper extends TradeTableMapper<OrdPaymentRedemptionItem> {
    }

    /** {@code ord_split_share} */
    public interface SplitShareMapper extends TradeTableMapper<OrdSplitShare> {
    }
}
