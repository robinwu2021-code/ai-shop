package ai.neargo.shop.food.scenario;

import java.time.LocalDate;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryOutcome;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.foodclient.RemoteBusinessCloseService;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PosSales;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Standalone close transport preserves authenticated actors, versions and original command keys. */
class BusinessCloseCarryTransportTest {
    @Test void forwardsTheDaysAskedFor() {
        var api=mock(BusinessCloseInternalApi.class);
        var days=List.of(new DayClosing(LocalDate.of(2026,12,1),"OPEN",List.of()));
        var asked=new DaysReq(LocalDate.of(2026,12,1),LocalDate.of(2026,12,31));
        when(api.closings(new BusinessCloseInternalApi.ClosingsQuery("E","S","READER",asked))).thenReturn(days);
        assertThat(new RemoteBusinessCloseService(api).closings("E","S","READER",asked)).isEqualTo(days);
    }
    /** 补记的清单原样带回；找不到单的原因跨服务也认得出，不变成「请重试」。 */
    @Test void forwardsAdjustmentsAndKeepsTheMissingOrderReason() {
        var api=mock(BusinessCloseInternalApi.class);
        var service=new RemoteBusinessCloseService(api);
        var rows=List.of(new AdjustmentVO("F","C","D","S1","原因","BOSS",null,"SF2",null,"CHOSEN_BY_PROPOSER",Instant.EPOCH));
        when(api.adjustments(new BusinessCloseInternalApi.GetQuery("E","S","READER","C"))).thenReturn(rows);
        assertThat(service.adjustments("E","S","READER","C")).isEqualTo(rows);
        when(api.adjust(any())).thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR,"FOOD",422,"missing"));
        assertThatThrownBy(() -> service.adjust("E","S","BOSS",new AdjustmentReq("C","D","S9","原因","SF2"),"K"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_ADJUST_ORDER_MISSING));
    }
    @Test void forwardsTwoDistinctActorsAndOriginalVersionsWithoutInventingApproval() {
        var api=mock(BusinessCloseInternalApi.class);
        var service=new RemoteBusinessCloseService(api);
        var proposed=new ProposeCarryReq(3L,"OWNER","NEXT","Recover original sync intent");
        var approved=new ApproveCarryReq(4L);
        var pending=new ExceptionVO("X","C","SYNC","B","ASSIGNED","OWNER","NEXT","Reason",
                "MAKER",null,null,null,4L,null,null,null);
        var carried=new ExceptionVO("X","C","SYNC","B","CARRIED","OWNER","NEXT","Reason",
                "MAKER","CHECKER",LocalDateTime.of(2026,10,24,0,0),"LOCAL_NONPAY:APP",5L,null,null,null);
        when(api.proposeCarry(any())).thenReturn(pending);
        when(api.approveCarry(any())).thenReturn(carried);
        when(api.exceptions(any())).thenReturn(List.of(carried));
        assertThat(service.proposeCarry("E","S","MAKER","C","X",proposed,"P")).isEqualTo(pending);
        assertThat(service.approveCarry("E","S","CHECKER","C","X",approved,"A")).isEqualTo(carried);
        assertThat(service.exceptions("E","S","READER","C")).containsExactly(carried);
        verify(api).proposeCarry(new BusinessCloseInternalApi.ProposeCarryCommand(
                "E","S","MAKER","C","X",proposed,"P"));
        verify(api).approveCarry(new BusinessCloseInternalApi.ApproveCarryCommand(
                "E","S","CHECKER","C","X",approved,"A"));
        verify(api).exceptions(new BusinessCloseInternalApi.GetQuery("E","S","READER","C"));
    }
    /** 能当负责人的名单要跟着预览送过去，那边才知道哪些提案还算数 */
    @Test void previewCarriesTheStaffWhoCanStillOwnACarry() {
        var api=mock(BusinessCloseInternalApi.class);
        var asked=new PreviewReq(LocalDate.of(2026,12,1),"TWD");
        new RemoteBusinessCloseService(api).preview("E","S","MAKER",asked,Set.of("SF2"),"K");
        verify(api).preview(new BusinessCloseInternalApi.PreviewCommand("E","S","MAKER",asked,List.of("SF2"),"K"));
    }
    /** 收银另收读不到时回明确的 null，跨服务传一趟还是读不到，不变成 0、也不变成没有这一栏 */
    @Test void unreadableCounterSalesStayUnreadableAcrossServices() {
        var json=new ObjectMapper();
        var empty=json.readValue("""
                {"batchCount":0,"settlementAttemptCount":0,"requestedDueMinor":0,"returnCount":0,
                 "issues":[],"currencies":[]}""",ReportVO.class);
        assertThat(empty.posSales()).as("签核快照里没有这一栏").isNull();
        assertThat(json.writeValueAsString(empty)).doesNotContain("posSales");
        var unreadable=json.writeValueAsString(empty.withPosSales(null));
        assertThat(unreadable).contains("\"posSales\":null");
        assertThat(json.writeValueAsString(json.readValue(unreadable,ReportVO.class).withNames(Map.of())))
                .contains("\"posSales\":null");
        var none=json.writeValueAsString(empty.withPosSales(new PosSales(0,0,0)));
        assertThat(json.readValue(none,ReportVO.class).posSales()).contains(new PosSales(0,0,0));
        assertThat(none).contains("\"posSales\":{\"count\":0,\"collectedMinor\":0,\"refundedMinor\":0}");
    }
    /** 旧的那份上提出、同意：跨服务也说得出要重新预览 */
    @Test void keepsTheOutdatedCloseReason() {
        var api=mock(BusinessCloseInternalApi.class);
        when(api.approveCarry(any())).thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR,"FOOD",412,"old"));
        assertThatThrownBy(() -> new RemoteBusinessCloseService(api)
                .approveCarry("E","S","CHECKER","C","X",new ApproveCarryReq(4L),"A"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_DAY_CHANGED));
    }
    /** 看全店还是只看自己的、查不到的，经内部请求都一样 */
    @Test void forwardsTheOpenItemsAndTheRecheck() {
        var api=mock(BusinessCloseInternalApi.class);
        var service=new RemoteBusinessCloseService(api);
        var list=new CarryList(false,List.of());
        var answer=new CarryCheck(true,true,CarryOutcome.SENT,"ACCEPTED",null);
        when(api.openCarries(new BusinessCloseInternalApi.CarriesQuery("E","S","SF2",false))).thenReturn(list);
        when(api.checkCarry(new BusinessCloseInternalApi.CheckCarryCommand("E","S","SF2",false,"X"))).thenReturn(answer);
        when(api.checkCarry(new BusinessCloseInternalApi.CheckCarryCommand("E","S","SF3",false,"X")))
                .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR,"FOOD",404,"missing"));
        assertThat(service.openCarries("E","S","SF2",false)).isEqualTo(list);
        assertThat(service.checkCarry("E","S","SF2",false,"X")).isEqualTo(answer);
        assertThatThrownBy(() -> service.checkCarry("E","S","SF3",false,"X"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
    /** 提的人自己来批：跨服务也认得出原因，不变成「请刷新」。 */
    @Test void keepsTheSamePersonReason() {
        var api=mock(BusinessCloseInternalApi.class);
        when(api.approveCarry(any())).thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR,"FOOD",424,"same"));
        assertThatThrownBy(() -> new RemoteBusinessCloseService(api)
                .approveCarry("E","S","MAKER","C","X",new ApproveCarryReq(4L),"A"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_CARRY_SAME_PERSON));
    }
}
