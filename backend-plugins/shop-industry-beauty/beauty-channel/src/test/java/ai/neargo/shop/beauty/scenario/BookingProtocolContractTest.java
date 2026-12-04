package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.junit.jupiter.api.Test;

/** The customer protocol stays neutral; the platform booking owner protocol is gone (B5: booking lives in n_industry). */
class BookingProtocolContractTest {
    @Test void customerContractExistsAndPlatformBookingOwnerIsGone() {
        assertDoesNotThrow(() -> Class.forName("ai.neargo.shop.spi.member.CustomerIdentityInternalApi"));
        for (String retired : new String[] {"ai.neargo.shop.spi.resource.ResourceBookingInternalApi",
                "ai.neargo.shop.spi.resource.ResourceBookingPort", "ai.neargo.shop.spi.schedule.ScheduleWindowsPort"}) {
            assertThatThrownBy(() -> Class.forName(retired)).isInstanceOf(ClassNotFoundException.class);
        }
    }
}
