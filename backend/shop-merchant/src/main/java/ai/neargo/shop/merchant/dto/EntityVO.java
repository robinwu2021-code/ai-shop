package ai.neargo.shop.merchant.dto;

/**
 * 一张<b>证照</b>（库里叫 {@code mch_entity}，对外不叫「主体」「实体」—— 老板不认识那两个词）。
 *
 * @param entityNo   证照号
 * @param name       执照上的名称。<b>待补证照时它是老板随手填的店名</b> ——
 *                   补齐执照、审核通过后被执照上的正式名称覆盖
 * @param status     {@code ACTIVE} 营业中 / {@code PENDING_LICENSE} 待补证照 /
 *                   {@code SUSPENDED}、{@code BANNED} 已停业 / {@code EVICTED} 已清退 / {@code CANCELLED} 已注销。
 *                   <b>端上照它给下一步</b>：待补证照给「去补执照」，已停业给客服入口
 * @param verified   平台已认证。{@code PENDING_LICENSE} 恒为 false ——
 *                   「已认证」标是审核给的，不能自己开店就带上
 * @param legalForm  {@code ENTERPRISE} / {@code INDIVIDUAL} / {@code NATURAL_PERSON}；库里的旧值读时映射（{@link LegalForms}）。
 *                   <b>待补证照时为空</b>，那时还不知道是哪种
 * @param storeCount 这张证照下<b>我能进</b>的门店数（含停用的 —— 看不见的话商家会以为店被删了）。
 *                   老板 = 这张证照的全部门店；店员 = 只数被授权到的那几家，
 *                   与门店列表本身同一口径，两个数对不上会让人以为「有几家店没显示出来」
 * @param isPrimary  默认证照。不带 {@code X-Store-No} 时解析到的就是它
 * @param canManage  我是不是这张证照的老板。<b>只有老板能改资料、交执照、挂收款号</b>；
 *                   被邀请去别人店里当店员的人拿不到这一位（而他压根不该在列表里看到这张证照）
 * @param managementNo 证照所在集团（{@code mch_entity.management_no}），还没归集团时为空
 * @param paymentReady 进件就绪：主体下有现在能收钱的收款号。只有 {@code GET /biz/entities} 算它（选连锁主体用），其余为 false
 */
public record EntityVO(String entityNo, String name, String status, boolean verified,
                       String legalForm, int storeCount, boolean isPrimary, boolean canManage,
                       String review, String applyNo, String rejectReason, String taxNo, String owner,
                       String platformReview, Long draftVersion, Long approvedProfileVersion, String payMerchantNo,
                       String managementNo, boolean paymentReady) {
    public EntityVO {
        legalForm = LegalForms.read(legalForm);
    }
    public EntityVO(String entityNo,String name,String status,boolean verified,String legalForm,int storeCount,boolean isPrimary,boolean canManage,
                    String review,String applyNo,String rejectReason,String taxNo,String owner){
        this(entityNo,name,status,verified,legalForm,storeCount,isPrimary,canManage,review,applyNo,rejectReason,taxNo,owner,null,null,null,null,null,false);
    }
    public EntityVO(String entityNo, String name, String status, boolean verified, String legalForm,
                    int storeCount, boolean isPrimary, boolean canManage) {
        this(entityNo, name, status, verified, legalForm, storeCount, isPrimary, canManage,
                "PENDING_LICENSE".equals(status) ? "NONE" : "APPROVED", null, "", "", "");
    }

    public EntityVO withReview(String review,String applyNo,String rejectReason,String taxNo,String owner) {
        return new EntityVO(entityNo,name,status,verified,legalForm,storeCount,isPrimary,canManage,
            review,applyNo,rejectReason,taxNo,owner,platformReview,draftVersion,approvedProfileVersion,payMerchantNo,managementNo,paymentReady);
    }
    /** near-pay 主体资料审核另放 {@code platformReview}，不覆盖旧入驻审核的 {@code review}（台湾 P0 S5a）。 */
    public EntityVO withProfile(String platformReview,Long draftVersion,Long approvedProfileVersion,String payMerchantNo) {
        return new EntityVO(entityNo,name,status,verified,legalForm,storeCount,isPrimary,canManage,review,applyNo,rejectReason,taxNo,owner,
            platformReview,draftVersion,approvedProfileVersion,payMerchantNo,managementNo,paymentReady);
    }
    public EntityVO withManagement(String managementNo) {
        return new EntityVO(entityNo,name,status,verified,legalForm,storeCount,isPrimary,canManage,review,applyNo,rejectReason,taxNo,owner,
            platformReview,draftVersion,approvedProfileVersion,payMerchantNo,managementNo,paymentReady);
    }
    public EntityVO withPaymentReady(boolean paymentReady) {
        return new EntityVO(entityNo,name,status,verified,legalForm,storeCount,isPrimary,canManage,review,applyNo,rejectReason,taxNo,owner,
            platformReview,draftVersion,approvedProfileVersion,payMerchantNo,managementNo,paymentReady);
    }

}
