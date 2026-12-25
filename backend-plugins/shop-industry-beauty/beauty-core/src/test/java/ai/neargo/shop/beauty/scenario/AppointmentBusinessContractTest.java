package ai.neargo.shop.beauty.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import ai.neargo.shop.auth.BizPerms;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AppointmentBusinessContractTest {
    @Test
    void onlyOwnerAndManagerHoldBookingPermissionsByDefault() {
        assertEquals("查看预约", BizPerms.LABELS.get("biz:booking:view"));
        assertEquals("创建、调整及取消预约", BizPerms.LABELS.get("biz:booking:manage"));
        // 预置岗位里只有店长带预约两项（TDD-店长预约权限）。属主保留全权，其余员工按门店显式授权。
        for (String code : Set.of(BizPerms.BOOKING_VIEW, BizPerms.BOOKING_MANAGE)) {
            assertTrue(BizPerms.can(Set.of(BizPerms.OWNER), code));
            assertTrue(BizPerms.can(Set.of(BizPerms.MANAGER), code));
            for (String role : Set.of(BizPerms.CLERK, BizPerms.CS,
                    BizPerms.PICKER, BizPerms.COURIER, BizPerms.ORDER_TAKER, BizPerms.TECHNICIAN)) {
                assertFalse(BizPerms.can(Set.of(role), code), role + " / " + code);
            }
        }
    }
    @Test
    void nativeServiceAndOwnerNeutralBoundariesExist() throws Exception {
        for (String name : Set.of("AppointmentService", "AppointmentAvailabilityService",
                "ServiceOperationQueryService")) {
            assertNotNull(Class.forName("ai.neargo.shop.beauty.service." + name));
        }
        assertNotNull(Class.forName("ai.neargo.shop.beauty.booking.BeautyBooking"));
    }
}
