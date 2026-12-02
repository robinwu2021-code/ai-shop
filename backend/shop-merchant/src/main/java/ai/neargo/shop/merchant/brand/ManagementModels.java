package ai.neargo.shop.merchant.brand;

import ai.neargo.shop.common.*;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.*;
import java.util.*;

/** Wire commands carry identifiers, never a client supplied authenticated context. */
public final class ManagementModels {
 private ManagementModels() {}
 public record Actor(String tenantNo,String actorKey) {
  public Actor { if(tenantNo==null||tenantNo.isBlank()||actorKey==null||!actorKey.matches("(USER|MCH):[A-Za-z0-9_-]{1,55}")) throw BizException.of(ErrorCode.UNAUTHORIZED); }
 }
 public record GrantCommand(String actorNo,String resourceType,String resourceNo,String permissionCode,
       Instant validFrom,Instant validTo,Boolean delegatable,Long expectedRevision,Boolean reactivate) {
  public GrantCommand {if(delegatable==null)delegatable=false;if(reactivate==null)reactivate=false;}
 }
 public record BrandCreate(String managementNo,String name,String logo,String status) {}
 public record BrandEdit(String name,String logo,long expectedRevision) {}
 public record BrandLegalEntity(@Pattern(regexp="[A-Za-z0-9_-]{1,64}") @NotNull String entityNo,@PositiveOrZero long expectedRevision) {}
 public record StatusChange(String targetStatus,String reason,long expectedRevision) {}
 /** 品牌单对象写接口的请求体：品牌号放请求体，不放路径（n_base 四域「路径不带编号」） */
 public record BrandEditBody(@NotNull String brandNo,String name,String logo,long expectedRevision) {
  public BrandEdit edit(){return new BrandEdit(name,logo,expectedRevision);}
 }
 public record BrandStatusBody(@NotNull String brandNo,String targetStatus,String reason,long expectedRevision) {
  public StatusChange change(){return new StatusChange(targetStatus,reason,expectedRevision);}
 }
 public record BrandLegalEntityBody(@NotNull String brandNo,@Pattern(regexp="[A-Za-z0-9_-]{1,64}") @NotNull String entityNo,@PositiveOrZero long expectedRevision) {
  public BrandLegalEntity holder(){return new BrandLegalEntity(entityNo,expectedRevision);}
 }
 /** 建连锁：品牌、连锁主体与连锁同集团；集团不传时取操作人唯一可进的集团 */
 public record ChainCreate(String managementNo,String name,String brandNo,String entityNo) {}
 /** 改连锁：改名、换品牌（连锁主体只经结算指定更换） */
 public record ChainEdit(String name,String brandNo,long expectedRevision) {}
 public record ChainStatusChange(String status,String reason,Long expectedRevision) {}
 public record DesignationCreate(String entityNo,Instant effectiveAt,String reason) {}
 public record DesignationAccept(String designationNo) {}
 /** 门店入 / 退 / 换连锁：门店取 X-Store-No；LEAVE 不带连锁号 */
 public record ChainChangeCheck(String action,String chainNo) {}
 public record ChainChangeSubmit(String action,String chainNo,String checkToken,long expectedStoreRevision,
       long expectedScopeRevision,Long expectedFromChainRevision,Long expectedToChainRevision,String reason) {}
 public record SpaceCreate(String name,String sourceAccountNo) {}
 public record Page(List<Map<String,Object>> items,String nextCursor) {}
 public static String text(String value,int max) {
  if(value==null||value.isBlank()||value.trim().length()>max)throw BizException.of(ErrorCode.BAD_REQUEST);
  return value.trim();
 }
}
