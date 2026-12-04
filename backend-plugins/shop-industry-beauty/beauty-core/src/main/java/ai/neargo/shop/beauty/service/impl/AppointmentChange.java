package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;

/**
 * 一次预约变更的结果，读自那一版修订（TDD-美业预约收口行业库 §2.3：回执就是业务行本身）。
 * {@code operationNo} 是修订的变更号；状态只有 {@code SUCCEEDED}（生效或已被新版取代）与 {@code REJECTED}（资源拒绝），
 * 没有在途：变更与资源占用在同一个本地事务里提交。
 */
public record AppointmentChange(String tenantNo, String entityNo, String storeNo, String operationNo,
        String appointmentNo, String previewNo, String action, String state, String rejectCode, String holdNo,
        long arrangementRevision, String actorNo, String actorRealm, String actorKind) {
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String REJECTED = "REJECTED";

    static AppointmentChange of(BtyAppointmentArrangement revision) {
        String state = switch (revision.getStatus()) {
            case BtyAppointmentArrangement.CONFIRMED, BtyAppointmentArrangement.SUPERSEDED -> SUCCEEDED;
            case BtyAppointmentArrangement.REJECTED -> REJECTED;
            default -> throw new IllegalStateException("appointment change " + revision.getChangeNo()
                    + " is not settled: " + revision.getStatus());
        };
        return new AppointmentChange(revision.getTenantNo(), revision.getEntityNo(), revision.getStoreNo(),
                revision.getChangeNo(), revision.getAppointmentNo(), revision.getPreviewNo(), revision.getAction(),
                state, revision.getRejectCode(), revision.getHoldNo(),
                revision.getArrangementRevision() == null ? 0 : revision.getArrangementRevision(),
                revision.getActorNo(), revision.getActorRealm(), revision.getActorKind());
    }

    public boolean succeeded() {
        return SUCCEEDED.equals(state);
    }
}
