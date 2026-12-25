package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.member.dto.MemberVOs.MemberOrderVO;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.mapper.MemberMappers.MemberMapper;
import ai.neargo.shop.member.mapper.MemberRows;
import ai.neargo.shop.member.service.MemberPurchaseService;
import ai.neargo.shop.spi.trade.MemberPurchasePort;
import ai.neargo.shop.spi.trade.MemberPurchasePort.Purchase;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** 见 {@link MemberPurchaseService}。 */
@Service
public class MemberPurchaseServiceImpl implements MemberPurchaseService {

    /** 没有账号时成交的单靠单号找回来，最多认最近这么多张；登录过的按账号查，不受它限制 */
    private static final int COUNTED_ORDERS = 500;

    private final MemberMapper members;
    private final MemberSources sources;
    private final PersonPort people;
    private final MemberPurchasePort purchases;
    private final MerchantQueryPort merchants;

    public MemberPurchaseServiceImpl(MemberMapper members, MemberSources sources, PersonPort people,
                                     MemberPurchasePort purchases, MerchantQueryPort merchants) {
        this.members = members;
        this.sources = sources;
        this.people = people;
        this.purchases = purchases;
        this.merchants = merchants;
    }

    @Override
    public PageData<MemberOrderVO> orders(String entityNo, String storeNo, String memberNo, long page, long size) {
        MbrMember member = members.selectOne((storeNo == null ? MemberRows.ofEntity(entityNo)
                : MemberRows.ofStore(entityNo, storeNo)).eq(MbrMember::getMemberNo, memberNo));
        if (member == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        String userNo = people.find(member.getPersonNo()).map(PersonPort.PersonView::userNo).orElse(null);
        List<String> counted = sources.recentOrderNos(member.getMemberNo(), COUNTED_ORDERS);
        if (userNo == null && counted.isEmpty()) {
            return PageData.empty(page, size);
        }
        PageData<Purchase> found = purchases.purchases(userNo, counted, entityNo, storeNo, page, size);
        List<String> stores = found.records().stream().map(Purchase::storeNo).filter(Objects::nonNull).distinct().toList();
        Map<String, String> names = stores.isEmpty() ? Map.of() : merchants.storeNames(stores);
        return PageData.of(found.records().stream()
                .map(p -> MemberOrderVO.of(p, p.storeNo() == null ? null : names.get(p.storeNo()))).toList(),
                found.total(), page, size);
    }

    @Override
    public int unlinkedBuyers(String entityNo, String storeNo) {
        List<String> buyers = purchases.buyers(entityNo, storeNo);
        return buyers.size() - people.countLinked(buyers);
    }
}
