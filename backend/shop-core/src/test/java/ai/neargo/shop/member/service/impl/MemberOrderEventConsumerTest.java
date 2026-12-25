package ai.neargo.shop.member.service.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.spi.user.PersonPort;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import ai.neargo.shop.member.entity.MbrMember;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MemberOrderEventConsumerTest {

    private final MemberService members = mock(MemberService.class);
    private final PersonPort persons = mock(PersonPort.class);
    private final MemberOrderEventConsumer consumer = new MemberOrderEventConsumer(members, persons, new ObjectMapper());

    @Test
    @DisplayName("AC5 退款事件：先补计付清，再冲减")
    void refundCountsThePaymentFirst() {
        when(persons.findByUser("U1")).thenReturn(Optional.of(new PersonPort.PersonView("P1", "0001", "U1", "138****0001")));
        consumer.consume(MemberOrderEventConsumer.AFTER_SALE_REFUNDED, """
                {"afterSaleNo":"AS1","subOrderNo":"SO1","userNo":"U1","refundMinor":300,"entityNo":"E1","storeNo":"S1",
                 "full":true,"currency":"CNY","payAmount":900,"paidAt":77}""");
        var order = inOrder(members);
        order.verify(members).onOrderPaid("SO1", "U1", "P1", "E1", "S1", 900, 77);
        order.verify(members).onOrderRefunded("AS1", "SO1", "E1", 300, true);
    }

    @Test
    @DisplayName("升级前排队的事件缺新字段：售后退款跳过，门店退款照常冲减、不补计付清")
    void oldPayloadsAreTolerated() {
        consumer.consume(MemberOrderEventConsumer.AFTER_SALE_REFUNDED,
                "{\"afterSaleNo\":\"AS1\",\"subOrderNo\":\"SO1\",\"userNo\":\"U1\",\"refundMinor\":300}");
        verifyNoInteractions(members);
        consumer.consume(MemberOrderEventConsumer.STORE_REFUNDED,
                "{\"storeOrderNo\":\"SO2\",\"entityNo\":\"E1\",\"refundNo\":\"RF1\",\"refundMinor\":300,\"full\":false}");
        verify(members).onOrderRefunded("RF1", "SO2", "E1", 300, false);
        verifyNoMoreInteractions(members);
    }

    @Test
    @DisplayName("没有顾客账号的会员：退款事件按会员号认人，先补计付清再冲减；会员已删的跳过计数")
    void memberWithoutAccountIsFoundByNumber() {
        var member = new MbrMember();
        member.setPersonNo("P2");
        when(members.findByNo("E1", "M2")).thenReturn(Optional.of(member));
        String payload = """
                {"storeOrderNo":"SO4","refundNo":"RF4","memberNo":"%s","refundMinor":900,"entityNo":"E1","storeNo":"S1",
                 "full":true,"payAmount":900,"paidAt":77}""";
        consumer.consume(MemberOrderEventConsumer.STORE_REFUNDED, payload.formatted("M2"));
        var order = inOrder(members);
        order.verify(members).onOrderPaid("SO4", null, "P2", "E1", "S1", 900, 77);
        order.verify(members).onOrderRefunded("RF4", "SO4", "E1", 900, true);

        when(members.findByNo("E1", "GONE")).thenReturn(Optional.empty());
        consumer.consume(MemberOrderEventConsumer.STORE_REFUNDED, payload.formatted("GONE"));
        verify(members).onOrderPaid(any(), any(), any(), any(), any(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("AC6 没有人档：不入会，不报错")
    void unboundBuyerIsSkipped() {
        when(persons.findByUser(any())).thenReturn(Optional.empty());
        consumer.consume(MemberOrderEventConsumer.PAID, """
                {"storeOrderNo":"SO3","userNo":"U9","entityNo":"E1","storeNo":"S1","payAmount":900,"paidAt":77}""");
        verifyNoInteractions(members);
    }
}
