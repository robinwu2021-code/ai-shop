package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.AttributionVO;

import java.util.List;

/**
 * 归因引擎（[API 清单 §2.9] / P-9.1）。ADR-004 之后，归因的主战场从「谁邀请的」
 * 变成「从哪家店进来的」—— 因为它直接决定费率档（R16）。
 */
public interface AttributionService {

    /**
     * 上报一次归因线索并按优先级裁决。<b>裁决只在同一主体内进行</b>：扫 B 店的码不影响 A 店的归因。
     *
     * <p>规则（B1 口径，全局唯一）：
     * <ol>
     *   <li>优先级 {@code STORE_CODE > INVITER > CHANNEL}</li>
     *   <li>当前归属**未过期**且来源更强 → 保持（KEPT）</li>
     *   <li>来源相同或更强 → 覆盖（REPLACED）—— 用户用脚投票，不该先到先得</li>
     *   <li>过期 → 任何来源都可重建（CREATED）</li>
     * </ol>
     * 线索里没有商家时裁决的是平台级那一条；此时若已有某家店的更强归因，保持并返回那一条。
     * 每次判定都留痕，无论是否改变归属。
     */
    AttributionVO report(String userNo, Clue clue);

    /** 最近一次有效的归属（不分主体）；不存在或都已过期返回 null。 */
    AttributionVO current(String userNo);

    /** 在这个主体下的当前归属；不存在或已过期返回 null。 */
    AttributionVO current(String userNo, String entityNo);

    /** 所有仍有效的归属，最近的在前。 */
    List<AttributionVO> currentAll(String userNo);

    /**
     * @param storeNo 扫的是哪家门店的码（V300）。<b>空 = 不知道是哪家店</b> ——
     *                分享链接、渠道投放、老客直接进店都没有门店信息，
     *                那些行在获客看板上并入该主体的默认店
     */
    record Clue(String merchantNo, String inviterNo, String channel, String storeNo) {

        /** 不带门店的线索（分享 / 渠道 / 站内进店）。 */
        public Clue(String merchantNo, String inviterNo, String channel) {
            this(merchantNo, inviterNo, channel, null);
        }
    }
}
