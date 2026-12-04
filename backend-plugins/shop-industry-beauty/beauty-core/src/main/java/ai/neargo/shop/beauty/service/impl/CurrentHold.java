package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.booking.BeautyBooking;

/**
 * 预约当前生效那一版与它的资源占用（本库 {@code rsv_booking}，TDD-美业预约收口行业库 §2.2）。
 * {@code arrangementHash} 摘要了那一版的预览号、占用号与快照，供开单、接待前后核对「还是同一版」。
 */
public record CurrentHold(BeautyBooking.Scope scope, BeautyBooking.Hold hold, long arrangementRevision,
        String arrangementHash) {
    public BeautyBooking.Target target() {
        return new BeautyBooking.Target(hold.holdNo(), hold.version());
    }
}
