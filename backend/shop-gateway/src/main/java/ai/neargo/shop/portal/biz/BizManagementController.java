package ai.neargo.shop.portal.biz;
import ai.neargo.shop.merchant.brand.*;
import ai.neargo.shop.merchant.brand.ManagementModels.*;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import java.time.Instant;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;

@Profile("api") @RestController @Validated @PreAuthorize("@managementAccess.authenticated()")
public class BizManagementController {
 private final ManagementAccess access;private final ManagementScopeService scopes;private final ManagementQueryService queries;private final PaymentMerchantScopeService merchants;private final ChainScopeResolver resolver;
 public BizManagementController(ManagementAccess access,ManagementScopeService scopes,ManagementQueryService queries,PaymentMerchantScopeService merchants,ChainScopeResolver resolver){this.access=access;this.scopes=scopes;this.queries=queries;this.merchants=merchants;this.resolver=resolver;}
 @GetMapping("/biz/management/context") public Map<String,Object> context(){return scopes.context(access.actor());}
 @PostMapping("/biz/management/spaces") public Map<String,Object> create(@RequestBody SpaceCreate c,@RequestHeader("Idempotency-Key") String key){return scopes.create(access.actor(),c.name(),c.sourceAccountNo(),key);}
 // 09-API设计 §0.6：空间号与对象编号不进路径。managementNo 不传取本人唯一的管理空间（ChainScopeResolver#group），
 // 传了以传的为准；授权照旧在服务里按空间判。
 @GetMapping("/biz/space/resources") public Page resources(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String resourceType,@RequestParam(defaultValue="EFFECTIVE") String view,@RequestParam(required=false) String actorNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.resources(a,resolver.group(a,managementNo),resourceType,view,actorNo,cursor,size);}
 @GetMapping("/biz/space/grant-options") public Page grantOptions(@RequestParam(required=false) String managementNo,@RequestParam String brandNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.grantOptions(a,resolver.group(a,managementNo),brandNo,cursor,size);}
 /**
  * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
  * @deprecated 用 {@code GET /biz/space/grant-options}
  */
 @Deprecated
 @GetMapping("/biz/management/spaces/{managementNo}/grant-options") public Page legacyGrantOptions(@PathVariable String managementNo,@RequestParam String brandNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){return queries.grantOptions(access.actor(),managementNo,brandNo,cursor,size);}
 @GetMapping("/biz/space/grant-command") public Map<String,Object> grantResult(@RequestParam(required=false) String managementNo,@RequestParam String action,@RequestParam String operationId){var a=access.actor();return scopes.grantResult(a,resolver.group(a,managementNo),action,operationId);}
 /**
  * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
  * @deprecated 用 {@code GET /biz/space/grant-command?action=}
  */
 @Deprecated
 @GetMapping("/biz/management/spaces/{managementNo}/grant-commands/{action}") public Map<String,Object> legacyGrantResult(@PathVariable String managementNo,@PathVariable String action,@RequestParam String operationId){return scopes.grantResult(access.actor(),managementNo,action,operationId);}
 @GetMapping("/biz/space/recipients") public Page recipients(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.recipients(a,resolver.group(a,managementNo),cursor,size);}
 /** 授权命令体：{@link GrantCommand} 加上空间号（不传取本人唯一的管理空间）。 */
 public record GrantBody(String managementNo,String actorNo,String resourceType,String resourceNo,String permissionCode,
   Instant validFrom,Instant validTo,Boolean delegatable,Long expectedRevision,Boolean reactivate) {
  GrantCommand command(){return new GrantCommand(actorNo,resourceType,resourceNo,permissionCode,validFrom,validTo,delegatable,expectedRevision,reactivate);}
 }
 @PostMapping("/biz/space/grants") public Map<String,Object> grant(@RequestBody GrantBody c,@RequestHeader(value="Idempotency-Key",required=false) @Size(min=1,max=64) String key){var a=access.actor();return scopes.grant(a,resolver.group(a,c.managementNo()),c.command(),key);}
 /** 撤销授权：四个参数在请求体，字段名与旧写法的查询参数相同；空间号不传取本人唯一的管理空间。 */
 public record RevokeBody(String managementNo,@NotNull String grantNo,@NotNull Long expectedRevision,@NotNull String reason) {}
 @PostMapping("/biz/space/grant/delete") public Map<String,Object> delete(@Valid @RequestBody RevokeBody c,@RequestHeader(value="Idempotency-Key",required=false) @Size(min=1,max=64) String key){var a=access.actor();return scopes.revoke(a,resolver.group(a,c.managementNo()),c.grantNo(),c.expectedRevision(),c.reason(),key);}
 /** @deprecated 用 {@code POST /biz/space/grant/delete}，参数放请求体（TDD-零售接口方法合规） */
 @Deprecated @DeleteMapping("/biz/space/grant") public Map<String,Object> revoke(@RequestParam(required=false) String managementNo,@RequestParam String grantNo,@RequestParam long expectedRevision,@RequestParam String reason,@RequestHeader(value="Idempotency-Key",required=false) @Size(min=1,max=64) String key){var a=access.actor();return scopes.revoke(a,resolver.group(a,managementNo),grantNo,expectedRevision,reason,key);}
 @GetMapping("/biz/space/entities") public Page entities(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.list(a,resolver.group(a,managementNo),"ENTITY",null,null,null,cursor,size);}
 @GetMapping("/biz/space/stores") public Page stores(@RequestParam(required=false) String managementNo,@RequestParam(required=false) String brandNo,@RequestParam(required=false) String cursor,@RequestParam(defaultValue="20") int size){var a=access.actor();return queries.list(a,resolver.group(a,managementNo),"STORE",brandNo,null,null,cursor,size);}
 @GetMapping("/biz/entity/payment-merchants") public List<Map<String,Object>> merchants(@RequestParam String entityNo,@RequestParam(required=false) String managementNo,@RequestParam(required=false) String payChannel,@RequestParam(required=false) String payScene,@RequestParam(required=false) String storeNo){var a=access.actor();return merchants.candidates(a,resolver.group(a,managementNo),entityNo,payChannel,payScene,storeNo);}
}
