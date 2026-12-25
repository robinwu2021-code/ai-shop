package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import java.util.List;
import java.time.LocalDate;

/** Non-cash source reporting and immutable closing evidence. Every method receives trusted platform scope. */
public interface BusinessCloseService {
    DayVO open(String entity, String store, String actor, LocalDate date, String key);
    ReportVO report(String entity, String store, String actor, PreviewReq request);
    /** 这段日期里开过营业日的各天，按日期从早到晚。 */
    List<DayClosing> closings(String entity, String store, String actor, DaysReq request);
    CloseVO preview(String entity, String store, String actor, PreviewReq request, String key);
    CloseVO get(String entity, String store, String actor, String closeNo);
    CloseVO sign(String entity, String store, String actor, SignReq request, String key);
    List<ExceptionVO> exceptions(String entity, String store, String actor, String closeNo);
    ExceptionVO proposeCarry(String entity, String store, String actor, String closeNo, String exceptionNo,
            ProposeCarryReq request, String key);
    ExceptionVO approveCarry(String entity, String store, String actor, String closeNo, String exceptionNo,
            ApproveCarryReq request, String key);
    OperationVO adjust(String entity, String store, String actor, AdjustmentReq request, String key);
    /** 这份日结关帐后补记过的，先补的在前；不带姓名。 */
    List<AdjustmentVO> adjustments(String entity, String store, String actor, String closeNo);
}
