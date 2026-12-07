package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.trade.order.entity.OrdPaymentResolution;

/**
 * 付款异常（多收、回执不符）的处置纪录。读写都在交易事务里（{@code PaymentResolutionServiceImpl} 用交易事务管理器），
 * 表跟订单走门店交易库：落在主库时，主库为新设计平台库的部署（.81）上订单详情查不到表（B11）。
 */
public interface PaymentResolutionMapper extends TradeTableMapper<OrdPaymentResolution> { }
