package ai.neargo.shop.scenario;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.trade.dto.CourierOrderVO;
import ai.neargo.shop.trade.dto.OrderVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 配送员的订单视图裁剪（需求 §4.4 的 🟡 那一行）。
 *
 * <p>这条需求此前是全方案唯一没落地的一项：`COURIER` 与店长拿到同一个完整 `OrderVO`，
 * 含四档金额与核销码。**它不构成越权**（核销端点仍要 `biz:verify`），
 * 所以没有任何症状 —— 正是这类「看起来一切正常」的缺口需要测试守着。
 */
class CourierOrderViewTest {

    private static final OrderVO FULL = new OrderVO(
            "SUB-1", "PAY-1", "TO_DELIVER", "MERCHANT_DELIVERY", "M-1", "文三路店",
            List.of(new OrderVO.ItemVO("G-1", "M-1", "SKU-1", "牛奶", null, "1L",
                            580L, 2, 1160L, "GOODS", false),
                    new OrderVO.ItemVO("G-2", "M-1", "SKU-2", "鸡蛋", null, "10 枚",
                            990L, 1, 990L, "GOODS", false)),
            OrderVO.Amount.of(2150L, 300L, 0L, 2450L, "CNY"),
            "8812", "PK-1", "小区自提点", null, 1_700_000_000_000L, null,
            null, "MERCHANT_OWNED", null,
            new OrderVO.Receiver("王先生", "13800001234", "杭州市西湖区文三路 100 号"),
            List.of(), null,
            // 买家昵称（商家侧才有）—— 裁剪逻辑不碰它，但构造要给全
            "邻居小李",
            // 评价 / 售后 / 支付分组：只有 C 端订单详情才填，配送视角用不到
            false, null, 1);

    /** 部分退款之后，要搬的只有没退的 */
    @Test
    void countsOnlyWhatStillHasToBeDelivered() {
        OrderVO full = mock(OrderVO.class);
        when(full.items()).thenReturn(List.of(FULL.items().getFirst().withRefunded(1, 580L), FULL.items().getLast()));
        assertThat(CourierOrderVO.of(full).itemQty()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- 谁该被裁

    @Test
    @DisplayName("配送兼收银或客服均无门店订单授权")
    void onlyIndependentOrderReadExpandsScope() {
        for (var role : Set.of(BizPerms.COURIER, BizPerms.CLERK, BizPerms.CS)) {
            assertThat(BizPerms.can(Set.of(role), BizPerms.ORDER_VIEW)).isFalse();
        }
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.COURIER, BizPerms.CLERK))).isTrue();
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.COURIER, BizPerms.CS))).isTrue();
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.COURIER, BizPerms.MANAGER))).isFalse();
    }

    @Test
    @DisplayName("★ 不含配送员的角色一律不裁；老板与空角色也不裁")
    void doesNotNarrowOthers() {
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.MANAGER))).isFalse();
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.OWNER))).isFalse();
        assertThat(BizPerms.onlyCourierOrderView(Set.of())).isFalse();
        assertThat(BizPerms.onlyCourierOrderView(null)).isFalse();
        // 理货员没有 order:view，压根到不了这一步；到了也不该被当成配送员
        assertThat(BizPerms.onlyCourierOrderView(Set.of(BizPerms.PICKER))).isFalse();
    }

    @Test
    @DisplayName("★★ 角色跟着门店走 —— 在 A 店是纯配送员就裁，在 B 店兼了店长就不裁")
    void followsCurrentStore() {
        BizContext ctx = new BizContext("M-1", Set.of(), Set.of(),
                Set.of("ST-A", "ST-B"), "ST-A", false,
                Map.of("ST-A", Set.of(BizPerms.COURIER),
                        "ST-B", Set.of(BizPerms.COURIER, BizPerms.MANAGER)),
                Map.of("ST-A", BizPerms.of(Set.of(BizPerms.COURIER)),
                        "ST-B", BizPerms.of(Set.of(BizPerms.COURIER, BizPerms.MANAGER))),
                // 由解析器按 mch_role_point 算出（BizIdentityResolverImpl#permsByStore）：A 店只有本人配送任务
                Set.of("ST-A"));

        assertThat(ctx.courierOnlyOrderView()).as("A 店：纯配送员").isTrue();
        assertThat(ctx.withStore("ST-B").courierOnlyOrderView()).as("B 店：兼店长").isFalse();
    }

    // ---------------------------------------------------------------- 裁掉了什么

    @Test
    @DisplayName("★★★ 裁剪档不含金额、不含核销码 —— 换类型而不是藏字段")
    void narrowedViewCarriesNoMoneyAndNoVerifyCode() {
        CourierOrderVO cut = CourierOrderVO.of(FULL);

        /*
         * 断言的是**类型上没有这些字段**，不是「值为 null」。
         * 后者只能防住今天，防不住明天某个人给它补上值。
         */
        List<String> fields = java.util.Arrays.stream(CourierOrderVO.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName).toList();
        assertThat(fields)
                .as("配送员视图里出现了不该有的字段 —— 加字段前先问「他送货需要它吗」")
                .doesNotContain("amount", "verifyCode", "items", "payOrderNo", "trafficSource");

        assertThat(cut.orderNo())
                .as("字段名要与 OrderVO 订单视角一致，否则端上要按返回类型分支取号")
                .isEqualTo("SUB-1");
        assertThat(cut.status()).isEqualTo("TO_DELIVER");
        assertThat(cut.itemQty()).as("件数要合计：他要知道搬几件").isEqualTo(3);

        /*
         * **裁剪不能把他干活要的东西也裁掉**。第一版就只裁不给 ——
         * 结果配送员拿到一个「没有金额、也没有地址」的单号列表，比裁剪之前更没法用。
         */
        assertThat(cut.receiver()).as("配送员必须拿得到收件人").isNotNull();
        assertThat(cut.receiver().address()).isEqualTo("杭州市西湖区文三路 100 号");
        assertThat(cut.receiver().phone())
                .as("自送单给完整号 —— 送到楼下找不到人就得打电话")
                .isEqualTo("13800001234");
    }

    @Test
    @DisplayName("★ 完整档一个字段都没少 —— 裁剪不能改到别人的视图")
    void fullViewIsUntouched() {
        assertThat(FULL.amount().paidMinor()).isEqualTo(2450L);
        assertThat(FULL.verifyCode()).isEqualTo("8812");
    }

    @Test
    @DisplayName("★ 空明细的单件数为 0，不抛异常")
    void toleratesEmptyItems() {
        OrderVO noItems = new OrderVO("SUB-2", null, "PAID", "MERCHANT_DELIVERY", "M-1", null,
                null, null, null, null, null, null, 0L, null, null, null, null, null, List.of(), null,
                null, false, null, 1);
        assertThat(CourierOrderVO.of(noItems).itemQty()).isZero();
    }
}
