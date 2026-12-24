package ai.neargo.shop.trade.api;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.api.biz.BizOrderController;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController;
import ai.neargo.shop.trade.api.mp.MpTradeController;
import ai.neargo.shop.trade.api.ops.OpsOrderController;
import ai.neargo.shop.trade.policy.CancelReasons;
import ai.neargo.shop.trade.policy.InterventionLabel;
import ai.neargo.shop.trade.service.OrderStatusView;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Arrays;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestBody;

/** 取消原因与人工干预的备注要写进订单流水，那一列 64 宽：各入口在入参就挡住，不等到写库失败（TDD-收银读端补字段与小修 §2.6） */
class CancelReasonLimitTest {

    private static final int LABEL_WIDTH = 64;
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void eachEntranceStopsAReasonTheOrderLogCannotHold() {
        longest(CancelReasons.MAX, BizStoreOrderController.CancelBody::new);
        longest(CancelReasons.MAX, MpTradeController.CancelReq::new);
        longest(CancelReasons.MAX_WITH_PREFIX, OpsOrderController.ProxyCancelReq::new);
        longest(CancelReasons.MAX_WITH_PREFIX, reason -> new BizOrderController.CancelReq("SO1", reason));
    }

    @Test
    void whatTheEntrancesLetThroughFitsTheColumn() {
        assertThat(CancelReasons.MAX).isEqualTo(LABEL_WIDTH);
        assertThat("平台代客取消：".length() + CancelReasons.MAX_WITH_PREFIX).isLessThanOrEqualTo(LABEL_WIDTH);
        assertThat("商家取消：".length() + CancelReasons.MAX_WITH_PREFIX).isLessThanOrEqualTo(LABEL_WIDTH);
    }

    /** 状态机只放行履约中、已完成两个目标，最长的一对状态词拼上最长的备注也要放得下 */
    @Test
    void anInterventionRemarkFitsTogetherWithTheStatusesInFrontOfIt() {
        longest(InterventionLabel.MAX_REMARK, remark -> new OpsOrderController.InterveneReq("COMPLETED", remark));
        assertThat(InterventionLabel.of(OrderStatusView.FULFILLING, OrderStatusView.COMPLETED,
                "因".repeat(InterventionLabel.MAX_REMARK)).label()).hasSize(LABEL_WIDTH);
        assertThat(InterventionLabel.of(OrderStatusView.PAID, OrderStatusView.FULFILLING, " 门店补登 ").label())
                .isEqualTo("人工干预（PAID → FULFILLING）：门店补登");
    }

    /** 上限写在请求体上，接口没标 {@code @Valid} 就不生效 */
    @Test
    void theEntrancesActuallyValidateTheirBody() {
        validated(BizStoreOrderController.class, BizStoreOrderController.CancelBody.class);
        validated(MpTradeController.class, MpTradeController.CancelReq.class);
        validated(OpsOrderController.class, OpsOrderController.ProxyCancelReq.class);
        validated(OpsOrderController.class, OpsOrderController.InterveneReq.class);
        validated(BizOrderController.class, BizOrderController.CancelReq.class);
    }

    private static void longest(int max, Function<String, Object> body) {
        assertThat(VALIDATOR.validate(body.apply("因".repeat(max)))).isEmpty();
        assertThat(VALIDATOR.validate(body.apply("因".repeat(max + 1)))).hasSize(1);
    }

    private static void validated(Class<?> controller, Class<?> body) {
        assertThat(Arrays.stream(controller.getDeclaredMethods()).flatMap(m -> Arrays.stream(m.getParameters()))
                .filter(p -> p.getType() == body && p.isAnnotationPresent(RequestBody.class)))
                .isNotEmpty().allMatch(p -> p.isAnnotationPresent(Valid.class));
    }
}
