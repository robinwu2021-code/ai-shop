package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.member.dto.MemberVOs.MemberSourceVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.entity.MbrMemberSource;
import ai.neargo.shop.member.mapper.MemberMappers.MemberSourceMapper;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.marketing.AttributionPort.Acquisition;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/** 会员来源：他从哪来、哪张单已经算过。事务由 {@code MemberServiceImpl} 起。 */
@Component
class MemberSources {

    private final MemberSourceMapper sourceMapper;
    /*
     * 惰性取：会员域不该因为归因域没装配而整个起不来 ——
     * 取不到时来源退回 ORDER（少一个来源），而不是入不了会（少一个会员）。
     */
    private final ObjectProvider<AttributionPort> attributionPort;

    MemberSources(MemberSourceMapper sourceMapper,
                  ObjectProvider<AttributionPort> attributionPort) {
        this.sourceMapper = sourceMapper;
        this.attributionPort = attributionPort;
    }

    /**
     * 这个人是<b>扫这家店的码</b>进来的吗。
     *
     * <p>用归因域现成的判据，不另开一套：{@code attributedMerchants} 只在来源是
     * 店铺码、且还在窗口期内时给出商家号。两处各算一遍的话，
     * 「会员来源」与「归因来源」迟早对不上，而两个数看起来都是对的。
     *
     * <p>取不到归因域（没装配）就当不是 —— 少标一个来源，不影响入会本身。
     */
    boolean scannedInto(String userNo, String entityNo) {
        if (userNo == null || userNo.isBlank()) {
            return false;   // 没有账号就没有归因：这一单是人档口径的，不是用户口径的
        }
        var port = attributionPort.getIfAvailable();
        // 一个人可以同时归因多家店：看有没有这家，不看最近一家
        return port != null && entityNo != null && port.attributedMerchants(userNo).contains(entityNo);
    }

    /** 新会员是谁带来的；取不到营销域就当不知道，不影响入会 */
    Acquisition acquiredBy(String userNo, String entityNo, String storeOrderNo) {
        var port = attributionPort.getIfAvailable();
        return port == null || userNo == null ? Acquisition.NONE : port.acquiredBy(userNo, entityNo, storeOrderNo);
    }

    void record(MbrMember m, String type, String storeNo, boolean first, long at,
                String operatorNo, String refNo) {
        record(m, type, storeNo, first, at, operatorNo, refNo, Acquisition.NONE);
    }

    void record(MbrMember m, String type, String storeNo, boolean first, long at,
                String operatorNo, String refNo, Acquisition from) {
        MbrMemberSource row = new MbrMemberSource();
        row.setSourceNo(BizKey.next(BizKey.MEMBER_SOURCE));
        row.setMemberNo(m.getMemberNo());
        row.setEntityNo(m.getEntityNo());
        row.setSourceType(type);
        row.setStoreNo(storeNo);
        row.setOperatorNo(operatorNo);
        row.setRefNo(refNo);
        row.setInviterUserNo(from.inviterUserNo());
        row.setInviterRole(from.inviterRole());
        row.setActivityNo(from.activityNo());
        row.setIsFirst(first ? 1 : 0);
        row.setOccurredAt(UtcTime.of(at));
        sourceMapper.insert(row);
    }

    /**
     * 这一单是不是已经算过。
     *
     * <p>用来源明细当幂等台账：支付回调重发时，同一张子订单只该被算一次。
     * 单独建一张「已处理事件表」也行，但那是第二处需要维护的东西，
     * 而来源明细本来就要一行行留着。
     */
    boolean alreadyCounted(String entityNo, String subOrderNo) {
        return sourceMapper.exists(Wrappers.<MbrMemberSource>lambdaQuery()
                .eq(MbrMemberSource::getEntityNo, entityNo)
                .eq(MbrMemberSource::getRefNo, subOrderNo));
    }

    /** 这一单计进会员时留下的那行；没计过为 null */
    MbrMemberSource orderSource(String entityNo, String subOrderNo) {
        return sourceMapper.selectOne(Wrappers.<MbrMemberSource>lambdaQuery()
                .eq(MbrMemberSource::getEntityNo, entityNo)
                .eq(MbrMemberSource::getRefNo, subOrderNo)
                .eq(MbrMemberSource::getSourceType, MbrMember.SOURCE_ORDER));
    }

    /** 计进这位会员的门店订单号，最近的在前，最多 {@code limit} 个 */
    List<String> recentOrderNos(String memberNo, int limit) {
        return sourceMapper.selectList(Page.of(1, limit, false), Wrappers.<MbrMemberSource>lambdaQuery()
                        .select(MbrMemberSource::getRefNo)
                        .eq(MbrMemberSource::getMemberNo, memberNo)
                        .eq(MbrMemberSource::getSourceType, MbrMember.SOURCE_ORDER)
                        .isNotNull(MbrMemberSource::getRefNo)
                        .orderByDesc(MbrMemberSource::getOccurredAt)).stream()
                .map(MbrMemberSource::getRefNo).toList();
    }

    /** 详情页的来源列表，新的在前；退款冲减记在同一本台账里，但不是来源 */
    List<MemberSourceVO> list(String memberNo) {
        return sourceMapper.selectList(Wrappers.<MbrMemberSource>lambdaQuery()
                        .eq(MbrMemberSource::getMemberNo, memberNo)
                        .notIn(MbrMemberSource::getSourceType, MbrMemberSource.REFUND, MbrMemberSource.ORDER_VOID)
                        .orderByDesc(MbrMemberSource::getOccurredAt)).stream()
                .map(s -> new MemberSourceVO(s.getSourceType(), s.getStoreNo(), s.getLinkNo(),
                        s.getInviterUserNo(), s.getInviterRole(), s.getOperatorNo(),
                        s.getActivityNo(), nz(s.getIsFirst()) == 1, nz(UtcTime.millis(s.getOccurredAt()))))
                .toList();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
