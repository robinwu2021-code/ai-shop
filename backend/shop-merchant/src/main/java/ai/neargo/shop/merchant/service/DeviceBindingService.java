package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.LoginUser;
import java.util.function.Predicate;

/**
 * 设备当前门店（09-API设计 §4）：pocket 在 App 内切店由服务端改绑。
 *
 * <p>门店授权不在这里判 —— 调用方先用身份解析器把登录人严格解析进目标门店（解析不进 = 无授权），
 * 再把解析出的主体号与门店号交进来。这里只管门店当前是否营业中（{@code mch_store.status=ACTIVE}）、
 * 幂等键与绑定行本身。
 */
public interface DeviceBindingService {

    /**
     * 把设备改绑到这家店。
     *
     * @param requestKey 请求头 Idempotency-Key：同键重放（同一门店）照常成功；同键换门店 → CONFLICT
     * @param entityNo   解析器解析出的门店所属主体
     * @throws ai.neargo.shop.common.BizException CONFLICT：门店不是 ACTIVE、或同键换门店
     */
    default void bind(LoginUser user, String deviceId, String requestKey, String entityNo, String storeNo) {
        bind(user, deviceId, requestKey, entityNo, storeNo, false);
    }

    /**
     * 绑定并（有权时）签发设备密钥（19 号方案 §5.3、A3）。
     *
     * <p>有权的人每次真正的改绑都换密钥、旧的立即作废。{@code issueSecret=false}（调用人在这家店没有 {@code pos:device}）
     * 时：还绑在同一家店就保留原密钥，不返回原文；换了店或已解绑就清空，这台设备暂时不能用门店代码登录。同一 Idempotency-Key 同店重放不换密钥：10 分钟内返回同一个原文，
     * 之后返回空（原文不落库，只在本实例内存里留 10 分钟）。
     *
     * @return 设备密钥原文；没签发时为空
     */
    String bind(LoginUser user, String deviceId, String requestKey, String entityNo, String storeNo, boolean issueSecret);

    /** 门店代码登录核对设备（§5.3）：设备绑定中、绑的是这家店、密钥哈希一致 */
    boolean verifySecret(String tenantNo, String deviceId, String deviceToken, String storeNo);

    /** 营运后台停用设备绑定（O3）：改为解绑、清空门店与密钥。没有绑定时返回 false */
    boolean revoke(String tenantNo, String deviceId, String actorNo);

    /**
     * 解绑设备。没有绑定（或已解绑）时什么都不做。
     *
     * @param mayRelease 登录人能否放开设备当前所在的那家店（调用方按门店授权判）；不能 → FORBIDDEN
     */
    void unbind(LoginUser user, String deviceId, Predicate<String> mayRelease);

    /** 这台设备此刻是否绑在这家店（名册下发离线 PIN 资料的前提，06 号契约 §6.6 第 3 点） */
    boolean boundTo(String tenantNo, String deviceId, String storeNo);
}
