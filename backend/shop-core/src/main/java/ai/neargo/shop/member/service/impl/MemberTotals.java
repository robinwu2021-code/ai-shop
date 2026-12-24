package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs.MemberStatsVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberStoreVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberStore;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberMappers.MemberStoreMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberLevelService;
import ai.neargo.shop.member.service.MemberPurchaseService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 会员汇总：单数、消费、近 90 天与经营分层，主体一份、每家店一份，以及会员页的几个数字。事务由 {@code MemberServiceImpl} 起。 */
@Component
class MemberTotals {

    private static final long DAY = 86_400_000L;
    private static final long D90 = 90 * DAY;

    private final MemberMapper memberMapper;
    private final MemberStoreMapper storeMapper;
    private final MemberLevelService levelService;
    private final MemberPurchaseService purchases;

    MemberTotals(MemberMapper memberMapper,
                 MemberStoreMapper storeMapper,
                 MemberLevelService levelService,
                 MemberPurchaseService purchases) {
        this.memberMapper = memberMapper;
        this.storeMapper = storeMapper;
        this.levelService = levelService;
        this.purchases = purchases;
    }

    /** 这个时刻还算不算近 90 天 */
    static boolean recent(long at, long now) {
        return at >= now - D90;
    }

    /** 一单付款计进会员行，只改内存里的值，由调用方存 */
    void addOrder(MbrMember m, long amountMinor, long paidAt) {
        // 事件会晚到：最近取晚的、首次取早的
        m.setLastOrderAt(later(m.getLastOrderAt(), UtcTime.of(paidAt)));
        m.setFirstOrderAt(earlier(m.getFirstOrderAt(), UtcTime.of(paidAt)));
        m.setOrderCount(nz(m.getOrderCount()) + 1);
        m.setTotalSpentAmount(nz(m.getTotalSpentAmount()) + amountMinor);
        if (paidAt >= System.currentTimeMillis() - D90) {
            m.setD90OrderCount(nz(m.getD90OrderCount()) + 1);
            m.setD90SpentAmount(nz(m.getD90SpentAmount()) + amountMinor);
        }
        m.setLevel(levelService.policy().levelOf(m.getD90OrderCount(), UtcTime.millis(m.getLastOrderAt()),
                System.currentTimeMillis()));
    }

    /** 一笔退款从会员行冲减，只改内存里的值，由调用方存 */
    void subtractOrder(MbrMember m, int orders, long amountMinor, boolean recent, long now) {
        m.setOrderCount(m.getOrderCount() - orders);
        m.setTotalSpentAmount(m.getTotalSpentAmount() - amountMinor);
        if (recent) {
            // 近 90 天单数每天按窗口重算，可能已经比累计小
            m.setD90OrderCount(Math.max(nz(m.getD90OrderCount()) - orders, 0));
            m.setD90SpentAmount(Math.max(nz(m.getD90SpentAmount()) - amountMinor, 0));
        }
        m.setLevel(levelService.policy().levelOf(nz(m.getD90OrderCount()), UtcTime.millis(m.getLastOrderAt()), now));
    }

