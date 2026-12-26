package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Phones;
import ai.neargo.shop.merchant.dto.EntityStoresVO;
import ai.neargo.shop.merchant.dto.EntityVO;
import ai.neargo.shop.merchant.dto.LegalForms;
import ai.neargo.shop.merchant.service.EntityCreationService;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import ai.neargo.shop.merchantbridge.EntityCreationProfileInitializer;
import ai.neargo.shop.merchantbridge.EntityReviewAssembler;
import ai.neargo.shop.spi.pay.CollectingAccountPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 证照（多证照 · 线 B · B2）：<b>一个老板名下不止一张营业执照</b>时，
 * 「我一共有哪几张」「每张下面有哪几家店」只能从这里问。
 *
 * <p><b>本控制器故意不吃 {@code BizContext.merchantNo}</b> —— 那是「当前这一张证照」，
 * 而这里问的正是「当前之外还有哪几张」。范围一律由 {@code SecurityUtils.currentUserNo()}
 * 的成员行划定，见 {@link MerchantEntityService}。
 *
 * <p><b>为什么不并进 {@code BizMerchantController}</b>：那个已经十七个依赖，
 * 且它的每个方法都在当前证照范围内查；把「跨证照」混进去，
 * 下一个人很难看出哪些方法吃 BizContext、哪些不吃 —— 而这正是会漏数据的那个区别。
 */
@Profile("api")
@RestController
@Validated
public class BizEntityController {

    private final MerchantEntityService entityService;
    private final EntityReviewAssembler reviews;
    private final EntityCreationService creations;
    private final ObjectProvider<EntityCreationProfileInitializer> initializer;
    private final CollectingAccountPort collecting;

    public BizEntityController(MerchantEntityService entityService, EntityReviewAssembler reviews,
                               EntityCreationService creations, ObjectProvider<EntityCreationProfileInitializer> initializer,
                               CollectingAccountPort collecting) {
        this.entityService = entityService;
        this.reviews = reviews;
        this.creations = creations;
        this.initializer = initializer;
        this.collecting = collecting;
    }

    /** taxNo is required except for a natural person, who has none (checked in {@link #create}). */
    public record InitialProfile(@Pattern(regexp="[0-9]{8}")String taxNo,
        @NotBlank @Size(max=64)String contactName,@NotBlank @Pattern(regexp=Phones.TW_LOCAL_MOBILE)String contactMobile,
        @NotBlank @Email @Size(max=128)String contactEmail) {
        public Map<String,String> fields(){
            var f=new java.util.LinkedHashMap<String,String>();
            if(taxNo!=null)f.put("taxNo",taxNo);
            f.put("contactName",contactName);f.put("contactMobile",contactMobile);f.put("contactEmail",contactEmail);
            return Map.copyOf(f);
        }
        @Override public String toString(){return "InitialProfile[REDACTED]";}
    }
    public record CreateEntityReq(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo,
                                  @NotBlank @Size(max=64) String name, @Pattern(regexp=LegalForms.WRITABLE) String legalForm,
                                  @Valid InitialProfile profileFields) {}

    /** Creates a pending platform entity for the personal account without selecting or creating a store. */
    @PostMapping("/biz/entities")
    @PreAuthorize("@perm.merchantAccount()")
    public EntityCreationService.Result create(@Valid @RequestBody CreateEntityReq req) {
        boolean person="NATURAL_PERSON".equals(req.legalForm());
        // A natural person applies under their own name (NewebPay individual member, at most 20 characters)
        // and has no tax number; everyone else still needs the 8-digit number with the initial profile.
        if(person&&req.name().trim().length()>20)throw BizException.of(ErrorCode.BAD_REQUEST);
        if(req.profileFields()!=null&&(person?req.profileFields().taxNo()!=null:req.profileFields().taxNo()==null))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        var user = BizAuthController.personalUser();
        var init=req.profileFields()==null?null:initializer.getIfAvailable();
        if(req.profileFields()!=null&&init==null)throw BizException.of(ErrorCode.BAD_REQUEST);
        var result=creations.create(user,req.requestNo(),req.name(),req.legalForm(),init==null?null:init.hash(req.profileFields().fields()));
        if(init!=null){init.initialize(user.userNo(),result,req.profileFields().fields());
            result=new EntityCreationService.Result(result.requestNo(),result.entity(),result.replayed(),"COMPLETE",result.profileRequestNo());}
        return enrich(user.userNo(),result);
    }

