package ai.neargo.shop.merchant.brand;

import ai.neargo.shop.merchant.brand.ManagementModels.Actor;
import ai.neargo.shop.merchant.brand.ManagementModels.BrandCreate;
import ai.neargo.shop.merchant.brand.ManagementModels.BrandEdit;
import ai.neargo.shop.merchant.brand.ManagementModels.BrandLegalEntity;
import ai.neargo.shop.merchant.brand.ManagementModels.StatusChange;
import java.util.Map;
import java.util.List;

/**
 * 品牌资料：名称、标志、商标权利人（n_base 四域 05 §1）。品牌不直接关联门店、不管钱；
 * 门店成员、储值状态、连锁主体都在连锁（{@code ai.neargo.shop.merchant.chain.ChainService}）。
 */
public interface BrandService {
    /** Read the resource only after current identity and scope checks. */
    Map<String,Object> detail(Actor a,String no);

    /** 可做商标权利人的主体 */
    List<Map<String,Object>> legalEntityCandidates(Actor a,String brand);
    /** 设商标权利人（{@code mch_brand.legal_entity_no}） */
 Map<String,Object> bindLegalEntity(Actor a,String brand,BrandLegalEntity command,String key);
 Map<String,Object> legalEntityResult(Actor a,String brand,String key);
 Map<String,Object> editResult(Actor a,String no,String key);

    /** Create under verified authority while preserving the original idempotent result. */
    Map<String,Object> create(Actor a,BrandCreate c,String key);

    /** Apply an authorized revision-checked edit without changing resource ownership. */
    Map<String,Object> edit(Actor a,String no,BrandEdit c,String key);

    /** Change lifecycle status only through the existing authorized transition. */
    Map<String,Object> status(Actor a,String no,StatusChange c,String key);
}