    /**
     * 门店维度。<b>单店主体不写</b> —— 那一行等于主表的复制，读不到时回落主表即可。
     * 判据是「这家主体有没有第二家门店的会员往来」，由调用方传 storeNo 决定：
     * storeNo 为空（单店场景下端上不传）就跳过。
     */
    void addStoreOrder(MbrMember m, String storeNo, long amountMinor, long paidAt, boolean firstEver) {
        if (storeNo == null || storeNo.isBlank()) {
            return;
        }
        String tenant = m.getTenantNo() != null ? m.getTenantNo() : memberMapper.selectById(m.getId()).getTenantNo();
        MbrMemberStore s = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getTenantNo, tenant)
                .eq(MbrMemberStore::getCustomerNo, m.getPersonNo())
                .eq(MbrMemberStore::getStoreNo, storeNo).last("FOR UPDATE"));
        boolean newProfile = s == null;
        if (newProfile) {
            s = new MbrMemberStore();
            s.setTenantNo(tenant);
            s.setStoreProfileNo(BizKey.next(BizKey.STORE_MEMBER_PROFILE));
            s.setCustomerNo(m.getPersonNo());
            s.setStoreNo(storeNo);
            s.setFirstSeenAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(paidAt), ZoneOffset.UTC));
        }
        if (s.getMemberNo() == null) {
            s.setMemberNo(m.getMemberNo());
            s.setEntityNo(m.getEntityNo());
            s.setIsFirstStore(firstEver ? 1 : 0);
        } else if (!s.getMemberNo().equals(m.getMemberNo()) || !m.getEntityNo().equals(s.getEntityNo())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        s.setFirstOrderAt(earlier(s.getFirstOrderAt(), UtcTime.of(paidAt)));
        s.setLastOrderAt(later(s.getLastOrderAt(), UtcTime.of(paidAt)));
        s.setOrderCount(nz(s.getOrderCount()) + 1);
        s.setTotalSpentAmount(nz(s.getTotalSpentAmount()) + amountMinor);
        if (paidAt >= System.currentTimeMillis() - D90) {
            s.setD90OrderCount(nz(s.getD90OrderCount()) + 1);
            s.setD90SpentAmount(nz(s.getD90SpentAmount()) + amountMinor);
        }
        s.setLevel(levelService.policy().levelOf(s.getD90OrderCount(), UtcTime.millis(s.getLastOrderAt()),
                System.currentTimeMillis()));
        if (newProfile) {
            storeMapper.insert(s);
        } else if (storeMapper.updateById(s) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    void subtractStoreOrder(MbrMember m, String storeNo, int orders, long amountMinor, boolean recent, long now) {
        if (storeNo == null || storeNo.isBlank()) {
            return;
        }
        MbrMemberStore s = storeMapper.selectOne(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getMemberNo, m.getMemberNo())
                .eq(MbrMemberStore::getStoreNo, storeNo).last("FOR UPDATE"));
        s.setOrderCount(s.getOrderCount() - orders);
        s.setTotalSpentAmount(s.getTotalSpentAmount() - amountMinor);
        if (recent) {
            s.setD90OrderCount(Math.max(nz(s.getD90OrderCount()) - orders, 0));
            s.setD90SpentAmount(Math.max(nz(s.getD90SpentAmount()) - amountMinor, 0));
        }
        s.setLevel(levelService.policy().levelOf(nz(s.getD90OrderCount()), UtcTime.millis(s.getLastOrderAt()), now));
        if (storeMapper.updateById(s) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 详情页的各店往来，最近来过的在前 */
    List<MemberStoreVO> stores(String memberNo) {
        return storeMapper.selectList(Wrappers.<MbrMemberStore>lambdaQuery()
                        .eq(MbrMemberStore::getMemberNo, memberNo)
                        .orderByDesc(MbrMemberStore::getLastOrderAt)).stream()
                .map(s -> new MemberStoreVO(s.getStoreNo(), s.getOrderCount(),
                        s.getTotalSpentAmount(), UtcTime.millis(s.getLastOrderAt()), nz(s.getIsFirstStore()) == 1))
                .toList();
    }

    MemberStatsVO stats(String entityNo, String storeNo) {
        /*
         * 按门店经营时，四个数字要按门店行算 —— 「新客」的含义随之变成
         * **对这家店第一次买**（在别的店买过也算）。这正是十公里外那家店要的判断，
         * 而按主体口径下那个人会被算成熟客、漏在新客活动之外。
         */
        if (storeNo != null && !storeNo.isBlank()) {
            return storeStats(entityNo, storeNo);
        }
        List<MbrMember> all = memberMapper.selectList(MemberRows.ofEntity(entityNo));
        long monthStart = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        int neu = 0;
        int regular = 0;
        int loyal = 0;
        int sleeping = 0;
        int reachable = 0;
        int newThisMonth = 0;
        for (MbrMember m : all) {
            switch (nzs(m.getLevel())) {
                case MbrMember.LEVEL_REGULAR -> regular++;
                case MbrMember.LEVEL_LOYAL -> loyal++;
                case MbrMember.LEVEL_SLEEPING -> sleeping++;
                default -> neu++;
            }
            if (m.reachable()) {
                reachable++;
            }
            if (nz(UtcTime.millis(m.getJoinedAt())) >= monthStart) {
                newThisMonth++;
            }
        }
        return new MemberStatsVO(neu, regular, loyal, sleeping, reachable, newThisMonth,
                purchases.unlinkedBuyers(entityNo, null), levelComputedAt());
    }

    /** 门店口径的四个数字。可触达与本月新增仍按人算 —— 那两个与门店无关 */
    private MemberStatsVO storeStats(String entityNo, String storeNo) {
        List<MbrMemberStore> rows = storeMapper.selectList(Wrappers.<MbrMemberStore>lambdaQuery()
                .eq(MbrMemberStore::getEntityNo, entityNo)
                .eq(MbrMemberStore::getStoreNo, storeNo));
        int neu = 0;
        int regular = 0;
        int loyal = 0;
        int sleeping = 0;
        for (MbrMemberStore r : rows) {
            switch (nzs(r.getLevel())) {
                case MbrMember.LEVEL_REGULAR -> regular++;
                case MbrMember.LEVEL_LOYAL -> loyal++;
                case MbrMember.LEVEL_SLEEPING -> sleeping++;
                default -> neu++;
            }
        }
        long monthStart = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1)
                .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        int reachable = 0;
        int newThisMonth = 0;
        for (MbrMemberStore r : rows) {
            MbrMember m = memberMapper.selectOne(MemberRows.ofEntity(entityNo)
                    .eq(MbrMember::getMemberNo, r.getMemberNo()).last("limit 1"));
            if (m == null) {
                continue;
            }
            if (m.reachable()) {
                reachable++;
            }
            if (nz(UtcTime.millis(m.getJoinedAt())) >= monthStart) {
                newThisMonth++;
            }
        }
        return new MemberStatsVO(neu, regular, loyal, sleeping, reachable, newThisMonth,
                purchases.unlinkedBuyers(entityNo, storeNo), levelComputedAt());
    }

    /** 上一次每日重算的时刻；从没跑过为 null。会员页据此写「今天 03:00 按口径重算」 */
    Long levelComputedAt() {
        var last = levelService.lastRun();
        return last == null ? null : last.at();
    }

    private static LocalDateTime later(LocalDateTime known, LocalDateTime at) {
        return known == null || known.isBefore(at) ? at : known;
    }

    private static LocalDateTime earlier(LocalDateTime known, LocalDateTime at) {
        return known == null || known.isAfter(at) ? at : known;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }

    private static String nzs(String v) {
        return v == null ? "" : v;
    }
}
