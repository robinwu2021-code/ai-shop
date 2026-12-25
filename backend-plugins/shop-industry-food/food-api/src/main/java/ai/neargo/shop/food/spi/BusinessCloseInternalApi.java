package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import java.util.List;
import ai.neargo.shop.food.dto.OperationVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** Service-token authenticated platform scope; never accepts identity coordinates from public JSON. */
public interface BusinessCloseInternalApi {
    @PostExchange("/internal/food/business-close/open")
    DayVO open(@RequestBody OpenCommand command);
    @PostExchange("/internal/food/business-close/report")
    ReportVO report(@RequestBody ReportQuery command);
    @PostExchange("/internal/food/business-close/closings")
    List<DayClosing> closings(@RequestBody ClosingsQuery command);
    @PostExchange("/internal/food/business-close/preview")
    CloseVO preview(@RequestBody PreviewCommand command);
    @PostExchange("/internal/food/business-close/get")
    CloseVO get(@RequestBody GetQuery command);
    @PostExchange("/internal/food/business-close/sign")
    CloseVO sign(@RequestBody SignCommand command);
    @PostExchange("/internal/food/business-close/adjust")
    OperationVO adjust(@RequestBody AdjustCommand command);
    @PostExchange("/internal/food/business-close/adjustments")
    List<AdjustmentVO> adjustments(@RequestBody GetQuery command);

    @PostExchange("/internal/food/business-close/exceptions")
    List<ExceptionVO> exceptions(@RequestBody GetQuery command);
    @PostExchange("/internal/food/business-close/propose-carry")
    ExceptionVO proposeCarry(@RequestBody ProposeCarryCommand command);
    @PostExchange("/internal/food/business-close/approve-carry")
    ExceptionVO approveCarry(@RequestBody ApproveCarryCommand command);

    @PostExchange("/internal/food/business-close/open-carries")
    CarryList openCarries(@RequestBody CarriesQuery command);
    @PostExchange("/internal/food/business-close/check-carry")
    CarryCheck checkCarry(@RequestBody CheckCarryCommand command);

    record CarriesQuery(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, boolean all) { }
    record CheckCarryCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, boolean all, @NotBlank @Size(max=32) String exceptionNo) { }
    record ProposeCarryCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotBlank @Size(max=32) String closeNo,
            @NotBlank @Size(max=32) String exceptionNo, @NotNull @Valid ProposeCarryReq request,
            @NotBlank @Size(max=128) String key) { }
    record ApproveCarryCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotBlank @Size(max=32) String closeNo,
            @NotBlank @Size(max=32) String exceptionNo, @NotNull @Valid ApproveCarryReq request,
            @NotBlank @Size(max=128) String key) { }
    record OpenCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull LocalDate date,
            @NotBlank @Size(max=128) String key) { }
    record ReportQuery(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull @Valid PreviewReq request) { }
    record ClosingsQuery(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull @Valid DaysReq request) { }
    record PreviewCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull @Valid PreviewReq request,
            @NotNull List<String> carryOwners,
            @NotBlank @Size(max=128) String key) { }
    record GetQuery(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotBlank @Size(max=32) String closeNo) { }
    record SignCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull @Valid SignReq request,
            @NotBlank @Size(max=128) String key) { }
    record AdjustCommand(@NotBlank @Size(max=32) String entity, @NotBlank @Size(max=32) String store,
            @NotBlank @Size(max=32) String actor, @NotNull @Valid AdjustmentReq request,
            @NotBlank @Size(max=128) String key) { }
}
