package ai.neargo.shop.portal.biz;
import ai.neargo.shop.merchant.brand.ManagementModels.*;
import ai.neargo.shop.merchant.brand.ManagementQueryService;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchant.chain.ChainService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/**
 * 连锁（n_base 四域 WP2）。作用域编号不进路径：当前连锁由 {@link ChainScopeResolver} 按
 * {@code X-Chain-No} → {@code X-Store-No} 所在连锁 → 唯一可管连锁 解析；对象编号走查询串或请求体。
 */
@Profile("api") @RestController @PreAuthorize("@managementAccess.authenticated()")
public class BizChainController {
 private static final String CHAIN=ChainScopeResolver.CHAIN_HEADER,STORE=ChainScopeResolver.STORE_HEADER;
 private final ManagementAccess access;private final ChainService chains;private final ManagementQueryService queries;private final ChainScopeResolver resolver;
 public BizChainController(ManagementAccess access,ChainService chains,ManagementQueryService queries,ChainScopeResolver resolver){this.access=access;this.chains=chains;this.queries=queries;this.resolver=resolver;}
 private String current(String chain,String store){return resolver.chain(access.actor(),chain,store);}
 @GetMapping("/biz/chains") public Page list(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String status,@RequestParam(required=false) String keyword,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.list(a,resolver.group(a,managementNo),"CHAIN",null,keyword,status,cursor,size);}
 @PostMapping("/biz/chains") public Map<String,Object> create(@RequestBody ChainCreate c,@RequestHeader("Idempotency-Key") String key){var a=access.actor();return chains.create(a,new ChainCreate(resolver.group(a,c.managementNo()),c.name(),c.brandNo(),c.entityNo()),key);}
 @GetMapping("/biz/chain") public Map<String,Object> detail(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store){return chains.detail(access.actor(),current(chain,store));}
 @PostMapping("/biz/chain/update") public Map<String,Object> update(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store,@RequestBody ChainEdit c,@RequestHeader("Idempotency-Key") String key){return chains.edit(access.actor(),current(chain,store),c,key);}
 /** @deprecated 用 {@code POST /biz/chain/update}（TDD-零售接口方法合规） */
 @Deprecated @PutMapping("/biz/chain") public Map<String,Object> edit(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store,@RequestBody ChainEdit c,@RequestHeader("Idempotency-Key") String key){return chains.edit(access.actor(),current(chain,store),c,key);}
 @PostMapping("/biz/chain/status-changes") public Map<String,Object> status(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store,@RequestBody ChainStatusChange c,@RequestHeader("Idempotency-Key") String key){return chains.status(access.actor(),current(chain,store),c,key);}
 @GetMapping("/biz/chain/stores") public List<Map<String,Object>> stores(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store){return chains.stores(access.actor(),current(chain,store));}
 @GetMapping("/biz/chain/entity-candidates") public List<Map<String,Object>> entityCandidates(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store){return chains.entityCandidates(access.actor(),current(chain,store));}
 @GetMapping("/biz/chain/settlement-designations") public List<Map<String,Object>> designations(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store){return chains.designations(access.actor(),current(chain,store));}
 @PostMapping("/biz/chain/settlement-designations") public Map<String,Object> designate(@RequestHeader(value=CHAIN,required=false) String chain,@RequestHeader(value=STORE,required=false) String store,@RequestBody DesignationCreate c,@RequestHeader("Idempotency-Key") String key){return chains.designate(access.actor(),current(chain,store),c,key);}
 @PostMapping("/biz/chain/settlement-designations/accept") public Map<String,Object> accept(@RequestBody DesignationAccept c,@RequestHeader("Idempotency-Key") String key){return chains.accept(access.actor(),c.designationNo(),key);}
 @PostMapping("/biz/store/chain-changes/check") public Map<String,Object> check(@RequestHeader(STORE) String store,@RequestBody ChainChangeCheck c){return chains.check(access.actor(),store,c);}
 @PostMapping("/biz/store/chain-changes") public Map<String,Object> submit(@RequestHeader(STORE) String store,@RequestBody ChainChangeSubmit c,@RequestHeader("Idempotency-Key") String key){return chains.submit(access.actor(),store,c,key);}
}
