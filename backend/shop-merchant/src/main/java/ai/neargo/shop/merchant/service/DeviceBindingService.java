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
    void bind(LoginUser user, String deviceId, String requestKey, String entityNo, String storeNo);

    /**
     * 解绑设备。没有绑定（或已解绑）时什么都不做。
     *
     * @param mayRelease 登录人能否放开设备当前所在的那家店（调用方按门店授权判）；不能 → FORBIDDEN
     */
    void unbind(LoginUser user, String deviceId, Predicate<String> mayRelease);

    /** 这台设备此刻是否绑在这家店（名册下发离线 PIN 资料的前提，06 号契约 §6.6 第 3 点） */
    boolean boundTo(String tenantNo, String deviceId, String storeNo);
}
