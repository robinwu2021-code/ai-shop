package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.ClosingsQuery;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import java.util.List;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.OpenCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.ReportQuery;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.PreviewCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.GetQuery;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.SignCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.AdjustCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.CarriesQuery;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.CheckCarryCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.ProposeCarryCommand;
import ai.neargo.shop.food.spi.BusinessCloseInternalApi.ApproveCarryCommand;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Original internal security chain authenticates service calls before scope revalidation. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {
        @On(status = 412, codes = ErrorCode.FOOD_DAY_CHANGED),
        @On(status = 422, codes = ErrorCode.FOOD_ADJUST_ORDER_MISSING),
        @On(status = 423, codes = ErrorCode.FOOD_DAY_UNRESOLVED),
        @On(status = 424, codes = ErrorCode.FOOD_CARRY_SAME_PERSON),
        @On(status = 425, codes = ErrorCode.FOOD_DAY_NOT_ENDED),
        @On(status = 428, codes = ErrorCode.FOOD_DAY_UNCOLLECTED)})
public class InternalBusinessCloseController {
    private final BusinessCloseService service;
    public InternalBusinessCloseController(BusinessCloseService service) { this.service=service; }
    @PostMapping("/internal/food/business-close/open")
    public DayVO open(@Valid @RequestBody OpenCommand c) {
        return service.open(c.entity(),c.store(),c.actor(),c.date(),c.key());
    }
    @PostMapping("/internal/food/business-close/report")
    public ReportVO report(@Valid @RequestBody ReportQuery c) {
        return service.report(c.entity(),c.store(),c.actor(),c.request());
    }
    @PostMapping("/internal/food/business-close/closings")
    public List<DayClosing> closings(@Valid @RequestBody ClosingsQuery c) {
        return service.closings(c.entity(),c.store(),c.actor(),c.request());
    }
    @PostMapping("/internal/food/business-close/preview")
    public CloseVO preview(@Valid @RequestBody PreviewCommand c) {
        return service.preview(c.entity(),c.store(),c.actor(),c.request(),c.carryOwners(),c.key());
    }
    @PostMapping("/internal/food/business-close/get")
    public CloseVO get(@Valid @RequestBody GetQuery c) {
        return service.get(c.entity(),c.store(),c.actor(),c.closeNo());
    }
    @PostMapping("/internal/food/business-close/sign")
    public CloseVO sign(@Valid @RequestBody SignCommand c) {
        return service.sign(c.entity(),c.store(),c.actor(),c.request(),c.key());
    }
    @PostMapping("/internal/food/business-close/adjust")
    public OperationVO adjust(@Valid @RequestBody AdjustCommand c) {
        return service.adjust(c.entity(),c.store(),c.actor(),c.request(),c.key());
    }

    @PostMapping("/internal/food/business-close/adjustments")
    public List<AdjustmentVO> adjustments(@Valid @RequestBody GetQuery c) {
        return service.adjustments(c.entity(),c.store(),c.actor(),c.closeNo());
    }

    @PostMapping("/internal/food/business-close/exceptions")
    public List<ExceptionVO> exceptions(@Valid @RequestBody GetQuery c) {
        return service.exceptions(c.entity(),c.store(),c.actor(),c.closeNo());
    }
    @PostMapping("/internal/food/business-close/propose-carry")
    public ExceptionVO proposeCarry(@Valid @RequestBody ProposeCarryCommand c) {
        return service.proposeCarry(c.entity(),c.store(),c.actor(),c.closeNo(),c.exceptionNo(),c.request(),c.key());
    }
    @PostMapping("/internal/food/business-close/approve-carry")
    public ExceptionVO approveCarry(@Valid @RequestBody ApproveCarryCommand c) {
        return service.approveCarry(c.entity(),c.store(),c.actor(),c.closeNo(),c.exceptionNo(),c.request(),c.key());
    }

    @PostMapping("/internal/food/business-close/open-carries")
    public CarryList openCarries(@Valid @RequestBody CarriesQuery c) {
        return service.openCarries(c.entity(),c.store(),c.actor(),c.all());
    }
    @PostMapping("/internal/food/business-close/check-carry")
    public CarryCheck checkCarry(@Valid @RequestBody CheckCarryCommand c) {
        return service.checkCarry(c.entity(),c.store(),c.actor(),c.all(),c.exceptionNo());
    }
}
