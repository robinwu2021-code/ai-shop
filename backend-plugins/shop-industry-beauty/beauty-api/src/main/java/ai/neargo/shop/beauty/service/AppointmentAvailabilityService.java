package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.dto.AvailabilityQuery;
import ai.neargo.shop.beauty.dto.AvailabilityVO;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.PublicAvailabilityVO;
import ai.neargo.shop.common.ErrorCode;

/** Current authenticated scope is verified for every appointment operation. */
public interface AppointmentAvailabilityService {
    AvailabilityVO queryAvailability(String entityNo, String currentStoreNo, String actorNo, AvailabilityQuery query);
    PublicAvailabilityVO queryPublicAvailability(PublicAvailabilityQuery query);

    /** 顾客改约时查：{@code query.appointmentNo()} 须是本人的、还能改的预约，它自己占的不算。独立部署还没接。 */
    default PublicAvailabilityVO queryMyAvailability(String userNo, PublicAvailabilityQuery query) {
        throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    }
}
