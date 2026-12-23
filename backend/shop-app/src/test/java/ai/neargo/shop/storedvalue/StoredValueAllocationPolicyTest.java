package ai.neargo.shop.storedvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.service.StoredValueAllocationPolicy;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import java.util.List;
import org.junit.jupiter.api.Test;

class StoredValueAllocationPolicyTest {

    @Test
    void fifo_and_original_ratio_with_rounding() {
        SvLot first = lot("L1", 1000, 100, 1000, 100), second = lot("L2", 2000, 300, 2000, 300);
        assertThat(StoredValueAllocationPolicy.allocate(List.of(first, second), 550)).extracting(
                Change::principal, Change::bonus).containsExactly(tuple(500L, 50L));
        assertThat(StoredValueAllocationPolicy.allocate(List.of(first, second), 1101)).as("先用完先入账的").extracting(
                c -> c.lot().getLotNo(), Change::principal, Change::bonus)
                .containsExactly(tuple("L1", 1000L, 100L), tuple("L2", 1L, 0L));
        assertThat(StoredValueAllocationPolicy.allocate(List.of(lot("L3", 1000, 100, 1, 9)), 10)).as("本金不够由赠金补")
                .extracting(Change::principal, Change::bonus).containsExactly(tuple(1L, 9L));

        SvLot held = lot("L4", 1000, 100, 1000, 100);
        held.setHeldPrincipalAmount(1000L);
        held.setHeldBonusAmount(100L);
        assertThat(StoredValueAllocationPolicy.allocate(List.of(held, second), 23)).as("冻结的不能再用")
                .extracting(c -> c.lot().getLotNo()).containsExactly("L2");
        assertThatThrownBy(() -> StoredValueAllocationPolicy.allocate(List.of(first, held), 1101))
                .isInstanceOf(BizException.class);
    }

    private static SvLot lot(String no, long originPrincipal, long originBonus, long principal, long bonus) {
        SvLot l = new SvLot();
        l.setLotNo(no);
        l.setOriginPrincipalAmount(originPrincipal);
        l.setOriginBonusAmount(originBonus);
        l.setPrincipalAmount(principal);
        l.setBonusAmount(bonus);
        l.setHeldPrincipalAmount(0L);
        l.setHeldBonusAmount(0L);
        return l;
    }
}
