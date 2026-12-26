package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.CustomerBriefVO;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore.Registered;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.common.Masks;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.MemberBrief;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 清单上显示用的名字：项目、技师、顾客，都按一页批量取。名字只是给人看的，哪一处暂时查不到就空着并记日志，不让整张清单打不开。
 * 都要问平台，必须在事务外调用；看不看得了顾客由调用方先判。
 */
public final class DisplayNames {
    private static final Logger log = LoggerFactory.getLogger(DisplayNames.class);
    /** 平台一次最多给这么多。 */
    private static final int BATCH = 200;

    private final ObjectProvider<GoodsCatalogQueryPort> goods;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final ObjectProvider<UserQueryPort> users;
    private final ObjectProvider<MemberQueryPort> members;
    private final ObjectProvider<StoreDirectoryPort> stores;
    private final GuestRegistrationStore guests;
    private final Clock clock;

    public DisplayNames(ObjectProvider<GoodsCatalogQueryPort> goods, ObjectProvider<PersonnelFactsPort> personnel,
            ObjectProvider<UserQueryPort> users, ObjectProvider<MemberQueryPort> members,
            ObjectProvider<StoreDirectoryPort> stores, GuestRegistrationStore guests, Clock clock) {
        this.goods = goods;
        this.personnel = personnel;
        this.users = users;
        this.members = members;
        this.stores = stores;
        this.guests = guests;
        this.clock = clock;
    }

    /** 门店号 → 门店名片（名称、地址），不分主体。 */
    Map<String, StoreDirectoryPort.StoreCard> stores(Collection<String> storeNos) {
        return inBatches(storeNos, batch -> stores.getObject().cards(batch));
    }

    /** 一家门店的名字；查不到为空。 */
    String storeName(String storeNo) {
        var card = stores(List.of(storeNo)).get(storeNo);
        return card == null ? null : card.storeName();
    }

    /** 商品号 → 项目名。 */
    Map<String, String> services(String entity, String store, Collection<String> goodsNos) {
        return inBatches(goodsNos, batch -> goods.getObject().getGoodsBatch(entity, store, batch).stream()
                .filter(item -> item.title() != null)
                .collect(Collectors.toMap(GoodsCatalogQueryPort.GoodsSummary::goodsNo,
                        GoodsCatalogQueryPort.GoodsSummary::title)));
    }

    /** 人员号 → 显示名；已不在本店任职的不在里面。 */
    Map<String, String> people(String entity, String store, Collection<String> personnelNos) {
        return inBatches(personnelNos, batch -> personnel.getObject().getBatch(new PersonnelFactsPort.Query(
                        BeautyTenant.NO, entity, store, Set.copyOf(batch), clock.instant())).stream()
                .filter(fact -> fact.displayName() != null && !fact.displayName().isBlank())
                .collect(Collectors.toMap(PersonnelFactsPort.PersonnelFact::personnelNo,
                        PersonnelFactsPort.PersonnelFact::displayName, (first, again) -> first)));
    }

    /** 顾客 → 称呼、遮罩电话、是不是会员；匿名的不在里面。 */
    Map<VerifiedIdentity, CustomerBriefVO> customers(String entity, String store,
            Collection<VerifiedIdentity> identities) {
        var registered = quietly("散客登记", List.<Registered>of(), () -> guests.registered(entity, store,
                identities.stream().filter(DisplayNames::guest).map(VerifiedIdentity::reference).distinct().toList()))
                .stream().collect(Collectors.toMap(Registered::guestNo, Function.identity()));
        var accounts = identities.stream().map(who -> guest(who)
                        ? registered.containsKey(who.reference()) ? registered.get(who.reference()).userNo() : null
                        : user(who) ? who.reference() : null)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        var briefs = accounts.isEmpty() ? Map.<String, UserQueryPort.UserBrief>of()
                : quietly("顾客称呼", Map.<String, UserQueryPort.UserBrief>of(),
                        () -> users.getObject().findAll(accounts));
        // 查不到是不是会员时留空，不说成不是
        var joined = accounts.isEmpty() ? Map.<String, MemberBrief>of()
                : quietly("会员身份", null, () -> members.getObject().membersAmong(entity, accounts));
        var result = new HashMap<VerifiedIdentity, CustomerBriefVO>();
        for (var who : identities) {
            if (guest(who)) {
                var row = registered.get(who.reference());
                if (row != null) result.put(who, brief(row.displayName(), contact(row.contact()), row.userNo(),
                        briefs, joined));
            } else if (user(who)) {
                result.put(who, brief(null, null, who.reference(), briefs, joined));
            }
        }
        return result;
    }

    /** 名字的先后：散客这次登记的称呼、会员在本店登记的名字、账号昵称（没改过的是「微信用户」）。 */
    private static CustomerBriefVO brief(String name, String phone, String userNo,
            Map<String, UserQueryPort.UserBrief> briefs, Map<String, MemberBrief> joined) {
        var account = userNo == null ? null : briefs.get(userNo);
        var member = userNo == null || joined == null ? null : joined.get(userNo);
        return new CustomerBriefVO(present(name) ? name : member != null && present(member.name()) ? member.name()
                        : account != null && present(account.nickname()) ? account.nickname() : null,
                phone != null ? phone : account == null ? null : Masks.tail(account.phoneTail() == null
                        || account.phoneTail().isBlank() ? null : "****" + account.phoneTail()),
                userNo == null ? Boolean.FALSE : joined == null ? null : (Boolean) (member != null));
    }

    /** 没有顾客资料权限的人只看得到首字，写法同配送单。 */
    static String maskedName(String name) {
        return present(name) ? name.substring(0, name.offsetByCodePoints(0, 1)) + "**" : null;
    }

    private static String contact(String raw) {
        return raw != null && raw.contains("@") ? Masks.email(raw) : Masks.phone(raw);
    }

    private static boolean user(VerifiedIdentity who) { return "USER".equals(who.kind()); }

    private static boolean guest(VerifiedIdentity who) {
        return "GUEST".equals(who.kind()) && !ReceptionIdentity.anonymous(who.reference());
    }

    private static boolean present(String text) { return text != null && !text.isBlank(); }

    private static <T> Map<String, T> inBatches(Collection<String> keys, Function<List<String>, Map<String, T>> read) {
        var distinct = keys.stream().filter(Objects::nonNull).distinct().toList();
        var result = new HashMap<String, T>();
        for (int i = 0; i < distinct.size(); i += BATCH) {
            var batch = new ArrayList<>(distinct.subList(i, Math.min(distinct.size(), i + BATCH)));
            result.putAll(quietly("名称", Map.<String, T>of(), () -> read.apply(batch)));
        }
        return result;
    }

    /** 只供显示的查询：查不到就用 fallback 并记日志。 */
    public static <T> T quietly(String what, T fallback, Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException unavailable) {
            log.warn("[beauty-names] {}暂时查不到：{}", what, unavailable.toString());
            return fallback;
        }
    }
}
