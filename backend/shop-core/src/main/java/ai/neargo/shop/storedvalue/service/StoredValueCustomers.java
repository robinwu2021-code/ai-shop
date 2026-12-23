package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.member.CustomerIdentityPort.ReferenceQuery;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.user.PersonPort;
import org.springframework.stereotype.Component;

/** 柜台上的顾客是谁：扫会员码得到的引用，或按手机号查到的会员号。账户记在人档上。 */
@Component
public class StoredValueCustomers {

    private static final String TENANT = "MAIN";

    private final CustomerIdentityPort identities;
    private final PosSaleMemberPort members;
    private final PersonPort people;

    StoredValueCustomers(CustomerIdentityPort identities, PosSaleMemberPort members, PersonPort people) {
        this.identities = identities;
        this.members = members;
        this.people = people;
    }

    /**
     * @param customerRef 会员码解析出来的引用，只认解析它的那个店员
     * @param memberNo    会员号；与 {@code customerRef} 只能给一个
     * @return 人档号。没绑手机号的人没有人档，报 {@link ErrorCode#SV_CUSTOMER_UNBOUND}
     */
    public String require(String entityNo, String storeNo, String actorNo, String customerRef, String memberNo) {
        boolean byRef = customerRef != null && !customerRef.isBlank();
        if (byRef == (memberNo != null && !memberNo.isBlank())) throw BizException.of(ErrorCode.BAD_REQUEST);
        String person = byRef ? identities.resolveReference(new EntitlementContext(TENANT, actorNo, "stored-value",
                StoredValueDigests.hash(customerRef)), new ReferenceQuery(entityNo, storeNo, customerRef)).customerNo()
                : members.requirePerson(TENANT, entityNo, storeNo, memberNo);
        return people.find(person).orElseThrow(() -> BizException.of(ErrorCode.SV_CUSTOMER_UNBOUND)).personNo();
    }
}
