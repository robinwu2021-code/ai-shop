package ai.neargo.shop.marketing.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.marketing.group.GroupRequestService;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.QuoteVO;
import ai.neargo.shop.marketing.group.dto.GroupRequestVOs.RequestVO;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * B 端求团报价（[API 清单 §3.8]）。
 *
 * <p>**报价不做事前审核**（ADR-003）：这里没有任何审核环节，
 * 约束来自锁价、改价公示与毁约记录 —— 见 {@code GroupRequestServiceImpl}。
 */
@Profile("api")
@RestController
public class BizQuoteController {

    private final GroupRequestService requestService;

    public BizQuoteController(GroupRequestService requestService) {
        this.requestService = requestService;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @GetMapping("/biz/group-request/pool")
    public List<RequestVO> pool() {
        BizContext.requireMerchantNo();
        return requestService.pool();
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/group-request/{requestNo}/quote")
    public QuoteVO quote(@PathVariable String requestNo, @RequestBody QuoteReq req) {
        return requestService.quote(BizContext.requireMerchantNo(), requestNo, req.toCommand());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/quote/{quoteNo}/revise")
    public QuoteVO revise(@PathVariable String quoteNo, @RequestBody QuoteReq req) {
        return requestService.revise(BizContext.requireMerchantNo(), quoteNo, req.toCommand());
    }

    public record QuoteReq(Long unitPriceMinor, Integer minQty, String note, Integer validDays) {

        GroupRequestService.QuoteCommand toCommand() {
            return new GroupRequestService.QuoteCommand(
                    unitPriceMinor == null ? 0L : unitPriceMinor,
                    minQty == null ? 0 : minQty, note,
                    validDays == null ? 7 : validDays);
        }
    }
}
