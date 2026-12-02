package ai.neargo.shop.merchant.chain;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainChangeCheck;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainChangeSubmit;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainCreate;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainEdit;
import ai.neargo.shop.merchant.brand.ManagementModels.ChainStatusChange;
import ai.neargo.shop.merchant.brand.ManagementModels.DesignationCreate;
import java.util.List;
import java.util.Map;

/**
 * 连锁（n_base 四域 05 §1–§2、09 §5.3）：用一个品牌、挂一个经营主体收款结算、统一经营的一组门店。
 *
 * <p>连锁主体只经结算指定更换：新版本 {@code DRAFT}，被指定主体确认后生效并写 {@code mch_chain.entity_no}。
 * 门店入 / 退 / 换连锁当场生效（校验通过即改成员），一店同时只属一个连锁。
 * 权限挂 {@code mch_grant(resource_type=CHAIN)}：{@code chain.manage}、{@code settlement.designate}、{@code settlement.accept}。
 */
public interface ChainService {

    /** 建连锁：品牌、主体与连锁同集团，主体 ACTIVE 且进件就绪（失败 70122）；同单生成第一版生效的结算指定 */
    Map<String, Object> create(Actor a, ChainCreate c, String key);

    Map<String, Object> detail(Actor a, String chainNo);

    /** 改名、换品牌；不能改连锁主体 */
    Map<String, Object> edit(Actor a, String chainNo, ChainEdit c, String key);

    Map<String, Object> status(Actor a, String chainNo, ChainStatusChange c, String key);

    /** 成员门店：主体、直营 / 加盟（按集团）、是否清分（按主体） */
    List<Map<String, Object>> stores(Actor a, String chainNo);

    /** 可做连锁主体的：同集团、ACTIVE、进件就绪 */
    List<Map<String, Object>> entityCandidates(Actor a, String chainNo);

    List<Map<String, Object>> designations(Actor a, String chainNo);

    /** 新版本结算指定（DRAFT），待被指定主体确认 */
    Map<String, Object> designate(Actor a, String chainNo, DesignationCreate c, String key);

    /** 被指定主体确认：生效、取代上一版，写 {@code mch_chain.entity_no} */
    Map<String, Object> accept(Actor a, String designationNo, String key);

    /** 门店入 / 退 / 换连锁的影响检查（储值、准入、清分变化），签发检查令牌 */
    Map<String, Object> check(Actor a, String storeNo, ChainChangeCheck c);

    /** 校验令牌、版本号、权限与准入，通过即改成员；不通过不落行，只返回阻断项 */
    Map<String, Object> submit(Actor a, String storeNo, ChainChangeSubmit c, String key);
}
