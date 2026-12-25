package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PosSales;
import ai.neargo.shop.food.entity.FnbCloseBalance;
import ai.neargo.shop.food.entity.FnbCloseRun;
import ai.neargo.shop.food.mapper.FoodMappers.CloseBalanceMapper;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 日结里的「收银另收」（TDD-餐饮日结收银另收）：这天不是餐饮的单收了多少。没关的日子现问零售，关了的只读关帐时存下的。
 *
 * <p>只给人看：读不到回 null，不挡看报表、也不挡关帐。
 */
public final class PosSalesFacts {
    private static final Logger log = LoggerFactory.getLogger(PosSalesFacts.class);
    /** 餐饮自己的单已经在日结里 */
    private static final Set<String> OWN_ORDERS = Set.of("FOOD");
    private static final String COUNT = "POS_ORDER_COUNT";
    private static final String COLLECTED = "POS_COLLECTED";
    private static final String REFUNDED = "POS_REFUNDED";
    private static final String SOURCE = "TRADE_STORE_MONEY";

    private final CloseBalanceMapper balances;
    private final Supplier<StoreMoneyPort> money;

    public PosSalesFacts(CloseBalanceMapper balances, Supplier<StoreMoneyPort> money) {
        this.balances = balances;
        this.money = money;
    }

    /** 现问零售；{@code from} 含、{@code to} 不含，都是 UTC。不要在事务里调。 */
    public PosSales read(String entity, String store, String currency, LocalDateTime from, LocalDateTime to) {
        try {
            var sum = money.get().summary(new StoreMoneyPort.Query(entity, store, currency,
                    from.toInstant(ZoneOffset.UTC), to.toInstant(ZoneOffset.UTC), OWN_ORDERS));
            return new PosSales(sum.orderCount(), sum.collectedMinor(), sum.refundedMinor());
        } catch (RuntimeException failure) {
            log.warn("[food-day-close] 门店 {} 的收银另收读不到（{} ~ {}）", store, from, to, failure);
            return null;
        }
    }

    /** 与签核同一个事务；关帐那刻读不到的不存 */
    public void save(FnbCloseRun run, String actor, PosSales value) {
        if (value == null) return;
        insert(run, actor, COUNT, null, BigDecimal.valueOf(value.count()));
        insert(run, actor, COLLECTED, value.collectedMinor(), null);
        insert(run, actor, REFUNDED, value.refundedMinor(), null);
    }

    /** 关帐时存下的；没存过为 null */
    public PosSales saved(String entity, String closeNo) {
        var rows = balances.selectList(Wrappers.<FnbCloseBalance>lambdaQuery()
                        .eq(FnbCloseBalance::getEntityNo, entity).eq(FnbCloseBalance::getCloseNo, closeNo)
                        .in(FnbCloseBalance::getMetricCode, List.of(COUNT, COLLECTED, REFUNDED)))
                .stream().collect(Collectors.toMap(FnbCloseBalance::getMetricCode, Function.identity()));
        return rows.isEmpty() ? null : new PosSales(rows.get(COUNT).getCountValue().longValueExact(),
                rows.get(COLLECTED).getAmountMinor(), rows.get(REFUNDED).getAmountMinor());
    }

    private void insert(FnbCloseRun run, String actor, String code, Long amount, BigDecimal count) {
        var row = new FnbCloseBalance();
        row.setEntityNo(run.getEntityNo());
        row.setBalanceNo(BizKey.next("FCBL"));
        row.setCloseNo(run.getCloseNo());
        row.setMetricCode(code);
        row.setAmountMinor(amount);
        row.setCountValue(count);
        row.setSourceRef(SOURCE);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        balances.insert(row);
    }
}
