package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.service.DeviceBindingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 本机设备的当前门店（09-API设计 §4）：pocket 在 App 内切店时由服务端改绑，返回新店的上下文，
 * App 拿返回值里的 {@code storeNo / entityNo} 写 {@code StoreScopeStore.save}，之后请求自动带新的
 * {@code X-Store-No / X-Entity-No}。
 *
 * <p><b>门店授权不看请求头</b>：目标门店按登录人严格解析（{@link BizIdentityResolver#resolveStrict}），
 * 解析不进去就是没有授权。返回体与 {@code GET /biz/stores/{storeNo}/context} 同一份 —— 把本次请求的作用域换成
 * 新店后直接交给那个端点渲染，那里加的字段（状态、连锁）这里自动带上，不另拼一份。
 *
 * <p>离线单：pocket 文档要求本机有未上传离线单时拒绝切店（70130）。离线单在上传前只在设备上，服务端没有记录，
 * 所以这一条由 App 在本地拦，服务端不判。
 */
@RestController
@Profile("api")
@Validated
@ConditionalOnProperty(name = "commerce.enabled", havingValue = "true")
public class BizDeviceController {

    public record SwitchStoreReq(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String storeNo) {}

    private final BizIdentityResolver resolver;
    private final DeviceBindingService devices;
    private final BizFoundationController foundation;
    private final ai.neargo.shop.merchant.service.StoreLoginCodes loginCodes;

    public BizDeviceController(BizIdentityResolver resolver, DeviceBindingService devices,
                               BizFoundationController foundation,
                               ai.neargo.shop.merchant.service.StoreLoginCodes loginCodes) {
        this.resolver = resolver;
        this.devices = devices;
        this.foundation = foundation;
        this.loginCodes = loginCodes;
    }

    /**
     * 切店响应（19 号方案 A3）：新店上下文原样平铺，再加门店代码与设备密钥。
     *
     * @param loginCode   门店代码；刚建店还没发时为空（端上显示「產生中」）
     * @param deviceToken 设备密钥原文，只在调用人在这家店有 {@code pos:device}（老板、店长）时签发；Pocket 存进 Keystore，
     *                    门店代码登录时放在 {@code X-Device-Token}。同键重放 10 分钟内给回同一个，之后为空
     */
    public record DeviceStoreContext(@com.fasterxml.jackson.annotation.JsonUnwrapped HostStoreContext context,
                                     String loginCode, String deviceToken) {}

    /** 把本机改绑到另一家店；同一 Idempotency-Key 重放同一门店照常返回，换门店 → 409。 */
    @PostMapping("/biz/devices/current/store")
    @PreAuthorize("@perm.merchantAccount()")
    public DeviceStoreContext switchStore(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key,
            @RequestHeader("X-Device-Id") @NotBlank @Size(max = 64) String deviceId,
            @Valid @RequestBody SwitchStoreReq req) {
        var user = SecurityUtils.requireUser();
        BizContext target = resolver.resolveStrict(user, req.storeNo());
        if (!req.storeNo().equals(target.currentStoreNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        String token = devices.bind(user, deviceId, key, target.merchantNo(), req.storeNo(),
                target.can(ai.neargo.shop.auth.BizPerms.POS_DEVICE));
        // 本次请求从这里起站在新店里（过滤器在请求结束时清掉），新店上下文照 GET 端点的口径渲染
        BizContext.set(target);
        return new DeviceStoreContext(foundation.context(req.storeNo(), null),
                loginCodes.ensure(req.storeNo()).orElse(null), token);
    }

    /** 解绑本机；没绑过或已解绑时照常成功。只有对本机当前门店有授权的人能解。 */
    @PostMapping("/biz/devices/current/delete")
    @PreAuthorize("@perm.merchantAccount()")
    public void delete(@RequestHeader("X-Device-Id") @NotBlank @Size(max = 64) String deviceId) {
        var user = SecurityUtils.requireUser();
        devices.unbind(user, deviceId, store -> store.equals(resolver.resolveStrict(user, store).currentStoreNo()));
    }

    /** @deprecated 用 {@code POST /biz/devices/current/delete}（TDD-零售接口方法合规） */
    @Deprecated
    @DeleteMapping("/biz/devices/current")
    @PreAuthorize("@perm.merchantAccount()")
    public void unbind(@RequestHeader("X-Device-Id") @NotBlank @Size(max = 64) String deviceId) {
        delete(deviceId);
    }
}
