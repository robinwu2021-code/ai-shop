package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.dto.AvailabilityQuery;
import ai.neargo.shop.beauty.dto.AvailabilityVO;
import ai.neargo.shop.beauty.dto.PublicAvailabilityQuery;
import ai.neargo.shop.beauty.dto.PublicAvailabilityVO;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.AppointmentAvailabilityService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Bounded nonbinding candidate search; previews with durable identities are created by the authenticated service. */
public final class AppointmentAvailabilityServiceImpl implements AppointmentAvailabilityService {
    private final AppointmentPersistence db;
    private final AppointmentMatching matching;
    private final AppointmentAccess access;
    private final AppointmentCoordinator coordinator;
    public AppointmentAvailabilityServiceImpl(AppointmentPersistence db, AppointmentMatching matching,
            AppointmentAccess access, AppointmentCoordinator coordinator) {
        this.db = db; this.matching = matching; this.access = access; this.coordinator = coordinator;
    }
    @Override
    public AvailabilityVO queryAvailability(String entity, String store, String actor, AvailabilityQuery q) {
        access.merchant(entity, store, actor, false);
        AppointmentPersistence.require(store.equals(q.storeNo()) && entity.equals(matching.scope(store).entityNo()));
        // 改约：让出它自己的占用，权限与状态同改约试算
        var own = q.appointmentNo() == null ? null
                : coordinator.replacement(db.root(entity, store, q.appointmentNo()));
        return search(q, false, own);
    }
    @Override
    public PublicAvailabilityVO queryPublicAvailability(PublicAvailabilityQuery q) {
        return searchPublic(q, null);
    }
    @Override
    public PublicAvailabilityVO queryMyAvailability(String user, PublicAvailabilityQuery q) {
        access.consumer(user);
        var root = db.root(q.appointmentNo());
        // 归属与能不能改由 replacement 判，与改约试算同一套
        var own = coordinator.replacement(root);
        if (!root.getStoreNo().equals(q.storeNo())) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        return searchPublic(q, own);
    }
    private PublicAvailabilityVO searchPublic(PublicAvailabilityQuery q, BeautyBooking.Target own) {
        var result = search(new AvailabilityQuery(q.storeNo(), q.items(), q.from(), q.to(), q.requestedPersonnelNo(),
                null, q.stepMinutes()), true, own);
        return new PublicAvailabilityVO(result.candidates(), result.expiresAt(), result.complete(),
                result.reason());
    }
    private AvailabilityVO search(AvailabilityQuery q, boolean publicOnly, BeautyBooking.Target own) {
        if (q.from() == null || q.to() == null || !q.to().isAfter(q.from())
                || Duration.between(q.from(), q.to()).compareTo(Duration.ofDays(1)) > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var scope = matching.scope(q.storeNo());
        AppointmentMatching.Search search;
        try {
            search = matching.search(scope, publicOnly, q.items(), q.requestedAssignments(), q.requestedPersonnelNo(),
                    own);
        } catch (BizException changed) {
            if (changed.errorCode() != ErrorCode.CONFLICT) { throw changed; }
            return new AvailabilityVO(List.of(), OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(1), false,
                    BeautyReasons.reasonOf(changed));
        }
        List<AppointmentPreviewVO> result = new ArrayList<>();
        OffsetDateTime at = q.from();
        boolean complete = true;
        int checked = 0;
        int open = 0;
        int outside = 0;
        for (; at.isBefore(q.to()) && checked < 48; at = at.plusMinutes(q.stepMinutes()), checked++) {
            if (!search.open(at)) { continue; }
            open++;
            try {
                var match = search.match(at);
                complete &= match.complete();
                result.add(new AppointmentPreviewVO(null, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(1),
                        match.policyVersionNo(), match.startAt(), match.endAt(), match.snapshot().items(),
                        match.snapshot().assignments(), match.snapshot().priceMinor()));
            } catch (BizException unavailable) {
                if (unavailable.errorCode() == ErrorCode.BEAUTY_SEARCH_INCOMPLETE) { complete = false; }
                else if (unavailable.errorCode() != ErrorCode.CONFLICT) { throw unavailable; }
                else if (BeautyReasons.OUTSIDE_SALE_HOURS.equals(BeautyReasons.reasonOf(unavailable))) { outside++; }
            }
        }
        complete &= !at.isBefore(q.to());
        return new AvailabilityVO(result, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(1), complete,
                complete && open > 0 && outside == open ? BeautyReasons.OUTSIDE_SALE_HOURS : null);
    }
}
