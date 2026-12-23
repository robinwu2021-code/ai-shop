package ai.neargo.shop.portal.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.ConfirmVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.MyPaymentVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyStoreVO;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValueQueryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客自己的储值：余额、流水，以及确认柜台发起的付款。 */
@Validated
@Profile("api")
@RestController
public class MpStoredValueController {

    private final StoredValueQueryService queries;
    private final StoredValuePaymentService payments;

    public MpStoredValueController(StoredValueQueryService queries, StoredValuePaymentService payments) {
        this.queries = queries;
        this.payments = payments;
    }

    /** 等我确认的；会员码页开着时每 2 秒查一次 */
    @GetMapping("/mp/stored-value/payment/list")
    public List<MyPaymentVO> payments() {
        return payments.mine(SecurityUtils.currentUserNo());
    }

    @GetMapping("/mp/stored-value/payment/get")
    public MyPaymentVO payment(@RequestParam @NotBlank @Size(max = 32) String paymentNo) {
        return payments.myPayment(SecurityUtils.currentUserNo(), paymentNo);
    }

    @PostMapping("/mp/stored-value/payment/confirm")
    public ConfirmVO confirm(@RequestBody @Valid ConfirmReq req) {
        return payments.confirm(SecurityUtils.currentUserNo(), req.paymentNo(), req.amountMinor());
    }

    @PostMapping("/mp/stored-value/payment/reject")
    public MyPaymentVO reject(@RequestBody @Valid RejectReq req) {
        return payments.reject(SecurityUtils.currentUserNo(), req.paymentNo());
    }

    @GetMapping("/mp/stored-value/store/list")
    public List<MyStoreVO> stores() {
        return queries.myStores(SecurityUtils.currentUserNo());
    }

    @GetMapping("/mp/stored-value/record/list")
    public MyRecordPageVO records(@RequestParam @NotBlank @Size(max = 32) String storeNo,
                                  @RequestParam(required = false) @Size(max = 20) String cursor,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.myRecords(SecurityUtils.currentUserNo(), storeNo, cursor, size);
    }

    @GetMapping("/mp/stored-value/record/get")
    public MyRecordVO record(@RequestParam @NotBlank @Size(max = 32) String recordNo) {
        return queries.myRecord(SecurityUtils.currentUserNo(), recordNo);
    }

    /** 金额是顾客在确认页上看到的 */
    public record ConfirmReq(@NotBlank @Size(max = 32) String paymentNo, @NotNull @Positive Long amountMinor) {
    }

    public record RejectReq(@NotBlank @Size(max = 32) String paymentNo) {
    }
}
