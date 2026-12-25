package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.spi.trade.TimesCardOrderPort;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 次卡名额先占在会员营销库里；订单事务回滚才放开，其余情形都不动。 */
class TimesCardHoldOutcomeTest {

    private final CouponGrantService issuing = mock(CouponGrantService.class);
    private final TimesCardOrderPort orders = mock(TimesCardOrderPort.class);
    private final TimesCardSaleServiceImpl cards = new TimesCardSaleServiceImpl(mock(EntTemplateMapper.class),
            mock(EntGrantMapper.class), mock(EntInstanceMapper.class), mock(PmtActivityReservationMapper.class),
            issuing, orders, new ObjectMapper());
    private final TransactionTemplate order = new TransactionTemplate(new DataSourceTransactionManager(
            new DriverManagerDataSource("jdbc:h2:mem:times-card-hold;DB_CLOSE_DELAY=-1", "sa", "")));

    @BeforeEach
    void orderWithTwoCardLines() {
        when(orders.find("SO1")).thenReturn(new TimesCardOrderPort.OrderFact("SO1", "U1", "E1", "S1", 1L, 0L, false,
                List.of(new TimesCardOrderPort.CardLine("L1", "SKU1", 1, 0),
                        new TimesCardOrderPort.CardLine("L2", "SKU2", 1, 0))));
    }

    @Test
    @DisplayName("订单回滚：事务结束时逐行放开")
    void rollbackReleasesEveryLine() {
        assertThatThrownBy(() -> order.executeWithoutResult(status -> {
            cards.hold("SO1");
            verify(issuing, never()).releaseSold(anyString(), anyString());
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        verify(issuing).releaseSold("SO1", "L1");
        verify(issuing).releaseSold("SO1", "L2");
    }

    @Test
    @DisplayName("在延后边界里回滚：仍在事务结束时放开，不等边界退出")
    void rollbackInsideDeferredBoundaryReleasesAtCompletion() {
        AfterCommit.withDeferredActions(() -> {
            order.executeWithoutResult(status -> {
                cards.hold("SO1");
                status.setRollbackOnly();
            });
            verify(issuing).releaseSold("SO1", "L1");
            return null;
        });
    }

    @Test
    @DisplayName("订单提交、或没有事务：名额留着")
    void commitOrNoTransactionKeepsTheHold() {
        order.executeWithoutResult(status -> cards.hold("SO1"));
        cards.hold("SO1");
        verify(issuing, never()).releaseSold(anyString(), anyString());
    }

    @Test
    @DisplayName("放开失败：不影响订单的结局，留给恢复任务")
    void releaseFailureStaysInside() {
        doThrow(new IllegalStateException("member db down")).when(issuing).releaseSold(any(), any());
        assertThatCode(() -> order.executeWithoutResult(status -> {
            cards.hold("SO1");
            status.setRollbackOnly();
        })).doesNotThrowAnyException();
        verify(issuing).releaseSold("SO1", "L1");
        verify(issuing, never()).releaseSold("SO1", "L2");
    }
}
