package ai.neargo.shop.portal.biz;
import ai.neargo.shop.merchant.brand.*;
import ai.neargo.shop.merchant.brand.ManagementModels.*;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import jakarta.validation.Valid;

/** 品牌资料。作用域与对象编号不进路径：列表用复数、单个对象用单数，品牌号走查询串或请求体（用户 2026-12-02 定）。 */
@Profile("api") @RestController @PreAuthorize("@managementAccess.authenticated()")
public class BizBrandController {
 private final ManagementAccess access;private final BrandService brands;private final ManagementQueryService queries;private final ChainScopeResolver resolver;
 public BizBrandController(ManagementAccess access,BrandService brands,ManagementQueryService queries,ChainScopeResolver resolver){this.access=access;this.brands=brands;this.queries=queries;this.resolver=resolver;}
 @GetMapping("/biz/brands") public Page list(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String status,@RequestParam(required=false) String keyword,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.list(a,resolver.group(a,managementNo),"BRAND",null,keyword,status,cursor,size);}
 @PostMapping("/biz/brands") public Map<String,Object> create(@RequestBody BrandCreate c,@RequestHeader("Idempotency-Key") String key){return brands.create(access.actor(),c,key);}
 @GetMapping("/biz/brand") public Map<String,Object> detail(@RequestParam String brandNo){return brands.detail(access.actor(),brandNo);}
 @PostMapping("/biz/brand/update") public Map<String,Object> update(@Valid @RequestBody BrandEditBody c,@RequestHeader("Idempotency-Key") String key){return brands.edit(access.actor(),c.brandNo(),c.edit(),key);}
 /** @deprecated 用 {@code POST /biz/brand/update}（TDD-零售接口方法合规） */
 @Deprecated @PutMapping("/biz/brand") public Map<String,Object> edit(@Valid @RequestBody BrandEditBody c,@RequestHeader("Idempotency-Key") String key){return brands.edit(access.actor(),c.brandNo(),c.edit(),key);}
 @GetMapping("/biz/brand/commands") public Map<String,Object> editResult(@RequestParam String brandNo,@RequestParam String operationId){return brands.editResult(access.actor(),brandNo,operationId);}
 @GetMapping("/biz/brand/audit-events") public Page audit(@RequestParam String brandNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){return queries.audit(access.actor(),brandNo,cursor,size);}
 @PostMapping("/biz/brand/status-changes") public Map<String,Object> status(@Valid @RequestBody BrandStatusBody c,@RequestHeader("Idempotency-Key") String key){return brands.status(access.actor(),c.brandNo(),c.change(),key);}
 @PostMapping("/biz/brand/legal-entity/update") public Map<String,Object> updateLegalEntity(@Valid @RequestBody BrandLegalEntityBody c,@RequestHeader("Idempotency-Key")String key){return brands.bindLegalEntity(access.actor(),c.brandNo(),c.holder(),key);}
 /** @deprecated 用 {@code POST /biz/brand/legal-entity/update}（TDD-零售接口方法合规） */
 @Deprecated @PutMapping("/biz/brand/legal-entity") public Map<String,Object> bindLegalEntity(@Valid @RequestBody BrandLegalEntityBody c,@RequestHeader("Idempotency-Key")String key){return brands.bindLegalEntity(access.actor(),c.brandNo(),c.holder(),key);}
 @GetMapping("/biz/brand/legal-entity-candidates") public List<Map<String,Object>> legalEntityCandidates(@RequestParam String brandNo){return brands.legalEntityCandidates(access.actor(),brandNo);}
 @GetMapping("/biz/brand/legal-entity/commands") public Map<String,Object> legalEntityResult(@RequestParam String brandNo,@RequestParam String operationId){return brands.legalEntityResult(access.actor(),brandNo,operationId);}
}
