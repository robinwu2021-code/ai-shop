package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.trade.dto.PaymentExceptionVO;
import ai.neargo.shop.trade.entity.OrdPaymentExceptionNotice;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper.GroupOrders;
import ai.neargo.shop.trade.mapper.TradeMappers.PaymentExceptionNoticeMapper;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** {@link PaymentExceptionNotices}：靠异常号唯一键与「结果为空才更新」保证重发、倒序、同时到达都只记一次。 */
@Service
public class PaymentExceptionNoticesImpl implements PaymentExceptionNotices {

    private static final String STORE_ORDER = "STORE_ORDER";
    private static final String BIZ_COLLECT = "BIZ_COLLECT";
    /** 这几种的业务单号是合并支付单号 */
    private static final List<String> GROUP_TYPES = List.of(PaymentPort.PAY_GROUP,
            PaymentPort.legacyBizType(false), PaymentPort.legacyBizType(true));

    private final PaymentExceptionNoticeMapper notices;
    private final OfflinePaymentMapper payments;

    public PaymentExceptionNoticesImpl(PaymentExceptionNoticeMapper notices, OfflinePaymentMapper payments) {
        this.notices = notices;
        this.payments = payments;
    }

    @Override
    public boolean record(Notice n) {
        var row = new OrdPaymentExceptionNotice();
        row.setExceptionNo(n.exceptionNo());
        row.setKind(n.kind());
        row.setStoreNo(n.storeNo());
        row.setBizType(n.bizType());
        row.setBizNo(n.bizNo());
        row.setPayOrderNo(n.payOrderNo());
        row.setPaymentNo(n.paymentNo());
        row.setExceptionAmount(n.amountMinor());
        row.setCurrency(n.currency());
        row.setDetectedAt(utc(n.detectedAt()));
        row.setResult(n.result());
        row.setRefundNo(n.refundNo());
        row.setClosedAt(n.closedAt() == null ? null : utc(n.closedAt()));
        try {
            return notices.insert(row) == 1;
        } catch (DuplicateKeyException recorded) {
            return n.result() != null && notices.close(n.exceptionNo(), n.result(), n.refundNo(), row.getClosedAt()) == 1;
        }
    }

    @Override
    public List<PaymentExceptionVO> ofStore(OrdSubOrder order) {
        return DataScopeContext.executeWithoutScope(() -> find(order,
                () -> payments.groupOrders(List.of(order.getPayGroupNo()), order.getEntityNo(), order.getStoreNo())));
    }

    @Override
    public List<PaymentExceptionVO> ofScope(OrdSubOrder order) {
        return find(order, () -> payments.groupOrders(List.of(order.getPayGroupNo()), null, null));
    }

    private List<PaymentExceptionVO> find(OrdSubOrder order, Supplier<List<GroupOrders>> visible) {
        List<OrdPaymentExceptionNotice> found = DataScopeContext.executeWithoutScope(() -> rows(order));
        // 没有多收的订单（绝大多数）到此为止，不再去数合并付款有几张单
        if (found.stream().anyMatch(n -> GROUP_TYPES.contains(n.getBizType())) && !visible.get().equals(
                DataScopeContext.executeWithoutScope(
                        () -> payments.groupOrders(List.of(order.getPayGroupNo()), null, null)))) {
            found = found.stream().filter(n -> !GROUP_TYPES.contains(n.getBizType())).toList();
        }
        return found.stream().map(n -> new PaymentExceptionVO(n.getExceptionAmount(), n.getCurrency(), n.getKind(),
                n.getResult(), n.getRefundNo(), millis(n.getDetectedAt()),
                n.getClosedAt() == null ? null : millis(n.getClosedAt()))).toList();
    }

    /** 按业务单号、按支付单号分两次查：连成一条 OR，MySQL 两个索引都用不上，会扫全表 */
    private List<OrdPaymentExceptionNotice> rows(OrdSubOrder order) {
        var found = new ArrayList<>(notices.selectList(query()
                .in(OrdPaymentExceptionNotice::getBizNo,
                        Stream.of(order.getStoreOrderNo(), order.getPayGroupNo()).filter(Objects::nonNull).toList())));
        found.removeIf(n -> !(STORE_ORDER.equals(n.getBizType()) && n.getBizNo().equals(order.getStoreOrderNo())
                || GROUP_TYPES.contains(n.getBizType()) && n.getBizNo().equals(order.getPayGroupNo())));
        // 「＋收款」的单号不是订单号，按支付单号从这张订单的收款记录找
        var collected = notices.payOrdersOf(order.getStoreOrderNo());
        if (!collected.isEmpty()) {
            found.addAll(notices.selectList(query().eq(OrdPaymentExceptionNotice::getBizType, BIZ_COLLECT)
                    .in(OrdPaymentExceptionNotice::getPayOrderNo, collected)));
        }
        found.sort(Comparator.comparing(OrdPaymentExceptionNotice::getDetectedAt)
                .thenComparing(OrdPaymentExceptionNotice::getId));
        return found;
    }

    private static LambdaQueryWrapper<OrdPaymentExceptionNotice> query() {
        return Wrappers.<OrdPaymentExceptionNotice>lambdaQuery().eq(OrdPaymentExceptionNotice::getTenantNo, "MAIN");
    }

    private static LocalDateTime utc(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private static long millis(LocalDateTime at) {
        return at.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
