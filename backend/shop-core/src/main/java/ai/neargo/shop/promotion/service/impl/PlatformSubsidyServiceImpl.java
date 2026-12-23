package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.MybatisPages;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Dispatched;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Filter;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.MerchantScope;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.SubsidyVO;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.entity.PmtPlatformSubsidy;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PmtPlatformSubsidyMapper;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort.SubsidyEntry;
import ai.neargo.shop.spi.trade.PlatformSubsidyOrderPort;
import ai.neargo.shop.spi.trade.PlatformSubsidyOrderPort.OrderFact;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformSubsidyServiceImpl implements PlatformSubsidyService {

    private static final Logger log = LoggerFactory.getLogger(PlatformSubsidyServiceImpl.class);

    private final PmtPlatformSubsidyMapper subsidies;
    private final EntUsageMapper usages;
    private final PlatformSubsidyOrderPort orders;
    private final PlatformSubsidySettlementPort settlement;

    public PlatformSubsidyServiceImpl(PmtPlatformSubsidyMapper subsidies, EntUsageMapper usages,
                                      PlatformSubsidyOrderPort orders, PlatformSubsidySettlementPort settlement) {
        this.subsidies = subsidies;
        this.usages = usages;
        this.orders = orders;
        this.settlement = settlement;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void reconcile(String storeOrderNo, String refundNo) {
        OrderFact order = orders.find(storeOrderNo);
        if (order == null || !order.paid() || order.platformAmount() <= 0) {
            return;
        }
        DataScopeContext.executeWithoutScope(() -> {
            // 锁住这一单的明细再算差额：同一单的两次退款同时处理时不会各冲一遍
            List<PmtPlatformSubsidy> rows = subsidies.selectList(ofOrderQuery(storeOrderNo).last("FOR UPDATE"));
            List<PmtPlatformSubsidy> accruals = rows.stream()
                    .filter(row -> PmtPlatformSubsidy.ACCRUAL.equals(row.getEntryKind())).toList();
            for (PmtPlatformSubsidy accrual : accruals.isEmpty() ? accrue(order) : accruals) {
                reverse(order, accrual, rows, refundNo);
            }
            return null;
        });
    }

    /** 平台在这一单里出的钱按活动各记一行，剩下的是平台券 */
    private List<PmtPlatformSubsidy> accrue(OrderFact order) {
        List<PmtPlatformSubsidy> out = new ArrayList<>();
        LocalDateTime paidAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(order.paidAt()), ZoneOffset.UTC);
        long left = order.platformAmount();
        // 退款会把使用记录标成已回补，所以不看状态；超发的单照样减了钱，也算
        for (EntUsage usage : usages.selectList(Wrappers.<EntUsage>lambdaQuery()
                .eq(EntUsage::getTenantNo, order.tenantNo())
                .eq(EntUsage::getSourceOrderNo, order.payGroupNo() == null ? order.storeOrderNo() : order.payGroupNo())
                .eq(EntUsage::getEntityNo, order.entityNo())
                .eq(order.storeNo() != null, EntUsage::getStoreNo, order.storeNo())
                .eq(EntUsage::getPromoType, EntUsage.ACTIVITY)
                .eq(EntUsage::getUsageType, EntUsage.USE)
                .eq(EntUsage::getFunder, PmtCoupon.BY_PLATFORM)
                .orderByAsc(EntUsage::getId))) {
            long amount = Math.min(left, usage.getAmountMinor());
            if (amount > 0) {
                out.add(insert(order, PmtPlatformSubsidy.SOURCE_ACTIVITY, usage.getActivityNo(), usage.getTitle(),
                        0, null, amount, paidAt));
                left -= amount;
            }
        }
        if (left > 0) {
            out.add(insert(order, PmtPlatformSubsidy.SOURCE_COUPON, "", null, 0, null, left, paidAt));
        }
        return out;
    }

    /** 冲到「现在该冲回多少」为止；已经冲够就不写 */
    private void reverse(OrderFact order, PmtPlatformSubsidy accrual, List<PmtPlatformSubsidy> rows, String refundNo) {
        List<PmtPlatformSubsidy> reversals = rows.stream()
                .filter(row -> PmtPlatformSubsidy.REVERSAL.equals(row.getEntryKind())
                        && accrual.getSourceType().equals(row.getSourceType())
                        && accrual.getSourceNo().equals(row.getSourceNo())).toList();
        long reversed = -reversals.stream().mapToLong(PmtPlatformSubsidy::getSubsidyAmount).sum();
        long delta = reversible(order, accrual.getSubsidyAmount()) - reversed;
        if (delta > 0) {
            insert(order, accrual.getSourceType(), accrual.getSourceNo(), accrual.getTitle(), reversals.size() + 1,
                    refundNo, -delta, LocalDateTime.now(ZoneOffset.UTC));
        }
    }

    /** 按累计已退货款的比例向下取整，不逐次取整累加，退完才能正好归零（TDD-订单状态机 AC24–AC27） */
    private static long reversible(OrderFact order, long subsidy) {
        if (order.closed()) {
            return subsidy;
        }
        if (order.goodsPaidAmount() <= 0) {
            return 0L;
        }
        long refunded = Math.min(order.refundedGoodsAmount(), order.goodsPaidAmount());
        return BigInteger.valueOf(subsidy).multiply(BigInteger.valueOf(refunded))
                .divide(BigInteger.valueOf(order.goodsPaidAmount())).longValueExact();
    }

    private PmtPlatformSubsidy insert(OrderFact order, String sourceType, String sourceNo, String title, int seqNo,
                                      String refundNo, long amount, LocalDateTime occurredAt) {
        PmtPlatformSubsidy row = new PmtPlatformSubsidy();
        row.setTenantNo(order.tenantNo());
        row.setEntryNo(BizKey.next(BizKey.PROMO_SUBSIDY));
        row.setEntryKind(seqNo == 0 ? PmtPlatformSubsidy.ACCRUAL : PmtPlatformSubsidy.REVERSAL);
        row.setStoreOrderNo(order.storeOrderNo());
        row.setPayGroupNo(order.payGroupNo());
        row.setEntityNo(order.entityNo());
        row.setStoreNo(order.storeNo());
        row.setSourceType(sourceType);
        row.setSourceNo(sourceNo);
        row.setSeqNo(seqNo);
        row.setTitle(title);
        row.setRefundNo(refundNo);
        row.setSubsidyAmount(amount);
        row.setCurrency(order.currency());
        row.setOccurredAt(occurredAt);
        row.setStatus(order.offline() ? PmtPlatformSubsidy.HELD : PmtPlatformSubsidy.PENDING);
        subsidies.insert(row);
        if (order.offline()) {
            log.warn("[平台补贴] 线下收款的单用了平台出资的优惠，不随结算单 {} {}", order.storeOrderNo(), amount);
        }
        return row;
    }

    @Override
    public List<SubsidyVO> ofOrder(String storeOrderNo) {
        return subsidies.selectList(ofOrderQuery(storeOrderNo)).stream().map(PlatformSubsidyServiceImpl::vo).toList();
    }

    @Override
    public PageData<SubsidyVO> list(Filter filter, long page, long size) {
        return page(Wrappers.<PmtPlatformSubsidy>lambdaQuery()
                .eq(filter.entityNo() != null, PmtPlatformSubsidy::getEntityNo, filter.entityNo())
                .eq(filter.storeOrderNo() != null, PmtPlatformSubsidy::getStoreOrderNo, filter.storeOrderNo())
                .eq(filter.activityNo() != null, PmtPlatformSubsidy::getSourceNo, filter.activityNo())
                .eq(filter.status() != null, PmtPlatformSubsidy::getStatus, filter.status()), page, size);
    }

    @Override
    public PageData<SubsidyVO> listForMerchant(MerchantScope scope, String storeOrderNo, long page, long size) {
        if (scope.stores() != null && scope.stores().isEmpty()) {
            return PageData.empty(page, size);
        }
        return DataScopeContext.executeWithoutScope(() -> page(Wrappers.<PmtPlatformSubsidy>lambdaQuery()
                .eq(PmtPlatformSubsidy::getEntityNo, scope.entityNo())
                .in(scope.stores() != null, PmtPlatformSubsidy::getStoreNo, scope.stores())
                .eq(storeOrderNo != null, PmtPlatformSubsidy::getStoreOrderNo, storeOrderNo), page, size));
    }

    private PageData<SubsidyVO> page(LambdaQueryWrapper<PmtPlatformSubsidy> query, long page, long size) {
        var found = subsidies.selectPage(new Page<>(page, size), query.orderByDesc(PmtPlatformSubsidy::getId));
        return MybatisPages.of(found.convert(PlatformSubsidyServiceImpl::vo));
    }

    @Override
    public Dispatched dispatch(int limit) {
        return DataScopeContext.executeWithoutScope(() -> {
            List<PmtPlatformSubsidy> pending = subsidies.selectList(Wrappers.<PmtPlatformSubsidy>lambdaQuery()
                    .eq(PmtPlatformSubsidy::getStatus, PmtPlatformSubsidy.PENDING)
                    .orderByAsc(PmtPlatformSubsidy::getId).last("LIMIT " + limit));
            Set<String> blocked = new HashSet<>();
            int sent = 0;
            int failed = 0;
            for (PmtPlatformSubsidy row : pending) {
                if (blocked.contains(row.getStoreOrderNo())) {
                    continue;
                }
                try {
                    settlement.submit(entry(row));
                    markSent(row);
                    sent++;
                } catch (RuntimeException e) {
                    log.warn("[平台补贴] 没送成，下一轮重试 {}", row.getEntryNo(), e);
                    blocked.add(row.getStoreOrderNo());
                    failed++;
                }
            }
            return new Dispatched(sent, failed);
        });
    }

    private void markSent(PmtPlatformSubsidy row) {
        subsidies.update(null, Wrappers.<PmtPlatformSubsidy>lambdaUpdate()
                .set(PmtPlatformSubsidy::getStatus, PmtPlatformSubsidy.SENT)
                .set(PmtPlatformSubsidy::getSentAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(PmtPlatformSubsidy::getEntryNo, row.getEntryNo())
                .eq(PmtPlatformSubsidy::getStatus, PmtPlatformSubsidy.PENDING));
    }

    private static LambdaQueryWrapper<PmtPlatformSubsidy> ofOrderQuery(String storeOrderNo) {
        return Wrappers.<PmtPlatformSubsidy>lambdaQuery()
                .eq(PmtPlatformSubsidy::getStoreOrderNo, storeOrderNo).orderByAsc(PmtPlatformSubsidy::getId);
    }

    private static SubsidyEntry entry(PmtPlatformSubsidy row) {
        return new SubsidyEntry(row.getTenantNo(), row.getEntryNo(), row.getStoreOrderNo(), row.getPayGroupNo(),
                row.getEntityNo(), row.getStoreNo(), row.getSourceType(), row.getSourceNo(), row.getTitle(),
                row.getRefundNo(), row.getSubsidyAmount(), row.getCurrency(), row.getOccurredAt());
    }

    private static SubsidyVO vo(PmtPlatformSubsidy row) {
        return new SubsidyVO(row.getEntryNo(), row.getEntryKind(), row.getStoreOrderNo(), row.getEntityNo(),
                row.getStoreNo(), row.getSourceType(), row.getSourceNo(), row.getTitle(), row.getRefundNo(),
                row.getSubsidyAmount(), row.getCurrency(), row.getOccurredAt(), row.getStatus(), row.getSentAt());
    }
}
