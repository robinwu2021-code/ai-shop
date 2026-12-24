package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.DeleteCustomerAllergyReq;
import ai.neargo.shop.beauty.dto.SaveCustomerAllergyReq;

/** 顾客的过敏提醒（TDD-美业过敏提醒）：谁能看、谁能改见 §2.4。技师看自己任务上的，走「我的任务」。 */
public interface CustomerAllergyService {
    /** {@code appointmentNo} 与 {@code memberNo} 恰好一个，否则 400。 */
    CustomerAllergyVO get(String entityNo, String storeNo, String actorNo, String appointmentNo, String memberNo);

    /** 版本不对 409，要重新读。 */
    CustomerAllergyVO save(String entityNo, String storeNo, String actorNo, SaveCustomerAllergyReq req);

    CustomerAllergyVO delete(String entityNo, String storeNo, String actorNo, DeleteCustomerAllergyReq req);
}
