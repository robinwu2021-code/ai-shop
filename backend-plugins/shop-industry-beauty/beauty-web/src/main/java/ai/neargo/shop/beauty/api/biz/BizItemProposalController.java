package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.CreateItemProposalReq;
import ai.neargo.shop.beauty.dto.ItemProposalReq;
import ai.neargo.shop.beauty.dto.ItemProposalVO;
import ai.neargo.shop.beauty.service.ItemProposalService;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 店员请顾客确认加项（TDD-美业顾客自助付款与加项确认 §2.6）；主体与门店取自登录身份，权限在服务层判。 */
@RestController
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty/item-proposal")
public class BizItemProposalController {
    private final ObjectProvider<ItemProposalService> proposals;
    private final ObjectProvider<StoreDirectoryPort> directories;

    public BizItemProposalController(ObjectProvider<ItemProposalService> proposals,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.proposals = proposals;
        this.directories = directories;
    }

    @PostMapping("/create")
    public ItemProposalVO create(@Valid @RequestBody CreateItemProposalReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128) @Pattern(regexp = BookingStoreScope.KEY)
                    String idempotencyKey,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return proposals().create(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** 不收防重键：重复收回回同一条。 */
    @PostMapping("/withdraw")
    public ItemProposalVO withdraw(@Valid @RequestBody ItemProposalReq req,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return proposals().withdraw(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.proposalNo());
    }

    /** 这张服务单发起过的，从新到旧。 */
    @GetMapping("/list")
    public List<ItemProposalVO> list(@RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return proposals().list(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 美业单独部署时网关这边没有它，回「暂时不可用」。 */
    private ItemProposalService proposals() {
        var service = proposals.getIfAvailable();
        if (service == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        return service;
    }
}
