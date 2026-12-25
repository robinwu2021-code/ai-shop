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
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.foodclient.RemoteBusinessCloseService;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Standalone close transport preserves authenticated actors, versions and original command keys. */
class BusinessCloseCarryTransportTest {
    @Test void forwardsTheDaysAskedFor() {
        var api=mock(BusinessCloseInternalApi.class);
        var days=List.of(new DayClosing(LocalDate.of(2026,12,1),"OPEN",List.of()));
        var asked=new DaysReq(LocalDate.of(2026,12,1),LocalDate.of(2026,12,31));
        when(api.closings(new BusinessCloseInternalApi.ClosingsQuery("E","S","READER",asked))).thenReturn(days);
        assertThat(new RemoteBusinessCloseService(api).closings("E","S","READER",asked)).isEqualTo(days);
    }
    @Test void forwardsTwoDistinctActorsAndOriginalVersionsWithoutInventingApproval() {
        var api=mock(BusinessCloseInternalApi.class);
        var service=new RemoteBusinessCloseService(api);
        var proposed=new ProposeCarryReq(3L,"OWNER","NEXT","Recover original sync intent");
        var approved=new ApproveCarryReq(4L);
        var pending=new ExceptionVO("X","C","SYNC","B","ASSIGNED","OWNER","NEXT","Reason",
                "MAKER",null,null,null,4L);
        var carried=new ExceptionVO("X","C","SYNC","B","CARRIED","OWNER","NEXT","Reason",
                "MAKER","CHECKER",LocalDateTime.of(2026,10,24,0,0),"LOCAL_NONPAY:APP",5L);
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
