package ai.neargo.shop.fulfillment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.store.entity.CmtArrivalBatch;
import ai.neargo.shop.store.mapper.CommunityMappers.ArrivalBatchMapper;
import ai.neargo.shop.fulfillment.service.impl.DispatchServiceImpl;
import ai.neargo.shop.spi.trade.FulfillmentStatsPort;
import ai.neargo.shop.spi.user.PickupDirectoryPort;
import java.time.Instant;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 自动建的到货批次，计划到货时间是业务时区的到货日 08:00，不随部署机器的时区变 */
class ArrivalBatchPlanTimeTest {

    @Test
    void planIsEightInTheMorningOfTheBusinessDay() {
        var batches = mock(ArrivalBatchMapper.class);
        when(batches.selectList(any())).thenReturn(List.of());
        var pickup = new PickupDirectoryPort.PickupRow("P1", "自提点", "C1", "社区", "STORE", "ENABLED");
        var directory = mock(PickupDirectoryPort.class);
        when(directory.list(any())).thenReturn(List.of(pickup));
        var stats = mock(FulfillmentStatsPort.class);
        when(stats.pickupDays()).thenReturn(List.of(new FulfillmentStatsPort.PickupDay("P1", "2026-12-26", 1, 1)));

        var zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        try {
            new DispatchServiceImpl(batches, null, directory, stats, null, null).batches(null, null, null, null);
        } finally {
            TimeZone.setDefault(zone);
        }

        var row = ArgumentCaptor.forClass(CmtArrivalBatch.class);
        verify(batches).insert(row.capture());
        assertThat(Instant.ofEpochMilli(row.getValue().getPlanArriveAt())).isEqualTo("2026-12-26T00:00:00Z");
    }
}
