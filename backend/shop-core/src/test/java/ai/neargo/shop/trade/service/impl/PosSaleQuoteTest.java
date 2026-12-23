package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** 券的份额由会员营销给，实付由零售摊：两边各自补余数，记到报价行上仍要对得上（TDD-试算与报价统一 §6.4）。 */
class PosSaleQuoteTest {

    @Test
    @DisplayName("★★★ 券加人工优惠的随机车：没有一行的人工优惠是负的，券合计一分不差；没有人工优惠时券原样记下")
    void couponAndManualNeverGoNegative() {
        var random = new Random(20261223);
        for (int n = 0; n < 400; n++) {
            long step = n % 2 == 0 ? 1 : 100;
            long[] amounts = random.longs(3 + random.nextInt(10), 1, 60).map(a -> a * step).toArray();
            long goods = LongStream.of(amounts).sum();
            long coupon = (1 + random.nextInt(5)) * step;
            if (coupon >= goods) continue;
            long manual = Math.min(goods - coupon, random.nextInt(4) * step);
            long[] due = LineShares.allocate(goods - coupon, amounts, step);
            var given = new ArrayList<Long>();
            for (int i = 0; i < amounts.length; i++) given.add(amounts[i] - due[i]);
            var saved = record(amounts, LineShares.allocate(goods - coupon - manual, amounts, step), given, step);

            assertThat(saved).allMatch(l -> l.coupon() >= 0 && l.manual() >= 0
                    && l.goods() == l.coupon() + l.manual() + l.paid());
            assertThat(saved.stream().mapToLong(PosActivitySaleMapper.QuoteLine::coupon).sum()).isEqualTo(coupon);
            assertThat(saved.stream().mapToLong(PosActivitySaleMapper.QuoteLine::manual).sum()).isEqualTo(manual);
            if (manual == 0) assertThat(saved).extracting(PosActivitySaleMapper.QuoteLine::coupon).isEqualTo(given);
        }
    }

    /**
     * 6、6、2 元三行，券 3 元、人工优惠 1 元：剩 11 元摊成 5、5、1，剩 10 元却摊成 4、4、2 ——
     * 券给第三行 1 元，而第三行一共没减。照原样记，第三行的人工优惠就是负 1 元。
     */
    @ParameterizedTest
    @ValueSource(longs = {1, 100})
    @DisplayName("★★★ 总额少一元、某一行反而多摊一元：券多出来的那一元挪给有余地的行")
    void theCouponStepThatDoesNotFitMovesToAnotherLine(long step) {
        long[] amounts = {6 * step, 6 * step, 2 * step};
        long[] due = LineShares.allocate(11 * step, amounts, step);
        long[] paid = LineShares.allocate(10 * step, amounts, step);
        assertThat(due).containsExactly(5 * step, 5 * step, step);
        assertThat(paid).containsExactly(4 * step, 4 * step, 2 * step);
        var saved = record(amounts, paid, List.of(step, step, step), step);
        assertThat(saved).extracting(PosActivitySaleMapper.QuoteLine::coupon).containsExactly(2 * step, step, 0L);
        assertThat(saved).extracting(PosActivitySaleMapper.QuoteLine::manual).containsExactly(0L, step, 0L);
        assertThat(saved).extracting(PosActivitySaleMapper.QuoteLine::paid).containsExactly(4 * step, 4 * step, 2 * step);
    }

    private static List<PosActivitySaleMapper.QuoteLine> record(long[] amounts, long[] paid, List<Long> coupon, long step) {
        var facts = mock(PosActivitySaleMapper.class);
        when(facts.recordFacts(any(), any(), any())).thenReturn(1);
        when(facts.linkLine(any(), any(), anyLong(), any())).thenReturn(1);
        when(facts.linkQuote(any(), any(), any(), any())).thenReturn(1);
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo("SO-1");
        var lines = new ArrayList<OrdItem>();
        for (int i = 0; i < amounts.length; i++) {
            var item = new OrdItem();
            item.setId((long) i);
            item.setQty(1);
            item.setPrice(amounts[i]);
            item.setAmount(amounts[i]);
            item.setPaidShareMinor(paid[i]);
            lines.add(item);
        }
        PosSaleQuote.record(facts, order, null, 1, lines, List.of(new Occupied(Kind.COUPON, "CP-1", "CP-1", null,
                LongStream.of(amounts).boxed().toList(), coupon)), new Quoted("PQ-1", "CP-1"), step);
        var saved = ArgumentCaptor.forClass(PosActivitySaleMapper.QuoteLine.class);
        verify(facts, times(amounts.length)).insertQuoteLine(saved.capture());
        return saved.getAllValues();
    }
}
