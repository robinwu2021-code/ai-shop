package ai.neargo.shop.marketing.group.dto;

import java.util.List;

/** 求团与商家报价的对外结构（对齐契约）。拼团的在 {@code promotion.dto.GroupVOs}。 */
public final class GroupRequestVOs {

    private GroupRequestVOs() {
    }

    /**
     * 求团需求单 —— **字段与契约 `GroupRequest` 一一对应**。
     *
     * <p>此前这个 record 与契约几乎每一个字段都对不上名（`ownerNickname`↔`initiatorNickname`、
     * `description`↔`desc`、`expectCount`↔`expectQty`、`interestCount`↔`interestedCount`、
     * `endAt`↔`expireAt`），而 `quotes` / `neighbours` / `pickupName` / `budgetMinor`
     * 干脆没有。后果不是「少显示一块」而是**两端的页面都当场崩掉**：
     * 模板里的 `request.quotes.length` 读到 undefined 抛错，
     * C 端的报价对比区（这页的核心）与 B 端的整个求团池<b>一行都渲染不出来</b>。
     * 求团这条业务因此在两端都是死的，而后端接口全都 200。
     *
     * @param quotes        **报价列表要跟着详情一起下发**：两端都是「需求 + 报价」一起看的，
     *                      分成两个接口的话每一页都要记得再拉一次，漏一次就是空白
     * @param neighbours    +1 的邻居头像墙，只取前若干个（展示用，不是全量）
     * @param interestedCount +1 数 —— <b>是意向不是订单</b>，不要拿它当销量看
     * @param chosenQuote   选定的报价（含<b>锁定价快照</b>）
     */
    public record RequestVO(String requestNo, String title, String desc, List<String> images,
                            String ownerId, String initiatorNickname, String initiatorAvatar,
                            String pickupNo, String pickupName,
                            int expectQty, Long budgetMinor,
                            int interestedCount, boolean interested,
                            List<NeighbourVO> neighbours,
                            String status, List<QuoteVO> quotes, QuoteVO chosenQuote,
                            long createdAt, long expireAt,
                            String groupNo, Long lockedPriceMinor) {
    }

    /** +1 的邻居（头像墙）。只有展示用的两个字段 —— 谁 +1 了不该顺带泄露身份。 */
    public record NeighbourVO(String avatar, String nickname) {
    }

    /** 报价卡上的商家。与契约 `MerchantBrief` 同形。 */
    /** @param ratingCount 0 条 = 还没人评过，端上据此显示「暂无评价」而不是 0 颗星 */
    /** @param selfOperated 平台自营 —— 团购卡上同样要标（电商法 §37） */
    public record MerchantBriefVO(String merchantNo, String name, String logo,
                                  double rating, int ratingCount,
                                  boolean verified, int breachCount, boolean selfOperated) {
    }

    /**
     * 商家报价 —— **字段与契约 `Quote` 一一对应**。
     *
     * <p>同样对不上过：`unitPriceMinor`↔`priceMinor`、`minQty`↔`minCount`、`note`↔`desc`，
     * 而契约要的 `merchant`（整块商家信息，报价卡上要显示店名、评分、毁约数）
     * 与 `revisions`（改价公示）这里只有一个 `revisionCount` 计数 ——
     * 于是「谁涨过价」这条 ADR-003 的核心机制在页面上<b>永远显示不出来</b>。
     *
     * @param merchant  <b>毁约次数直接公示在报价卡上</b>（ADR-003）：事后信用替代事前审核
     * @param revisions 改价历史，公示给所有人。空数组 = 从未改过价
     * @param locked    已锁价：被选定后为 true，此后价格不可变
     * @param status    ACTIVE / WITHDRAWN / BREACH。平台列表要靠它筛出毁约单
     */
    public record QuoteVO(String quoteNo, String requestNo, MerchantBriefVO merchant,
                          long priceMinor, int minCount, String desc,
                          long validUntil, long createdAt, boolean chosen,
                          List<QuoteHistoryVO> revisions, boolean locked,
                          String status) {
    }

    /**
     * 报价卡上的一条改价公示。
     *
     * <p>{@code priceMinor} 是**改价前**的单价 —— 页面拿最后一条与现价比，
     * 比现价低就说明涨过价，于是卡上挂一条「原 ¥X」。只公示涨价：
     * 降价对买家没有风险，没必要给商家添堵。
     */
    public record QuoteHistoryVO(long priceMinor, long at) {
    }

    /** 改价记录（C 端公示页，含涨/降与前后价）。 */
    public record QuoteRevisionVO(String quoteNo, String merchantName,
                                  long fromPriceMinor, long toPriceMinor,
                                  boolean raised, long at) {
    }

    /**
     * 报价的运营治理视图（{@code GET /ops/quotes}），字段名对齐 ops-web 的 {@code Quote}。
     *
     * @param demandNo     所报的需求单（后端列名是 {@code request_no}）
     * @param demandTitle  需求标题快照。<b>取不到时给空串而不是编一个</b> ——
     *                     运营在这一列上认单，一个猜出来的标题会让他认错单
     * @param price        单价（分）
     * @param validTo      报价有效期（毫秒）
     * @param priceChanges 改价次数（ADR-003：不禁止改价，但每次都公示）
     * @param breached     是否已判毁约。由 {@code status == BREACH} 推出，
     *                     不再让端上按状态串自己判 —— 两处各判一次迟早分岔
     */
    public record OpsQuoteVO(String quoteNo,
                             String demandNo,
                             String demandTitle,
                             String merchantNo,
                             String merchantName,
                             long price,
                             int minQty,
                             long validTo,
                             int priceChanges,
                             boolean breached,
                             String status,
                             long createdAt) {
    }
}
