package ai.neargo.shop.message.api.biz;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.message.NotifyScene;
import ai.neargo.shop.message.entity.MchNotifyPref;
import ai.neargo.shop.message.entity.MchNotifyRecipient;
import ai.neargo.shop.message.notify.MerchantNotifyPrefs;
import ai.neargo.shop.message.notify.MerchantNotifyRecipients;
import ai.neargo.shop.message.notify.WeComBotSender;
import ai.neargo.shop.spi.notify.NotifyBizType;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 商家端「通知设置」（TDD-来单四渠道与商家通知设置 §2.4）。
 *
 * <p>来单这一条四条腿同时走，这里是店主管那四个开关的地方，
 * 外加录入这家店自己的企业微信群机器人地址。
 *
 * <p><b>粒度是门店</b>（用户 2026-10-10 订正）：改的是
 * {@link BizContext#currentStoreNo()} 那一家，由请求头 {@code X-Store-No} 指定。
 * 自营一个主体下已有 4 家店，各店的人不同、各店可以有自己的群。
 *
 * <p><b>改设定要 {@code biz:store:admin}</b>（TDD-打印出票与消息门店配置 §3.5，用户 2026-12-24 定）：
 * 一个开关影响整店的人。查看照旧登录即可。
 *
 * <p><b>webhook 永不回显</b>：它是凭据（拿到的人都能往那个群发消息），
 * 回显只给「已配置 / 未配置」。想换就重新填一次。
 */
@Profile("api")
@RestController
public class BizNotifySettingController {

    /** 旧栏位 {@code scenes} 固定这三件；能设的全部在 {@code items}。
     *
     * <p><b>顺序即页面上的顺序</b>，而来单排第一 —— 「最重要的通知就是消费者下单后」
     * （用户 2026-10-10）。这三个正好是 {@code fanOutToStaff} 处理的全部 B 端场景，
     * 也正好是三个事件都带 {@code storeNo} 的那三个（后两个的 storeNo 是同一天补的）。
     */
    private static final List<String> SCENES = List.of(
            NotifyScene.SUB_ORDER_PAID, NotifyScene.AFTER_SALE_APPLIED, NotifyScene.REVIEW_CREATED);

    /** 门店行业码：服务业 */
    private static final String SERVICE = "SERVICE";

    private final MerchantNotifyPrefs prefs;
    private final MerchantNotifyRecipients recipients;
    private final WeComBotSender sender;
    private final ai.neargo.shop.spi.user.MerchantStaffPort staffPort;
    private final MerchantQueryPort merchants;

    public BizNotifySettingController(MerchantNotifyPrefs prefs,
                                      MerchantNotifyRecipients recipients, WeComBotSender sender,
                                      ai.neargo.shop.spi.user.MerchantStaffPort staffPort,
                                      MerchantQueryPort merchants) {
        this.prefs = prefs;
        this.recipients = recipients;
        this.sender = sender;
        this.staffPort = staffPort;
        this.merchants = merchants;
    }

    /**
     * @param scene    场景码（{@link #SCENES} 之一）
     * @param switches 四个开关，键是通道码（{@link MchNotifyPref#SWITCHABLE} 的顺序）。
     *                 <b>是店主自己那一层</b>，不是与平台总闸串联后的结果 ——
     *                 页面要显示的是「我选了什么」，而不是「现在实际会不会发」
     */
    public record SceneSwitchesVO(String scene, Map<String, Boolean> switches) {
    }

    /**
     * @param scenes      三个场景各一组开关，旧端用；每件事都列五条通道，有的开了也没用
     * @param items       这家店能设的全部店员消息，顺序即页面顺序，只列真的会发的通道
     * @param customerItems 这家店能设的顾客消息，口径同 items；站内信照发
     * @param extraPhones 这家店自填的额外短信号（**原值回显** —— 店主要能核对填对没有）。
     *                    店主自己的登录手机号恒发、不在这里，由 {@code ownerPhone} 单独给
     * @param ownerPhone  店主的登录手机号，只读。页面上标成「登录手机号」且不可删
     * @param email       邮件地址，原值回显；空 = 没填
     * @param wecomReady  企微群配过没有。<b>URL 本身不回传</b> ——
     *                    库里存的是明文（2026-10-10 的决定），但下发是另一回事：
     *                    它是凭据，回显只给「配过没有」
     */
    public record SettingVO(List<SceneSwitchesVO> scenes, List<SceneSwitchesVO> items,
                            List<SceneSwitchesVO> customerItems, List<String> extraPhones, String ownerPhone, String email, boolean wecomReady) {
    }

    @GetMapping("/biz/notify/setting")
    public SettingVO setting() {
        String storeNo = requireStore();
        MchNotifyRecipient r = recipients.rowOf(storeNo);
        boolean service = merchants.storeProfileOf(storeNo).map(p -> SERVICE.equals(p.industryCode())).orElse(false);
        return new SettingVO(
                SCENES.stream()
                        .map(sc -> new SceneSwitchesVO(sc, prefs.switchesOf(storeNo, sc)))
                        .toList(),
                views(prefs.settable(storeNo, service)),
                views(prefs.customerSettable(storeNo, service)),
                MerchantNotifyRecipients.splitPhones(r == null ? null : r.getSmsPhones()),
                staffPort.ownerPhone(BizContext.current().merchantNo()).orElse(null),
                r == null ? null : r.getEmail(),
                recipients.wecomWebhook(storeNo).isPresent());
    }

    private static List<SceneSwitchesVO> views(Map<String, Map<String, Boolean>> items) {
        return items.entrySet().stream().map(e -> new SceneSwitchesVO(e.getKey(), e.getValue())).toList();
    }

    /**
     * @param phones 完整的新名单（不是追加）—— 删一个就是传剩下的那些。
     *               最多 {@link MchNotifyRecipient#MAX_EXTRA_PHONES} 个，超了整笔拒
     */
    public record PhonesReq(List<String> phones) {
    }

    @PostMapping("/biz/notify/sms-phones/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO updatePhones(@RequestBody PhonesReq req) {
        recipients.setPhones(requireStore(), req == null ? List.of() : req.phones(),
                SecurityUtils.currentUserNo());
        return setting();
    }

    /** @deprecated 用 {@code POST /biz/notify/sms-phones/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PutMapping("/biz/notify/sms-phones")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO savePhones(@RequestBody PhonesReq req) {
        return updatePhones(req);
    }

    /** @param email 空 = 不发邮件 */
    public record EmailReq(String email) {
    }

    @PostMapping("/biz/notify/email/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO updateEmail(@RequestBody EmailReq req) {
        recipients.setEmail(requireStore(), req == null ? null : req.email(),
                SecurityUtils.currentUserNo());
        return setting();
    }

    /** @deprecated 用 {@code POST /biz/notify/email/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PutMapping("/biz/notify/email")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO saveEmail(@RequestBody EmailReq req) {
        return updateEmail(req);
    }

    /**
     * @param scene   场景码。在 {@link #SCENES} 里，或者是代码真的会在 {@code channel} 上发的消息
     *                （{@link MerchantNotifyPrefs#sends}）；别的存进去没人读，而店主会以为自己关掉了
     * @param channel {@link MchNotifyPref#SWITCHABLE} 之一。INAPP 会被拒 —— 站内信不可关
     */
    public record SwitchReq(String scene, String channel, Boolean enabled) {
    }

    /** @deprecated 用 {@code POST /biz/notify/setting/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PutMapping("/biz/notify/setting")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO save(@RequestBody SwitchReq req) {
        return update(req);
    }

    @PostMapping("/biz/notify/setting/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO update(@RequestBody SwitchReq req) {
        String storeNo = requireStore();
        if (req == null || req.enabled() == null
                || !SCENES.contains(req.scene()) && !MerchantNotifyPrefs.sends(req.scene(), req.channel())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        prefs.set(storeNo, req.scene(), req.channel(), req.enabled(), SecurityUtils.currentUserNo());
        return setting();
    }

    /** @param webhook 企微群机器人地址。空 = 清掉。<b>存进去之后永不回显</b> */
    public record WecomReq(String webhook) {
    }

    /**
     * 存自己的企微群地址。
     *
     * <p>前缀校验在 {@link MerchantNotifyRecipients#setWecom} 里，与其余两条入口同一份 ——
     * 两处各写一遍校验，迟早有一处松。
     */
    @PostMapping("/biz/notify/wecom/update")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO updateWecom(@RequestBody WecomReq req) {
        recipients.setWecom(requireStore(), req == null ? null : req.webhook(),
                SecurityUtils.currentUserNo());
        return setting();
    }

    /** @deprecated 用 {@code POST /biz/notify/wecom/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PutMapping("/biz/notify/wecom")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public SettingVO saveWecom(@RequestBody WecomReq req) {
        return updateWecom(req);
    }

    /**
     * 往自己的群发一条测试。
     *
     * <p><b>失败要原样告诉店主</b> —— 这是四条出口里唯一一条他能自己验的，
     * 而「填了地址但群里没动静」的原因（地址失效、机器人被移出群、撞限流）
     * 只有企微的 errcode 说得清。这里不吞。
     */
    @PostMapping("/biz/notify/wecom/test")
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    public boolean testWecom() {
        String url = recipients.wecomWebhook(requireStore())
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        return sender.sendMarkdown(NotifyBizType.TEST,
                "**通知设置测试**\n> 看到这条，说明来单提醒能发到这个群", url);
    }

    /**
     * 当前门店 —— 由请求头 {@code X-Store-No} 指定。
     *
     * <p>**不回落到「主体下的第一家店」**：那会让店主在没选店的情况下
     * 悄悄改了另一家店的设置，而页面上看不出改的是谁。
     */
    private String requireStore() {
        String storeNo = BizContext.current().currentStoreNo();
        if (storeNo == null || storeNo.isBlank()) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return storeNo;
    }
}
