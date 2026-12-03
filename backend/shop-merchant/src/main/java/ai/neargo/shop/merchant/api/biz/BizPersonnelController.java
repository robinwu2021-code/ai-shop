package ai.neargo.shop.merchant.api.biz;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.auth.StoreRequestScopeValidator;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.merchant.dto.AssignPersonnelReq;
import ai.neargo.shop.merchant.dto.ChangePersonnelStatusReq;
import ai.neargo.shop.merchant.dto.CreatePersonnelReq;
import ai.neargo.shop.merchant.dto.LinkPersonnelAccountReq;
import ai.neargo.shop.merchant.dto.PersonnelAccountLinkVO;
import ai.neargo.shop.merchant.dto.PersonnelAssignmentVO;
import ai.neargo.shop.merchant.dto.PersonnelChangeVO;
import ai.neargo.shop.merchant.dto.PersonnelQuery;
import ai.neargo.shop.merchant.dto.PersonnelVO;
import ai.neargo.shop.merchant.service.PersonnelService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Current-store authorization protects personnel maintenance; a business position never grants login rights. */
@RestController
@Validated
@Profile("api")
@RequestMapping("/biz/personnel")
public class BizPersonnelController {
    /** 人员号：非空、首尾不带空白或控制字符（与原服务层 trim 口径一致） */
    private static final String PERSONNEL_NO = "(?s)[^\\x00-\\x20](.*[^\\x00-\\x20])?";
    private final PersonnelService service;
    private final StoreDirectoryPort stores;
    public BizPersonnelController(PersonnelService service, StoreDirectoryPort stores) {
        this.service = service;
        this.stores = stores;
    }
    /** Internal personnel data is not a publicly enumerable staff directory. */
    @GetMapping
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PageData<PersonnelVO> listPersonnel(@Valid @ModelAttribute PersonnelQuery query,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        requireStore(requestedStore, false);
        return service.listPersonnel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), query);
    }
    /** Initial employment and a canonical STAFF identity commit together without manufacturing a login. */
    @PostMapping
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelVO createPersonnel(@Valid @RequestBody CreatePersonnelReq request,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        requireStore(requestedStore, false);
        return service.createPersonnel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), request, key);
    }
    /** 任职资格（门店、职位、技能）：body {@code {personnelNo, expectedRevision, …}}。 */
    @PostMapping("/assignments")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelAssignmentVO assignPersonnel(@Valid @RequestBody PersonnelTarget<AssignPersonnelReq> request,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return assign(request.getPersonnelNo(), request.getBody(), key, requestedStore);
    }
    /** 绑定登录账号（仅店主）：body {@code {personnelNo, expectedRevision, accountNo}}。 */
    @PostMapping("/account-links")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelAccountLinkVO linkPersonnelAccount(@Valid @RequestBody PersonnelTarget<LinkPersonnelAccountReq> request,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return link(request.getPersonnelNo(), request.getBody(), key, requestedStore);
    }
    /** 停用 / 离职（仅店主，影响所有门店与绑定账号）：body {@code {personnelNo, expectedRevision, status, reason?}}。 */
    @PostMapping("/status-changes")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelChangeVO changePersonnelStatus(@Valid @RequestBody PersonnelTarget<ChangePersonnelStatusReq> request,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return changeStatus(request.getPersonnelNo(), request.getBody(), key, requestedStore);
    }

    // ---- 旧路径（编号在路径里），弃用：pocket 旧版与 ai-shop-bapp 切换后删

    @Deprecated
    @PostMapping("/{personnelNo}/assignments")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelAssignmentVO legacyAssignPersonnel(@PathVariable @Size(max = 32) @Pattern(regexp = PERSONNEL_NO) String personnelNo,
            @Valid @RequestBody AssignPersonnelReq request, @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return assign(personnelNo, request, key, requestedStore);
    }
    @Deprecated
    @PostMapping("/{personnelNo}/account-links")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelAccountLinkVO legacyLinkPersonnelAccount(@PathVariable @Size(max = 32) @Pattern(regexp = PERSONNEL_NO) String personnelNo,
            @Valid @RequestBody LinkPersonnelAccountReq request, @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return link(personnelNo, request, key, requestedStore);
    }
    @Deprecated
    @PostMapping("/{personnelNo}/status-changes")
    @PreAuthorize("@perm.canBiz('biz:store:admin')")
    public PersonnelChangeVO legacyChangePersonnelStatus(@PathVariable @Size(max = 32) @Pattern(regexp = PERSONNEL_NO) String personnelNo,
            @Valid @RequestBody ChangePersonnelStatusReq request, @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = BizContextFilter.STORE_HEADER, required = false) String requestedStore) {
        return changeStatus(personnelNo, request, key, requestedStore);
    }

    /** Employment qualifications remain business facts, separate from existing account roles. */
    private PersonnelAssignmentVO assign(String personnelNo, AssignPersonnelReq request, String key, String requestedStore) {
        requireStore(requestedStore, false);
        return service.assignPersonnel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), personnelNo, request, key);
    }
    /** Entity-wide identity binding requires the owner, even when store management is delegated later. */
    private PersonnelAccountLinkVO link(String personnelNo, LinkPersonnelAccountReq request, String key, String requestedStore) {
        requireStore(requestedStore, true);
        return service.linkPersonnelAccount(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), personnelNo, request, key);
    }
    /** Suspension affects every store and the linked login; it cannot be delegated through one store grant. */
    private PersonnelChangeVO changeStatus(String personnelNo, ChangePersonnelStatusReq request, String key, String requestedStore) {
        requireStore(requestedStore, true);
        return service.changePersonnelStatus(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), personnelNo, request, key);
    }
    private void requireStore(String requestedStore, boolean ownerOnly) {
        var context = BizContext.current();
        if (ownerOnly && !context.owner()) { throw BizException.of(ErrorCode.FORBIDDEN); }
        String entity = BizContext.requireMerchantNo();
        String store = BizContext.requireStoreNo();
        var card = stores.cards(List.of(store)).get(store);
        if (card == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        StoreRequestScopeValidator.requireStoreTarget(entity, store, card.entityNo(), card.storeNo(),
                requestedStore, context.storeNos());
    }

    /** 无编号路径的写请求体（09-API设计 §0.6）：{@code personnelNo} 与原请求字段平铺在同一层 JSON。 */
    public static final class PersonnelTarget<B> {
        @Size(max = 32) @Pattern(regexp = PERSONNEL_NO) @NotNull private String personnelNo;
        @Valid @JsonUnwrapped private B body;
        public String getPersonnelNo() { return personnelNo; }
        public B getBody() { return body; }
    }
}
