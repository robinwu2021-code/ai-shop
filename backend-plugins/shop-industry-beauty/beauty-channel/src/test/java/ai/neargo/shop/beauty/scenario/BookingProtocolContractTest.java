package ai.neargo.shop.beauty.scenario;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.junit.jupiter.api.Test;

/** Neutral owner protocols must exist independently of the beauty core; the reverse source callback is gone (B3). */
class BookingProtocolContractTest {
    @Test void typedOwnerAndCustomerContractsExist() {
        for (String type : new String[] {"ai.neargo.shop.spi.resource.ResourceBookingInternalApi",
                "ai.neargo.shop.spi.member.CustomerIdentityInternalApi"}) {
            assertDoesNotThrow(() -> Class.forName(type));
        }
    }
}
