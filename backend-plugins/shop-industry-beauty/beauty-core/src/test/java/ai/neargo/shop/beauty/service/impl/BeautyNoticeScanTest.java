package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers.SegmentMapper.OverdueSpanRow;
import ai.neargo.shop.beauty.booking.mapper.HeldSpanRow;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 三个定时扫描的窗口（TDD-美业通知提醒与单据打印 AC3、AC6、AC10）。 */
class BeautyNoticeScanTest {
    private static final LocalDateTime NOW = LocalDateTime.parse("2026-12-24T07:00:00");

    private final BeautyMappers.AppointmentMapper roots = mock(BeautyMappers.AppointmentMapper.class);
    private final BookingMappers.SegmentMapper segments = mock(BookingMappers.SegmentMapper.class);
    private final OverrunReader overruns = mock(OverrunReader.class);
    private final TradeExceptionServiceImpl exceptions = mock(TradeExceptionServiceImpl.class);
    private final BeautyNotices notices = mock(BeautyNotices.class);
    private final BeautyNoticeScan scan = new BeautyNoticeScan(new AppointmentPersistence(roots,
            mock(BeautyMappers.AppointmentArrangementMapper.class), mock(BeautyMappers.AppointmentItemMapper.class),
            mock(BeautyBooking.class), new ObjectMapper(), null, mock(PlatformTransactionManager.class)), segments,
            overruns, exceptions, notices, Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));

    private static OverdueSpanRow span(String person, LocalDateTime expectedEndAt) {
        return new OverdueSpanRow("E", "S", "BTAP1", "I1", "G1", person, expectedEndAt);
    }

    private static HeldSpanRow held(String appointment, LocalDateTime startAt) {
        return new HeldSpanRow(appointment, null, BtyAppointment.CONFIRMED, startAt, startAt.plusHours(1), "RES", "P1",
                startAt, startAt.plusHours(1), "SKU", 1);
    }

    @Test
    void remindsBookingsStartingInTwentyTwoToTwentyFourHoursThatWereSettledEarlier() {
        var due = new BtyAppointment();
        when(roots.selectStarting(eq(NOW.plusHours(22)), eq(NOW.plusHours(24)), eq(NOW.minusHours(2)), anyInt()))
                .thenReturn(List.of(due));
        assertThat(scan.appointments()).isEqualTo(1);
        verify(notices).appointmentDue(due);
    }

    @Test
    void technicianIsToldWithinTenMinutesAndTheNextCustomerOnceHisTimeComes() {
        when(segments.selectOverdueSpans(any(), eq(NOW.minusHours(12)), eq(NOW), anyInt()))
                .thenReturn(List.of(span("P1", NOW.minusMinutes(1)), span("P2", NOW.minusMinutes(40))));
        when(overruns.overlapped("E", "S", NOW.toInstant(ZoneOffset.UTC))).thenReturn(List.of(
                held("NEXT", NOW.minusMinutes(1)), held("LATER", NOW.plusMinutes(5)),
                held("OLD", NOW.minusMinutes(31))));
        assertThat(scan.overdue()).isEqualTo(2);
        verify(notices).overdue(any(), eq("I1"), eq("G1"), eq("P1"), eq(NOW.minusMinutes(1)));
        verify(notices, never()).overdue(any(), any(), any(), eq("P2"), any());
        verify(notices).overlapped("E", "S", "NEXT");
        verify(notices, never()).overlapped("E", "S", "LATER");
        verify(notices, never()).overlapped("E", "S", "OLD");
    }

    @Test
    void oneStoreFailingDoesNotStopTheRound() {
        when(segments.selectOverdueSpans(any(), any(), any(), anyInt())).thenReturn(List.of(span("P1", NOW)));
        when(overruns.overlapped(any(), any(), any(Instant.class))).thenThrow(new IllegalStateException("db"));
        assertThat(scan.overdue()).isEqualTo(1);
        verify(notices).overdue(any(), any(), any(), any(), any());
    }

    @Test
    void exceptionsJustCheckedAreLeftForTheNextRound() {
        var row = new BtyServiceSubmission();
        when(exceptions.unhandled(NOW.minusMinutes(1)))
                .thenReturn(List.of(new TradeExceptionServiceImpl.Unhandled(row, true)));
        assertThat(scan.tradeExceptions()).isEqualTo(1);
        verify(notices).tradeException(row, true);
    }
}
