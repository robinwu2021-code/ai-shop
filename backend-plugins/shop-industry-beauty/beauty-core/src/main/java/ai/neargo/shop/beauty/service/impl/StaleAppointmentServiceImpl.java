package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.StaleAppointmentVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.StaleAppointmentService;
import ai.neargo.shop.common.PageData;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

public final class StaleAppointmentServiceImpl implements StaleAppointmentService {
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final AppointmentBoardReader board;
    private final StorePrices market;
    private final Clock clock;

    public StaleAppointmentServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            AppointmentBoardReader board, StorePrices market, Clock clock) {
        this.db = db;
        this.access = access;
        this.board = board;
        this.market = market;
        this.clock = clock;
    }

    @Override
    public PageData<StaleAppointmentVO> list(String entity, String store, String actor, int page, int size) {
        access.merchant(entity, store, actor, false);
        var today = StoreDay.of(null, market.timeZone(entity), clock.instant());
        // 预约要到关单才是 COMPLETED，做完没关单的还是 IN_SERVICE；跨零点的要等计划结束
        var found = db.read(() -> db.roots.selectPage(new Page<>(page, size), Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, BeautyTenant.NO)
                .eq(BtyAppointment::getEntityNo, entity)
                .eq(BtyAppointment::getStoreNo, store)
                .in(BtyAppointment::getStatus, BtyAppointment.CONFIRMED, BtyAppointment.ARRIVED,
                        BtyAppointment.IN_SERVICE)
                .lt(BtyAppointment::getStartAt, utc(today.from()))
                .le(BtyAppointment::getEndAt, utc(today.now()))
                .orderByDesc(BtyAppointment::getStartAt, BtyAppointment::getId)));
        var rows = board.summaries(entity, store, found.getRecords(),
                access.can(entity, store, actor, BizPerms.CUSTOMER));
        return new PageData<>(rows.stream().map(row -> new StaleAppointmentVO(kind(row), row)).toList(),
                found.getTotal(), found.getCurrent(), found.getSize());
    }

    private static String kind(AppointmentSummaryVO row) {
        if (BtyAppointment.CONFIRMED.equals(row.status())) return StaleAppointmentVO.NOT_ARRIVED;
        if (row.workOrderNo() == null) return StaleAppointmentVO.NOT_OPENED;
        return BtyWorkOrder.SERVICE_FINISHED.equals(row.workOrderStatus()) ? StaleAppointmentVO.NOT_CLOSED
                : StaleAppointmentVO.NOT_FINISHED;
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
