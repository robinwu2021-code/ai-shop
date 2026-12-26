package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryOrderPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import tools.jackson.databind.JsonNode;

import java.util.Map;

/** 送单没回应的桌取消开台：先补查一次，再说清楚（TDD-餐饮关台放台作废与改人数 §3）。 */
class FoodUnsettledClearNativeIT extends FoodPayFlowNativeSupport {
    @MockitoSpyBean IndustryOrderPort retail;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    /** 零售根本没收到：刚送出的先不判，过几分钟再取消就查清了；没送成的菜还在车里也不挡，车一起关掉 */
    @Test
    void anOrderRetailNeverGotLetsTheTableGo() throws Exception {
        var seated = seat();
        String cart = lost(seated, call -> { throw new IllegalStateException("never arrived"); });
        assertThat(listed(seated.check()).path("orderUnsettled").asBoolean()).isTrue();
        refused(seated.check(), "ORDER_UNSETTLED");

        longAgo(cart);
        var cleared = clear(seated.check());
        assertThat(cleared.path("code").asInt()).as(cleared.toString()).isZero();
        assertThat(text("fnb_order_batch", "status", "cart_no", cart)).isEqualTo("FAILED");
        assertThat(text("fnb_check", "status", "check_no", seated.check())).isEqualTo("VOIDED");
        assertThat(text("fnb_check_cart", "status", "cart_no", cart)).isEqualTo("CLOSED");
    }

    /** 零售建成了单、回话丢了：补查找到原来那张单，说的是有菜 */
    @Test
    void anOrderRetailDidGetIsReportedAsOrdered() throws Exception {
        var seated = seat();
        String cart = lost(seated, call -> {
            call.callRealMethod();
            throw new IllegalStateException("answer lost");
        });
        longAgo(cart);
        refused(seated.check(), "ORDERED");
        assertThat(text("fnb_order_batch", "status", "cart_no", cart)).isEqualTo("ACCEPTED");
        assertThat(listed(seated.check()).has("orderUnsettled")).as("落定了就不出现").isFalse();
        assertThat(text("fnb_check", "status", "check_no", seated.check())).isEqualTo("OPEN");
    }

    /** 送一单，零售那边按 {@code answer} 出错；返回那辆车 */
    private String lost(Seated seated, Answer<?> answer) throws Exception {
        doAnswer(answer).when(retail).placeForService(any(), any(), any(), anyBoolean());
        doAnswer(answer).when(retail).placeForStore(any(), any());
        String cart = staffCart(Map.of("checkNo", seated.check()));
        var result = host.request("POST", "/biz/x/food/batch/place",
                quoted(cart, Map.of("buyerNo", seated.buyer().userNo())), staff, host.key());
        assertThat(result.path("code").asInt()).as(result.toString()).isNotZero();
        doCallRealMethod().when(retail).placeForService(any(), any(), any(), anyBoolean());
        doCallRealMethod().when(retail).placeForStore(any(), any());
        assertThat(text("fnb_order_batch", "status", "cart_no", cart)).isEqualTo("UNKNOWN");
        return cart;
    }

    /** 十分钟前送的，也没有人正在查 */
    private void longAgo(String cart) {
        assertThat(sql.update("UPDATE " + ind("fnb_order_batch") + " SET next_recovery_at=NULL,"
                + "created_at=DATE_SUB(created_at, INTERVAL 10 MINUTE) WHERE cart_no=?", cart)).isOne();
    }

    private JsonNode clear(String check) throws Exception {
        return host.request("POST", "/biz/x/food/check/clear", Map.of("checkNo", check, "version",
                Long.parseLong(text("fnb_check", "version", "check_no", check)), "reason", "客人走了", "occupancyNos", sql.queryForList("SELECT occupancy_no FROM "
                        + ind("fnb_table_occupancy") + " WHERE check_no=? AND ended_at IS NULL", String.class, check)),
                staff, host.key());
    }

    private void refused(String check, String reason) throws Exception {
        var result = clear(check);
        assertThat(result.path("code").asInt()).as(result.toString()).isEqualTo(ErrorCode.CONFLICT.code());
        assertThat(result.path("data").path("reason").asString()).as(result.toString()).isEqualTo(reason);
    }

    private JsonNode listed(String check) throws Exception {
        for (var row : host.post("/biz/x/food/check/list", Map.of("page", 1, "size", 100), staff, null).path("records"))
            if (check.equals(row.path("checkNo").asString())) return row;
        throw new AssertionError("列表里没有 " + check);
    }

    private String text(String table, String column, String by, String value) {
        return sql.queryForObject("SELECT " + column + " FROM " + ind(table) + " WHERE " + by + "=?", String.class,
                value);
    }
}
