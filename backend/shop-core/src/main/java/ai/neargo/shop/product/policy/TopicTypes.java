package ai.neargo.shop.product.policy;

import java.util.Set;

/**
 * {@code prd_topic} 的类型与状态取值。专题和运营位在同一张表里：
 * 专题代码只碰 {@link #TOPIC}，运营位代码只碰 {@link #SLOTS}，两边的查询都要带类型条件。
 */
public final class TopicTypes {

    /** 主题专题 */
    public static final String TOPIC = "TOPIC";
    /** 首页楼层：一组有序商品。<b>运营位里唯一有 C 端消费方的形态</b> */
    public static final String HOME_FLOOR = "HOME_FLOOR";
    /** 轮播图。要图片和跳转目标，C 端还没有承接位 */
    public static final String BANNER = "BANNER";
    /** 频道入口。C 端还没有频道页 */
    public static final String CHANNEL = "CHANNEL";

    /** 运营位的三种形态 */
    public static final Set<String> SLOTS = Set.of(HOME_FLOOR, BANNER, CHANNEL);

    public static final String ACTIVE = "ACTIVE";
    /** 归档不删：C 端历史链接还指着它 */
    public static final String ARCHIVED = "ARCHIVED";

    private TopicTypes() {
    }
}
