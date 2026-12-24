/**
 * 营销域：券（{@code ent_*}）、活动与优惠使用记录（{@code pmt_*}）、归因与邀请（{@code mkt_attribution*}）、
 * 拼团（{@code pmt_group}、{@code pmt_group_member}），都在会员营销库。
 *
 * <p>柜台单与行业门店单的优惠走 {@code OrderBenefitPort}：单品活动、整单活动、券一次算完，先后与取舍都在这个域里。
 * 线上下单还是 {@code CampaignPort} 加 {@code CouponPort}。一张券减多少都由 {@code CouponUseService} 算。
 *
 * <p><b>依赖方向</b>：promotion → member（问「他是不是熟客、在不在这个人群里」），
 * member 不问 promotion。跨域一律走 {@code ai.neargo.shop.spi.*} 的 Port。
 *
 * <p><b>这个域碰钱</b>。三条不能破的规矩：
 * <ol>
 *   <li>算优惠只有一处实现（{@code CouponCalculation}）——
 *       老模型分岔过一次：下单算价认得折扣券，而「最优券」只看面额，
 *       于是折扣券永远推荐不出来，两边代码各自都说得通。</li>
 *   <li>发行量与预算是<b>并发计数器</b>，不是缓存：防超发靠一条带条件的 UPDATE，
 *       用 COUNT 代替就没法在同一条语句里判「还有没有」。</li>
 *   <li>券和活动的使用都记在 {@code ent_usage}，按 {@code promo_type} 分；活动占了多少名额记在 {@code pmt_reservation}。</li>
 * </ol>
 */
package ai.neargo.shop.promotion;
