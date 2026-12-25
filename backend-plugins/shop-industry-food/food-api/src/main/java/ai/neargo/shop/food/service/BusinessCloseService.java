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
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import java.util.List;
import java.time.LocalDate;
import java.util.Collection;

/** Non-cash source reporting and immutable closing evidence. Every method receives trusted platform scope. */
public interface BusinessCloseService {
    DayVO open(String entity, String store, String actor, LocalDate date, String key);
    ReportVO report(String entity, String store, String actor, PreviewReq request);
    /** 这段日期里开过营业日的各天，按日期从早到晚。 */
    List<DayClosing> closings(String entity, String store, String actor, DaysReq request);
    /**
     * 内容没变、上面的结转提案都还算数，就回最新那份；否则另建一份，还算数的提案与同意带过去。
     *
     * @param carryOwners 现在能当结转负责人的员工编号；负责人不在里面的提案不再算数
     */
    CloseVO preview(String entity, String store, String actor, PreviewReq request, Collection<String> carryOwners,
            String key);
    CloseVO get(String entity, String store, String actor, String closeNo);
    CloseVO sign(String entity, String store, String actor, SignReq request, String key);
    List<ExceptionVO> exceptions(String entity, String store, String actor, String closeNo);
    ExceptionVO proposeCarry(String entity, String store, String actor, String closeNo, String exceptionNo,
            ProposeCarryReq request, String key);
    ExceptionVO approveCarry(String entity, String store, String actor, String closeNo, String exceptionNo,
            ApproveCarryReq request, String key);
    /**
     * 留到后面、还没办完的，先发生的在前；不带姓名。
     *
     * @param all 看全店的，还是只看负责人是 {@code actor} 的
     */
    CarryList openCarries(String entity, String store, String actor, boolean all);
    /** 再查一次。办完了的照样回结果；不存在的、没有 {@code all} 又不是自己负责的，都是找不到。 */
    CarryCheck checkCarry(String entity, String store, String actor, boolean all, String exceptionNo);
    OperationVO adjust(String entity, String store, String actor, AdjustmentReq request, String key);
    /** 这份日结关帐后补记过的，先补的在前；不带姓名。 */
    List<AdjustmentVO> adjustments(String entity, String store, String actor, String closeNo);
}
