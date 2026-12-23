package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordPageVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordVO;
import ai.neargo.shop.storedvalue.service.StoredValueQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本店顾客的储值余额与流水。 */
@Validated
@Profile("api")
@RestController
public class BizStoredValueAccountController {

    private final StoredValueQueryService queries;

    public BizStoredValueAccountController(StoredValueQueryService queries) {
        this.queries = queries;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_ACCOUNT_READ + "')")
    @GetMapping("/biz/stored-value/account/list")
    public AccountPageVO accounts(@RequestParam(required = false) @Pattern(regexp = "\\d{4}|") String phoneTail,
                                  @RequestParam(required = false) @Size(max = 20) String cursor,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.accounts(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), phoneTail, cursor, size);
    }

    /** 三选一：账户号、会员码解析出的引用、会员号 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_ACCOUNT_READ + "')")
    @GetMapping("/biz/stored-value/account/get")
    public AccountVO account(@RequestParam(required = false) @Size(max = 32) String accountNo,
                             @RequestParam(required = false) @Size(max = 512) String customerRef,
                             @RequestParam(required = false) @Size(max = 32) String memberNo) {
        String entityNo = BizContext.requireMerchantNo(), storeNo = BizContext.requireStoreNo();
        return accountNo != null && !accountNo.isBlank() ? queries.account(entityNo, storeNo, accountNo)
                : queries.accountOf(entityNo, storeNo, SecurityUtils.currentUserNo(), customerRef, memberNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_ACCOUNT_READ + "')")
    @GetMapping("/biz/stored-value/record/list")
    public RecordPageVO records(@RequestParam @NotBlank @Size(max = 32) String accountNo,
                                @RequestParam(required = false) @Size(max = 20) String cursor,
                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.records(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), accountNo, cursor, size);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.SV_ACCOUNT_READ + "')")
    @GetMapping("/biz/stored-value/record/get")
    public RecordVO record(@RequestParam @NotBlank @Size(max = 32) String recordNo) {
        return queries.record(BizContext.requireMerchantNo(), BizContext.requireStoreNo(), recordNo);
    }
}
