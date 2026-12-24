package ai.neargo.shop.member.service.impl;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.member.entity.MbrMember;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.user.PersonPort;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 会员的单数、消费、分层和触达成单，只从这里更新（TDD-会员消费接付清与退款事件）：线上、柜台、餐饮、美业付清都发
 * {@code STORE_ORDER_PAID}，门店退款发 {@code STORE_ORDER_REFUNDED}，线上售后退款发 {@code AFTER_SALE_REFUNDED}。
 *
 * <p>退款可能先于付清被处理，所以先按退款事件里的付清信息计上这一单，再冲减；计过的会跳过。
 */
@Component
public class MemberOrderEventConsumer extends PayloadOutboxConsumer {
    static final String PAID = "STORE_ORDER_PAID";
    static final String STORE_REFUNDED = "STORE_ORDER_REFUNDED";
    static final String AFTER_SALE_REFUNDED = "AFTER_SALE_REFUNDED";
    private static final Set<String> TYPES = Set.of(PAID, STORE_REFUNDED, AFTER_SALE_REFUNDED);

    private final MemberService members;
    private final PersonPort persons;
    private final ObjectMapper json;

    public MemberOrderEventConsumer(MemberService members, PersonPort persons, ObjectMapper json) {
        this.members = members;
        this.persons = persons;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "member-order-spend";
    }

    @Override
    public Set<String> eventTypes() {
        return TYPES;
    }

    @Override
    public boolean supports(String eventType) {
        return TYPES.contains(eventType);
    }

    @Override
    protected void consume(String eventType, String payload) {
        JsonNode event = json.readTree(payload);
        String entityNo = text(event, "entityNo");
        if (entityNo == null) {
            return;   // 升级前排队的售后退款事件没有这个字段
        }
        boolean afterSale = AFTER_SALE_REFUNDED.equals(eventType);
        String orderNo = text(event, afterSale ? "subOrderNo" : "storeOrderNo");
        countPaid(event, orderNo, entityNo);
        if (!PAID.equals(eventType)) {
            members.onOrderRefunded(text(event, afterSale ? "afterSaleNo" : "refundNo"), orderNo, entityNo,
                    event.path("refundMinor").asLong(), event.path("full").asBoolean());
        }
    }

    /** 散客没有顾客号，没绑手机号的没有人档：都不入会。选了会员但他没有顾客账号的，按会员号认 */
    private void countPaid(JsonNode event, String orderNo, String entityNo) {
        String userNo = text(event, "userNo");
        long paidAt = event.path("paidAt").asLong(0);
        String memberNo = text(event, "memberNo");
        if (paidAt == 0 || userNo == null && memberNo == null) {
            return;
        }
        var person = userNo != null ? persons.findByUser(userNo).map(PersonPort.PersonView::personNo)
                : members.findByNo(entityNo, memberNo).map(MbrMember::getPersonNo);
        person.ifPresent(personNo -> members.onOrderPaid(orderNo, userNo, personNo, entityNo,
                text(event, "storeNo"), event.path("payAmount").asLong(), paidAt));
    }

    private static String text(JsonNode event, String field) {
        return event.path(field).asString(null);
    }
}
