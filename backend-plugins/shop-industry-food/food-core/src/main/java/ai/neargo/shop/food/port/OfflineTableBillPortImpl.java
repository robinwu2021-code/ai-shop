package ai.neargo.shop.food.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.spi.trade.OfflineTableBillPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 断网收的整桌现金补传时，按桌号找回这桌的帐并结帐；认不准是哪一桌客人的就回空 */
public class OfflineTableBillPortImpl implements OfflineTableBillPort {
    private static final Logger log = LoggerFactory.getLogger(OfflineTableBillPortImpl.class);

    private final TableMapper tables;
    private final TableOccupancyMapper occupancies;
    private final DiningPostpayCheckout checkout;

    public OfflineTableBillPortImpl(TableMapper tables, TableOccupancyMapper occupancies, DiningPostpayCheckout checkout) {
        this.tables = tables;
        this.occupancies = occupancies;
        this.checkout = checkout;
    }

    @Override
    public Optional<String> storeOrderOf(PaidTable paid) {
        var seated = DataScopeContext.executeWithoutScope(() -> seatedAt(paid));
        // 拼桌分不清是谁付的；收款之后才入座的是下一拨客人
        if (seated.size() != 1 || seated.getFirst().getStartedAt()
                .isAfter(LocalDateTime.ofInstant(paid.orderedAt(), ZoneOffset.UTC))) return Optional.empty();
        String checkNo = seated.getFirst().getCheckNo();
        try {
            return checkout.checkoutPaid(paid.entityNo(), paid.storeNo(), paid.operatorNo(), checkNo,
                    paid.clientOrderNo(), paid.currency(), paid.totalMinor()).map(DiningSettlementVO::storeOrderNo);
        } catch (BizException unmatched) {
            log.warn("离线单 {} 结不了桌 {} 的帐（{}）：{}", paid.clientOrderNo(), paid.tableCode(), checkNo, unmatched.getMessage());
            return Optional.empty();
        }
    }

    private List<FnbTableOccupancy> seatedAt(PaidTable paid) {
        var found = tables.selectList(Wrappers.<FnbTable>lambdaQuery()
                .eq(FnbTable::getEntityNo, paid.entityNo())
                .eq(FnbTable::getStoreNo, paid.storeNo())
                .and(w -> w.eq(FnbTable::getCode, paid.tableCode()).or().eq(FnbTable::getTableNo, paid.tableCode())));
        if (found.size() != 1) return List.of();
        // 先付的占用没有预点单，不归这里结
        return occupancies.activeForTable(paid.entityNo(), found.getFirst().getTableNo()).stream()
                .filter(row -> row.getCheckNo() != null).toList();
    }
}
