package ai.neargo.shop.merchant.dto;

import java.util.List;

/**
 * 店铺资料（对齐 b-app {@code StoreProfile}）。
 *
 * <p>它<b>横跨两张表</b>：门面（公告/营业时间/地址/主推）在 {@code mch_store}，
 * 经营范围在 {@code mch_entity} 与 {@code mch_entity_community}。
 * 前端看到的是一份资料，库里分开存的理由见 V30 迁移的注释。
 *
 * @param serviceScope        @deprecated 三档枚举（ADR-009）。ADR-013 阶段二起由
 *                            {@code fulfillmentReach} × {@code serviceAreas} 取代，
 *                            这里只为存量端上不炸而保留一版
 * @param serviceCommunityNos @deprecated 同上。新模型里社区只是覆盖项的一种
 * @param fulfillmentReach    PICKUP 靠自提点 / ONSITE 上门或同城 / SHIPPING 快递无半径。
 *                            <b>只说「怎么送到你手上」</b>
 * @param serviceAreas        地理覆盖项，可跨粒度组合（三个小区 + 一个区）。
 *                            <b>空的含义由 fulfillmentReach 决定</b>：PICKUP 空 = 谁也看不到，
 *                            ONSITE/SHIPPING 空 = 不限（ADR-013 §6.2）
 * @param noticePending       正卡在人审里的那条公告（机审命中转的），没有就是 null。
 *                            <b>必须下发</b>：命中期间后端保留旧公告，端上不知道的话
 *                            会照旧提示「已发布」，而商家看到输入框还原成上一条，
 *                            只会以为自己手滑，反复再发一次
 * @param latE6               门店坐标（gcj02，E6），端上地图选点回填；没标过为 null
 */
public record StoreProfileVO(String announcement, Long announcementUntil,
                             List<String> announcementRecent,
                             NoticePending noticePending,
                             String openHours, String address, String addressDetail,
                             List<String> featured, String serviceScope,
                             List<String> serviceCommunityNos, String serviceCityCode,
                             String fulfillmentReach, List<ServiceAreaVO> serviceAreas,
                             Integer latE6, Integer lngE6,
                             String bannerUrl,
                             /*
                              * 以下 5 个与 /biz/stores/mine 门店行同义（商户 App 字段对齐 A1），
                              * 取自同一行 mch_store、同一次读取。status = 生命周期（拆三维后，保留一个版本），
                              * 停用 / 停业 / 下线 / 套餐只读读 state 块（09-API设计 §0.4）。
                              */
                             String name, String slug, String status,
                             Boolean isDefault, Boolean planSuspended,
                             String contactName, String contactPhone,
                             ai.neargo.shop.spi.user.StoreState state,
                             /** 门店代码（19 号方案 A11）；还没发时为空 */
                             String loginCode,
                             /** 对外电话，顾客看得到；没填为空。与 contactPhone（只给商家看）是两回事 */
                             String publicPhone) {

    /**
     * 一条覆盖项。
     *
     * @param level   COMMUNITY / STREET / DISTRICT / CITY
     * @param refCode level=COMMUNITY 时是社区号，否则是区划码
     * @param name    展示名。<b>后端拼好给</b> —— 端上只拿到 330106 的话，
     *                要么显示一串数字，要么自己再查一次
     * @param status  {@code ACTIVE} 已生效 / {@code PENDING} 待运营审核。
     *                <b>必须下发</b>：区、街道级的覆盖要审（ADR-013 §4.2），待审的不参与展开 ——
     *                不告诉端上的话，商家保存完看见它好端端在清单里，
     *                却一个订单也不来，而这是他自己永远查不出来的
     */
    /** @param areaNo 业务键（P2 范围子集按它引用；审核单也靠它指回） */
    /**
     * @param mode INCLUDE / EXCLUDE。<b>必须回显</b> —— 端上拿不到它就没法把排除项
     *     单列一栏，于是「已排除 3 幢」在界面上长得和「已覆盖 3 幢」一模一样，
     *     而商家保存一次就会把它当成纳入项原样传回来。
     */
    /**
     * @param geometry 仅 {@code level=POLYGON}：顶点 JSON，端上据此在地图上回显那片范围（ADR-034）。
     *     其余粒度为 null。{@code POLYGON} 的 {@code refCode} 是几何指纹、{@code UNLIMITED} 的是 {@code *} ——
     *     两者都<b>没有地名</b>，端上要按 level 决定怎么显示，不要把 refCode 当名字。
     */
    public record ServiceAreaVO(String level, String refCode, String name, String status, String areaNo,
                                String mode, String geometry) {

        /** 不带几何的老形状 */
        public ServiceAreaVO(String level, String refCode, String name, String status, String areaNo, String mode) {
            this(level, refCode, name, status, areaNo, mode, null);
        }
    }

    /**
     * 待人审的公告。
     *
     * @param content     商家提交的原文。<b>要原样显示</b> —— 只说一句「审核中」的话，
     *                    商家不知道等的是哪一条（他这会儿可能已经又改了两遍）
     * @param submittedAt 提交时刻（epoch 毫秒）。端上据此说「10 分钟前提交」
     */
    public record NoticePending(String content, Long submittedAt) {
    }
}
