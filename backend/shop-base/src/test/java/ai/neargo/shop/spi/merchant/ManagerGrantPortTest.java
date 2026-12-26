package ai.neargo.shop.spi.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** 几处现在的回法：零售退刷卡、退储值两种情况都回缺权限；餐饮核销不了回 PRICING_OWNER_UNSUPPORTED，赠菜没带单回 BAD_REQUEST。 */
class ManagerGrantPortTest {
    private static final Supplier<BizException> DENIED = () -> BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, "退款");
    private static final Supplier<BizException> UNSUPPORTED =
            () -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    private static final Supplier<BizException> BAD = () -> BizException.of(ErrorCode.BAD_REQUEST);

    private final ManagerGrantPort port = new ManagerGrantPort() {
        @Override
        public Approval consume(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
                String usedBy) {
            throw new AssertionError("只看有没有，不核销");
        }

        @Override
        public Approval consumeFor(String merchantNo, String storeNo, String grantNo, String perm,
                String requesterNo, String usedBy, String orderNo, long amountMinor) {
            throw new AssertionError("只看有没有，不核销");
        }
    };

    @Test
    void aGrantAndAPortAreEnough() {
        assertThat(ManagerGrantPort.require(port, "MGA1", DENIED, DENIED)).isSameAs(port);
    }

    @Test
    void retailRefundsAnswerForbiddenEitherWay() {
        for (String none : new String[]{null, "", " "}) refused(port, none, DENIED, DENIED, ErrorCode.BIZ_ROLE_FORBIDDEN);
        refused(null, "MGA1", DENIED, DENIED, ErrorCode.BIZ_ROLE_FORBIDDEN);
    }

    @Test
    void foodTellsAMissingPortFromAMissingGrant() {
        refused(null, "MGA1", UNSUPPORTED, BAD, ErrorCode.PRICING_OWNER_UNSUPPORTED);
        refused(null, null, UNSUPPORTED, BAD, ErrorCode.PRICING_OWNER_UNSUPPORTED);
        refused(port, null, UNSUPPORTED, BAD, ErrorCode.BAD_REQUEST);
    }

    private static void refused(ManagerGrantPort port, String grantNo, Supplier<BizException> unavailable,
            Supplier<BizException> missing, ErrorCode code) {
        assertThatThrownBy(() -> ManagerGrantPort.require(port, grantNo, unavailable, missing))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