    /** Recovers the original request after a lost response, using current owner authorization; requestNo in the query (09 §0.6). */
    @GetMapping("/biz/entity/create-result")
    @PreAuthorize("@perm.merchantAccount()")
    public EntityCreationService.Result createResult(
            @RequestParam @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo) {
        return created(requestNo);
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code GET /biz/entity/create-result}
     */
    @Deprecated
    @GetMapping("/biz/entities/create-results/{requestNo}")
    @PreAuthorize("@perm.merchantAccount()")
    public EntityCreationService.Result legacyCreateResult(
            @PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo) {
        return created(requestNo);
    }

    private EntityCreationService.Result created(String requestNo) {
        var user = BizAuthController.personalUser();
        var result=creations.find(user,requestNo);
        if(!"NOT_REQUESTED".equals(result.profileInitialization())) {
            var init=initializer.getIfAvailable();
            if(init!=null)result=init.status(user.userNo(),result);
        }
        return enrich(user.userNo(),result);
    }

    private EntityCreationService.Result enrich(String user, EntityCreationService.Result result) {
        return new EntityCreationService.Result(result.requestNo(),
                reviews.enrich(user, List.of(result.entity())).getFirst(), result.replayed(),result.profileInitialization(),result.profileRequestNo());
    }

    /**
     * 我能进的所有门店，按证照分组（01 屏门店选择器）。
     *
     * <p><b>刻意不要 {@code biz:store:admin}</b>，与 {@code /biz/store/list} 同一个理由：
     * 这是「我能进哪几家店」的自查，不是门店管理。要了管理权限的后果是店员一家店都切不了，
     * 而「A 店店长 + B 店店员」这种人恰恰是多门店授权的主要用途。
     *
     * <p>（技术方案 §3.3 原写「§3.1/3.2 所有新增接口统一挂 STORE_ADMIN」，
     * 对这一个不成立 —— 它是切换器不是管理页。另两个接口按原方案挂。）
     */
    @GetMapping("/biz/stores/mine")
    public List<EntityStoresVO> myStores() {
        return entityService.myStores(SecurityUtils.requireUser());
    }

    @GetMapping(value = "/biz/stores/mine", params = "view=selection")
    public List<MerchantEntityService.StoreSelectionGroupVO> selectableStores() {
        return entityService.selectableStores(SecurityUtils.requireUser());
    }

    /**
     * 个人账号名下的证照列表，不要求选店，包含尚无门店的主体；MCH员工身份不能读取。
     */
    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/entities")
    public List<EntityVO> myEntities() {
        var user = BizAuthController.personalUser();
        // paymentReady（进件就绪）只在这里算：选连锁主体时用，其余读证照的地方不为它多问一次支付侧
        return reviews.enrich(user.userNo(), entityService.myEntities(user.userNo())).stream()
                .map(e -> e.withPaymentReady(!collecting.livePayMerchantNos(e.entityNo()).isEmpty()))
                .toList();
    }

    /**
     * 一张证照的详情 + 它的门店（04 屏）。证照号走查询串（09-API设计 §0.6）。
     *
     * <p>不是我名下的证照 → 403（不是 404）：它确实存在，只是不属于他。
     */
    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/entity")
    public EntityStoresVO detail(@RequestParam String entityNo) {
        var user = BizAuthController.personalUser();
        var detail = entityService.detail(user.userNo(), entityNo);
        return new EntityStoresVO(reviews.enrich(SecurityUtils.currentUserNo(), List.of(detail.entity())).getFirst(), detail.stores());
    }
}
