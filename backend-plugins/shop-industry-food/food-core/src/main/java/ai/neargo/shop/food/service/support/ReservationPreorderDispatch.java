package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningQuoteReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.dto.ReservationPreorderContracts.ConvertReq;
import ai.neargo.shop.food.entity.FnbReservation;
import ai.neargo.shop.food.entity.FnbReservationPreorder;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationPreorderMapper;
import ai.neargo.shop.food.service.DiningPricingService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.ReservationPreorderService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * 预约的客人到店开台后，把预点的菜自动送厨房（TDD-餐饮预约单自动送厨）。
 *
 * <p>走的就是店员手动的那几步：放进这桌的车 → 报价 → 转单。转单用预点编号当请求键，重跑、两台机器同时跑、
 * 店员同时手动送，都只有一批。送不成的隔一会儿再试，试过 {@value #REMIND_AFTER} 次还不行就提醒店员。
 */
public class ReservationPreorderDispatch {
    private static final Logger LOG = LoggerFactory.getLogger(ReservationPreorderDispatch.class);
    static final int REMIND_AFTER = 3;
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration PAUSE = Duration.ofSeconds(30);
    private static final Duration LONGEST_PAUSE = Duration.ofMinutes(5);

    private final ReservationPreorderMapper rows;
    private final ReservationMapper reservations;
    private final FoodBusinessOperationsMapper batches;
    private final ReservationPreorderService preorders;
    private final DiningPricingService pricing;
    private final OrderExceptionRecords exceptions;
    private final ObjectMapper json;
    private final Clock clock;

    public ReservationPreorderDispatch(ReservationPreorderMapper rows, ReservationMapper reservations,
            FoodBusinessOperationsMapper batches, ReservationPreorderService preorders, DiningPricingService pricing,
            OrderExceptionRecords exceptions, ObjectMapper json, Clock clock) {
        this.rows = rows;
        this.reservations = reservations;
        this.batches = batches;
        this.preorders = preorders;
        this.pricing = pricing;
        this.exceptions = exceptions;
        this.json = json;
        this.clock = clock;
    }

    /** 到店开台、还没送的都送一遍。{@code pending} 是这一轮没送成的。 */
    public Report runDue(int limit) {
        int sent = 0;
        int failed = 0;
        for (var row : scoped(() -> rows.due(now(), limit))) {
            var attempt = claim(row);
            if (attempt == null) continue;
            try {
                scoped(() -> {
                    send(attempt);
                    return null;
                });
                sent++;
            } catch (RuntimeException refused) {
                failed(attempt, refused);
                failed++;
            }
        }
        return new Report(sent, failed);
    }

    /** 店员点「重试」：当场再送一次，送不成把原因抛给店员。 */
    public void retry(String entity, String store, String number) {
        if (settled(entity, store, number)) return;
        var row = scoped(() -> rows.seated(entity, store, number));
        var attempt = row == null ? null : claim(row);
        if (attempt == null) throw conflict();
        try {
            scoped(() -> {
                send(attempt);
                return null;
            });
        } catch (RuntimeException refused) {
            failed(attempt, refused);
            throw refused;
        }
    }

    /** 店员点「结束」：不再自动送。菜可能已经下单的不能结束。 */
    public void abandon(String entity, String store, String actor, String number) {
        if (settled(entity, store, number)) return;
        var row = find(entity, store, number);
        // 正在转单、还不知道有没有批次的，结束了可能还是会送进厨房
        if ("CONVERTING".equals(row.getStatus()) && row.getBatchNo() == null || live(row)) throw conflict();
        if (scoped(() -> rows.update(null, same(row)
                .set(FnbReservationPreorder::getStatus, "EXPIRED")
                .set(FnbReservationPreorder::getActiveReservationNo, null)
                .set(FnbReservationPreorder::getVersion, row.getVersion() + 1)
                .set(FnbReservationPreorder::getUpdatedBy, actor))) != 1) throw conflict();
    }

    /** 已送成、已取消或店员已结束，不用再管。 */
    public boolean settled(String entity, String store, String number) {
        return Set.of("CONVERTED", "CANCELLED", "EXPIRED").contains(find(entity, store, number).getStatus());
    }

    private void send(FnbReservationPreorder row) {
        String entity = row.getEntityNo();
        String store = row.getStoreNo();
        String booked = row.getReservationNo();
        String number = row.getPreorderNo();
        String key = "RSVP_AUTO_" + number + "_" + row.getSendAttempts();
        final String actor;
        final ConvertReq request;
        if ("CONVERTING".equals(row.getStatus())) {
            // 上次转到一半：照原来那一份接着做，不重新报价
            actor = row.getConvertActor();
            request = new ConvertReq(row.getVersion(),
                    json.readValue(row.getConversionRequest(), CreateStaffDiningOrderReq.class));
        } else {
            var reservation = reservation(row);
            // 记在标到店的人名下；店员已经手动开了头的，接着用那个人
            actor = row.getPrepareActor() == null ? reservation.getUpdatedBy() : row.getPrepareActor();
            var cart = preorders.prepareCart(entity, store, actor, booked, number, row.getVersion(), key).cart();
            var quote = pricing.staffQuote(entity, store, actor,
                    new DiningQuoteReq(cart.cartNo(), cart.version(), null), key);
            request = new ConvertReq(preorders.get(entity, store, booked, number).version(),
                    new CreateStaffDiningOrderReq(reservation.getBuyerNo(), cart.cartNo(), cart.version(),
                            quote.quoteNo(), quote.confirmationDigest(), "POSTPAY"));
        }
        var batch = preorders.convert(entity, store, actor, booked, number, request, key);
        if (!Set.of("ACCEPTED", "BOUND").contains(batch.status()))
            throw new IllegalStateException("BATCH_" + batch.status());
    }

    /** 占住这一次：别的机器同时扫到的不再做。抢不到回空。 */
    private FnbReservationPreorder claim(FnbReservationPreorder seen) {
        int attempts = seen.getSendAttempts() + 1;
        var lease = now().plus(LEASE);
        int claimed = scoped(() -> rows.update(null, same(seen)
                .eq(FnbReservationPreorder::getSendAttempts, seen.getSendAttempts())
                .set(FnbReservationPreorder::getSendAttempts, attempts)
                .set(FnbReservationPreorder::getSendNextAt, lease)));
        if (claimed != 1) return null;
        seen.setSendAttempts(attempts);
        seen.setSendNextAt(lease);
        return seen;
    }

    private void failed(FnbReservationPreorder row, RuntimeException failure) {
        boolean refusal = failure instanceof BizException;
        boolean unsettled = failure instanceof IllegalStateException
                && String.valueOf(failure.getMessage()).startsWith("BATCH_");
        String error = failure instanceof BizException refused ? refused.errorCode().name()
                : unsettled ? failure.getMessage() : failure.getClass().getSimpleName();
        // 意料之外的错误带上堆栈，否则线上查不到是哪一步
        LOG.warn("FOOD preorder not sent: {} attempt {} {}", row.getPreorderNo(), row.getSendAttempts(), error,
                refusal || unsettled ? null : failure);
        var pause = PAUSE.multipliedBy(row.getSendAttempts());
        var next = now().plus(pause.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : pause);
        scoped(() -> rows.update(null, one(row)
                .eq(FnbReservationPreorder::getSendAttempts, row.getSendAttempts())
                .set(FnbReservationPreorder::getSendNextAt, next)
                .set(FnbReservationPreorder::getSendError, error)));
        var current = find(row.getEntityNo(), row.getStoreNo(), row.getPreorderNo());
        if (failure instanceof BizException && "CONVERTING".equals(current.getStatus())
                && current.getBatchNo() == null && !live(current)) unfreeze(current);
        if (row.getSendAttempts() < REMIND_AFTER) return;
        exceptions.openForCheck(row.getEntityNo(), row.getStoreNo(), reservation(row).getCheckNo(),
                OrderExceptionContracts.PREORDER_NOT_SENT, row.getPreorderNo(),
                OrderExceptionRecords.Detail.refused(error), OrderExceptionContracts.OPEN,
                () -> !settled(row.getEntityNo(), row.getStoreNo(), row.getPreorderNo()));
    }

    /** 下单被明确拒绝、没有批次（例如报价过期）：退回可转单，下次重新报价。请求键不变，不会多出一批。 */
    private void unfreeze(FnbReservationPreorder row) {
        scoped(() -> rows.update(null, same(row)
                .isNull(FnbReservationPreorder::getBatchNo)
                .set(FnbReservationPreorder::getStatus, "READY")
                .set(FnbReservationPreorder::getConversionHash, null)
                .set(FnbReservationPreorder::getConversionRequest, null)
                .set(FnbReservationPreorder::getConvertActor, null)
                .set(FnbReservationPreorder::getVersion, row.getVersion() + 1)));
    }

    private boolean live(FnbReservationPreorder row) {
        return row.getCartNo() != null
                && batches.liveBatchesForCart(row.getEntityNo(), row.getStoreNo(), row.getCartNo()) > 0;
    }

    private FnbReservation reservation(FnbReservationPreorder row) {
        return scoped(() -> reservations.selectOne(Wrappers.<FnbReservation>lambdaQuery()
                .eq(FnbReservation::getEntityNo, row.getEntityNo())
                .eq(FnbReservation::getReservationNo, row.getReservationNo())));
    }

    private FnbReservationPreorder find(String entity, String store, String number) {
        var row = scoped(() -> rows.selectOne(Wrappers.<FnbReservationPreorder>lambdaQuery()
                .eq(FnbReservationPreorder::getEntityNo, entity)
                .eq(FnbReservationPreorder::getStoreNo, store)
                .eq(FnbReservationPreorder::getPreorderNo, number)));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private static LambdaUpdateWrapper<FnbReservationPreorder> one(FnbReservationPreorder row) {
        return Wrappers.<FnbReservationPreorder>lambdaUpdate().eq(FnbReservationPreorder::getId, row.getId());
    }

    /** 还是看到的那个样子才改。 */
    private static LambdaUpdateWrapper<FnbReservationPreorder> same(FnbReservationPreorder row) {
        return one(row).eq(FnbReservationPreorder::getVersion, row.getVersion())
                .eq(FnbReservationPreorder::getStatus, row.getStatus());
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }
}
