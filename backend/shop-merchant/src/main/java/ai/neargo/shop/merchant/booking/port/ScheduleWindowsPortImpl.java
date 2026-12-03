package ai.neargo.shop.merchant.booking.port;

import ai.neargo.shop.merchant.booking.policy.RsvPlatformJoin;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.booking.mapper.BookingMappers.ScheduleRuleMapper;
import ai.neargo.shop.merchant.booking.mapper.BookingReadTables;
import ai.neargo.shop.merchant.booking.policy.ScheduleWindowAssembler;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** One owner SQL snapshot includes related stores before filtering output, so cross-store conflicts cannot hide. */
@Component
public class ScheduleWindowsPortImpl implements ScheduleWindowsPort {
    private final ScheduleRuleMapper rules;
    private final RsvPlatformJoin platform;

    public ScheduleWindowsPortImpl(ScheduleRuleMapper rules, RsvPlatformJoin platform) {
        this.rules = rules;
        this.platform = platform;
    }

    @Override
    public List<Window> getBatch(Query query) {
        Objects.requireNonNull(query, "query");
        return DataScopeContext.executeWithoutScope(() -> BookingReadTables.read(() -> {
            var from = LocalDateTime.ofInstant(query.startAt(), ZoneOffset.UTC);
            var until = LocalDateTime.ofInstant(query.endAt(), ZoneOffset.UTC);
            var rows = platform.windowRules(query.tenantNo(), query.entityNo(), query.storeNo(),
                    rules.selectWindowRuleRows(query.tenantNo(), query.entityNo(), query.resourceNos(),
                            from.toLocalDate().minusDays(2), until.toLocalDate().plusDays(2)), from, until);
            if (rows.size() > 2000) {
                throw new IllegalStateException("too many schedule employment rows");
            }
            return ScheduleWindowAssembler.expand(rows, query);
        }));
    }
}
