package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.order.transition.impl.StatusLogOperators;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;
import ai.neargo.shop.trade.support.CounterOperator;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/** 操作纪录里店里的人一律记员工号，不管入口带下来的是商家号还是登录号（验证 D58） */
class StatusLogOperatorsTest {

    private static final String LOGIN = "MLG-1";
    private static final String STAFF = "SF-1";

    @BeforeEach
    void owner() {
        new StatusLogOperators(new CounterOperator(
                (entity, principal, staffSession) -> staffSession ? principal : LOGIN.equals(principal) ? STAFF : null));
        PricingAccessPolicyTest.login(LoginUser.merchantByUser(LOGIN, "店主"));
        BizContext.set(new BizContext("E1", Set.of(), Set.of(), Set.of("S1"), "S1", false, Map.of(),
                Map.of("S1", Set.of())));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        BizContext.clear();
        new StatusLogOperators(null);
    }

    @Test
    void theMerchantNoAndTheLoginNoBothBecomeTheStaffNo() {
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, "E1")).isEqualTo(STAFF);
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, LOGIN)).isEqualTo(STAFF);

        PricingAccessPolicyTest.login(LoginUser.merchant("SF-9", "店员"));
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, "E1")).isEqualTo("SF-9");
    }

    @Test
    void someoneElseNamedOnPurposeIsKept() {
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, "SF-7")).isEqualTo("SF-7");
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, null)).isNull();
        assertThat(recorded(OrdStatusLog.BY_USER, LOGIN)).isEqualTo(LOGIN);
    }

    /** 回调、定时任务里没有登录的人，也没有店铺上下文 */
    @Test
    void withNobodyLoggedInTheNoIsKept() {
        SecurityContextHolder.clearContext();
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, "E1")).isEqualTo("E1");
        BizContext.clear();
        assertThat(recorded(OrdStatusLog.BY_MERCHANT, "E1")).isEqualTo("E1");
    }

    private static String recorded(String type, String no) {
        return StatusLogStore.row("SO1", "WAIT_SHIP", OrderLogAction.VERIFIED.note(), type, no).getOperatorNo();
    }
}
