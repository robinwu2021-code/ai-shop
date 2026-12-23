package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizPerms;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 每个 {@code /biz} 端点都必须**明确**它要什么权限。
 *
 * <p>这条守卫的用法是**先让它红**：把每个端点该给谁列成下面这张表， 没在表里的端点直接报错。这样「哪些还没定权限」是可见的 —— 而不是靠人去逐个数几十个端点，数漏一个就是一个越权口子。
 *
 * <p><b>刻意不写端点总数</b>：写死的数字每加一个端点就过期一次， 而没有任何东西会提醒你改它。当前分布见 {@code
 * docs/technical/reference/B端功能点-权限码-页面.md} 的统计行。
 *
 * <p>将来加端点时它同样会红，逼加的人回答一句「这个该给谁」。 <b>这正是这类守卫存在的理由</b>：不是防止今天写错，是防止明天忘记。
 */
class BizEndpointPermTest {

    /** 不需要授权的端点：登录相关，以及「还不是商家的人」也要能用的那几个 */
    private static final Set<String> PUBLIC =
            Set.of(
                    // 本店适用的运费模板：平台定的价目，不含店的经营数据；发货设置（biz:store）与商品编辑（biz:goods）都要读
                    "/biz/store/{storeNo}/freight-template",
                    "/biz/freight-template/list",
                    "/biz/regions/search",
                    // 经营范围文字录入：一句话 → 区划/聚落码，读的同样只是公共主数据（TDD-经营范围文字录入）
                    "/biz/regions/parse",
                    "/biz/regions/path",
                    "/biz/geo/reverse",
                    "/biz/geo/geocode",
                    "/biz/geo/tips",
                    // 小区缓存：与 tips 同性质的主数据 —— 一片地方有哪些小区，不含任何一家店的数据。
                    // 写入那条也放这里：它写的是**地图返回的公共事实**，不是商家自己的东西，
                    // 而还没建店的申请人正需要它来挑经营范围
                    "/biz/geo/estates",
                    "/biz/geo/estates/counts",
                    "/biz/auth/login",
                    // 登录前滑块校验，与 SecurityConfig 的匿名登录入口保持一致。
                    "/biz/auth/captcha/challenge",
                    "/biz/auth/captcha/verify",
                    "/biz/auth/identities",
                    "/biz/auth/identities/enter",
                    "/biz/auth/identities/mine",
                    "/biz/auth/otp/send",
                    // 邮箱验证码（ADR-051）：与短信验证码同性质 —— 登录前发码，作用对象是填的那个邮箱
                    "/biz/auth/email-otp/send",
                    "/biz/auth/staff-login",
                    // 首次登录与忘记密码（TDD-POS统一登录与角色权限 S-2）：登录前发码与设密码，作用对象是填的那个号码
                    "/biz/auth/password/reset/otp",
                    "/biz/auth/password/reset",
                    // 店长授权（S-4）：调用者是本店成员（memberOfSelectedStore），店长权限由服务按店长本人现算
                    "/biz/auth/manager-grants",
                    "/biz/auth/manager-grants/offline",
                    // 终端退款申请（S-7）：有 mch:pay:refund，或凭对应该权限的一次性店长授权单 —— 两条路由服务按申请人现判，
                    // 不能挂单一权限码；查询给有退款或收款权限的人（控制器内判，缺权限仍回 70006）
                    "/biz/store-orders/{storeOrderNo}/terminal-refunds",
                    "/biz/store-orders/{storeOrderNo}/terminal-refunds/{refundAttemptNo}",
                    // 退回异常收款（P3 review B5）：同上，有退款权限或凭店长授权单
                    "/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return",
                    // 订单改造 C8 统一退款与查进度：退款要 mch:pay:refund，查给有退款或收款权限的人（控制器内判）
                    "/biz/store-orders/refunds",
                    "/biz/store-orders/refunds/get",
                    "/biz/store-orders/refunds/preview",
                    // /refunds/get 的 GET 写法（TDD-零售接口方法合规）
                    "/biz/store-orders/refund",
                    // Pocket 离线号段（22 号 D1）：登录到门店即可领，只开放注册表 offline=Y 的前缀，号码不是凭证
                    "/biz/number/segment/allocate",
                    // 储值金退款（22 号 D8）：同上，有 mch:pay:refund 或凭店长授权单，控制器内判
                    "/biz/stored-value/consumptions/order/{orderNo}/refund",
                    // 退出登录：作用对象是当前会话本身
                    "/biz/auth/logout",
                    // 设/查自己的登录密码：作用对象是**调用者本人**（SecurityUtils.currentUserNo），
                    // 拿不到别人的。挂 biz 权限码反而错了 —— 店员也该能给自己设密码，
                    // 而他一个 biz:* 都可能没有
                    "/biz/auth/password",
                    // 锁屏核对本人密码：同样只作用于调用者本人，不收 principal
                    "/biz/auth/verify-password",
                    // 本人登录凭证与注销：作用对象同样是调用者本人；员工会话只读，写操作在服务里回 10403
                    "/biz/auth/account",
                    // 员工本人改自己的密码与联络方式（A4、A5）：只认员工会话，无需权限码
                    "/biz/staff/me/password",
                    "/biz/staff/me/contact",
                    "/biz/auth/phone/change",
                    "/biz/auth/email/bind",
                    "/biz/auth/deregister/precheck",
                    "/biz/auth/deregister",
                    // near-pay BIZ: fresh host account authentication; all payment membership,
                    // action and store scope decisions belong to near-pay, never local biz:*.
                    "/biz/auth/session",
                    // Account-owned resources verify the real actor and ownership in the domain.
                    "/biz/app/legal-subjects",
                    "/biz/app/operating-entities",
                    "/biz/app/operating-entities/context",
                    "/biz/app/operating-entity",
                    "/biz/app/operating-entities/create-result",
                    // 旧路径别名，ai-shop-bapp 切换后删除（10-pocket接口对照表）
                    "/biz/app/operating-entities/{id}",
                    "/biz/app/operating-entities/create-results/{key}",
                    // Relay authenticates the account; PAY retains typed member and action checks.
                    "/biz/pay/v2/merchant-creations",
                    "/biz/pay/v2/merchant-creations/context",
                    "/biz/pay/v2/merchant-creations/by-request/{requestNo}",
                    "/biz/pay/v2/merchant-profile-revisions",
                    "/biz/pay/v2/merchant-profile-revisions/by-request/{requestNo}",
                    "/biz/pay/v2/memberships",
                    "/biz/pay/v2/capability-progress",
                    "/biz/pay/v2/merchant-channels",
                    "/biz/pay/v2/onboardings",
                    "/biz/pay/v2/onboardings/{no}",
                    "/biz/pay/v2/onboardings/{no}/draft",
                    "/biz/pay/v2/onboardings/{no}/draft/confirm",
                    "/biz/pay/v2/onboardings/{no}/newebpay-materials",
                    "/biz/pay/v2/onboardings/{no}/draft/commands/{requestNo}",
                    "/biz/pay/v2/onboardings/{no}/readiness",
                    "/biz/pay/v2/onboardings/{no}/files",
                    "/biz/pay/v2/onboardings/{no}/files/{fileNo}",
                    "/biz/pay/v2/onboardings/{no}/cancel",
                    // 入驻链路：申请人此刻还没有 merchantNo，一律 403 的话被驳回的人
                    // 就永远看不到驳回原因，闭环在这里断掉
                    "/biz/merchant/apply",
                    "/biz/merchant/profile",
                    // Original ownership command recovery is bound to authenticated USR+owner, without old store scope.
                    "/biz/merchant/store-claims/by-request/{requestNo}",
                    "/biz/merchant/store-claims/{claimNo}",
                    "/biz/merchant/store-claims/{claimNo}/resume",
                    "/biz/merchant/display-name",
                    /*
                     * 补勾《商家服务协议》（三期）。与上面同一条理由，而且更硬：
                     * **这个人多半是运营代他进件时凭手机号建出来的账号** ——
                     * 他名下还没有主体、一个 biz:* 码都没有，挂任何权限码都等于永远 403，
                     * 而那一勾是解锁后续的唯一一步，闭环当场断掉。
                     *
                     * 作用对象是调用者本人：后端取 SecurityUtils.currentUserNo()，
                     * 不接受「替谁勾」的参数 —— 开那个参数才是越权口子，
                     * 而那正是「运营不能替商户同意」在这一层的落点。
                     */
                    "/biz/merchant/agreement/accept",
                    // 无证照快速开店：**这条路存在的意义就是给「还没有任何主体的人」用的** ——
                    // 那时 BizContext.merchantNo 是空的，挂任何 biz:* 码都等于永远 403。
                    // 作用对象是调用者本人（SecurityUtils.currentUserNo），建出来的主体归他自己
                    "/biz/merchant/quick-start",
                    // 自查作用域：端上据此决定展示哪些入口，本身不含业务数据
                    "/biz/context",
                    // 「我能进哪几家店」——门店切换器要用，结果按 storeNos 裁剪。
                    // 要 biz:store 的话店员一家都切不了，而多门店授权正是为他准备的
                    "/biz/store/list",
                    // 跨证照的门店切换器（多证照）。与 /biz/store/list 同一个理由，
                    // 只是范围从「当前这张证照」扩到「我名下全部证照」——
                    // 它同样按 storeNos 口径裁剪，店员只拿到自己被授权的那几家。
                    // 挂 biz:store:admin 的话，「A 店店长 + B 店店员」这种人一家都切不了
                    "/biz/stores/mine",
                    // 主数据与上传：登录后人人可用，不含任何一家店的数据
                    // 行政区划与 /biz/communities 同性质：主数据，不含任何一家店的数据。
                    // 要 biz:store 的话，还没建店的申请人就挑不了经营范围
                    "/biz/category/tree",
                    "/biz/communities",
                    "/biz/regions",
                    // 村级词典（提报村时的名称联想）：与 /biz/regions 同性质的主数据，
                    // 入驻申请人挑经营范围前就可能用到
                    "/biz/regions/villages",
                    "/biz/upload/image",
                    // 消息收件箱：按当前 userNo 隔离，别人的本来就查不到。
                    // 要 biz 权限的话，收到「新订单」通知的店员反而打不开消息中心。
                    // 方法上挂的是 @perm.merchantAccount()：把「商家账号登录即可」写进代码，放行的人不变
                    "/biz/message",
                    "/biz/message/unread-count",
                    "/biz/message/{messageNo}/read",
                    "/biz/message/read-all",
                    // 订阅授权上报：攒的是当前登录者自己的额度（TDD-微信订阅消息优先 AC8）
                    "/biz/message/subscribe",
                    // 设备绑定：绑的是当前登录者自己的设备。要权限的话，
                    // 收「新订单」提醒的店员反而绑不上（ADR-018）
                    "/biz/push-token",
                    "/biz/push-token/unregister",
                    /*
                     * 通知设置（TDD-来单四渠道与商家通知设置）。同 /biz/message 的理由：
                     * 作用域由 BizContext.merchantNo 限住，改的永远是自己这家店的设置；
                     * 要权限码的话，恰恰是收不到来单提醒的那个人没法去把开关打开。
                     */
                    "/biz/notify/setting",
                    "/biz/notify/wecom",
                    "/biz/notify/wecom/test",
                    "/biz/notify/sms-phones",
                    "/biz/notify/email",
                    // 上面四个 PUT 的 POST 写法（TDD-零售接口方法合规）：同一个处理逻辑，同一判法
                    "/biz/notify/setting/update",
                    "/biz/notify/wecom/update",
                    "/biz/notify/sms-phones/update",
                    "/biz/notify/email/update");

    /**
     * 端点 → 需要的权限码。
     *
     * <p>分界线画在「出错的后果」上，判断依据见 {@code docs/requirements/三端角色权限功能对齐清单.md} §4。
     */
    private static final Map<String, String> REQUIRED =
            new LinkedHashMap<>() {
                {
                    // Entity-plan purchases keep the existing store-admin guard; resource ownership remains in the service.
                    put("/biz/plan/purchases", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/offers", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/cancel", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/cash-refunds", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/claims", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/evidence", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/evidence/content", BizPerms.STORE_ADMIN);
                    put("/biz/plan/purchases/{orderNo}/evidence/url", BizPerms.STORE_ADMIN);
                    // Method-specific pricing read/publish guards remain on each handler.
                    put("/biz/inventory/items/{item}/valuation", BizPerms.STOCK);
                    put("/biz/pricing/fee-rules/{ruleNo}", BizPerms.PRICING_CONFIG_PUBLISH);
                    put(
                            "/biz/pricing/fee-scopes/{scopeNo}/adjustments",
                            BizPerms.PRICING_CONFIG_READ);
                    put(
                            "/biz/pricing/fee-scopes/{scopeNo}/adjustments/{applicationNo}:apply",
                            BizPerms.PRICING_CONFIG_PUBLISH);
                    // These sensitive print operations additionally require PRINT_DEVICE in their
                    // annotations.
                    put("/biz/print/agents/{agentNo}/credential-rotations", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/agents/{agentNo}/revocations", BizPerms.PRINT_RESOLVE);
                    put(
                            "/biz/print/printers/{printerNo}/connection-changes",
                            BizPerms.PRINT_RESOLVE);
                    put(
                            "/biz/print/printers/{printerNo}/credential-rotations",
                            BizPerms.PRINT_RESOLVE);
                    put(
                            "/biz/print/printers/{printerNo}/uncertainty-resolutions",
                            BizPerms.PRINT_RESOLVE);
                    // Print center (HTTP method-specific permissions remain enforced by controller
                    // annotations).
                    put("/biz/print/adapters", BizPerms.PRINT_READ);
                    put("/biz/print/agents", BizPerms.PRINT_DEVICE);
                    put("/biz/print/agents/{agentNo}", BizPerms.PRINT_DEVICE);
                    put("/biz/print/agents/{agentNo}/enrollments", BizPerms.PRINT_DEVICE);
                    put("/biz/print/batches/{batchNo}", BizPerms.PRINT_READ);
                    put("/biz/print/exports", BizPerms.PRINT_EXPORT);
                    put("/biz/print/exports/{exportNo}", BizPerms.PRINT_EXPORT);
                    put("/biz/print/exports/{exportNo}/download-grants", BizPerms.PRINT_EXPORT);
                    put("/biz/print/monitor/alerts", BizPerms.PRINT_READ);
                    put("/biz/print/monitor/alerts/{alertKey}/ack", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/health", BizPerms.PRINT_READ);
                    put("/biz/print/jobs", BizPerms.PRINT_READ);
                    put("/biz/print/jobs/{jobNo}", BizPerms.PRINT_READ);
                    put("/biz/print/jobs/{jobNo}/attempts", BizPerms.PRINT_READ);
                    put("/biz/print/jobs/{jobNo}/cancellations", BizPerms.PRINT_SUBMIT);
                    put("/biz/print/jobs/{jobNo}/document", BizPerms.PRINT_READ);
                    put("/biz/print/jobs/{jobNo}/extra-copies", BizPerms.PRINT_EXTRA);
                    put("/biz/print/jobs/{jobNo}/manual-confirmations", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/jobs/{jobNo}/receipts", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/jobs/{jobNo}/reprints", BizPerms.PRINT_REPRINT);
                    put("/biz/print/jobs/{jobNo}/result-queries", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/jobs/{jobNo}/retries", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/jobs/{jobNo}/stale-releases", BizPerms.PRINT_RESOLVE);
                    put("/biz/print/orders/{orderNo}/summary", BizPerms.PRINT_READ);
                    put("/biz/print/invoices/{invoiceNo}/proof-history", BizPerms.PRINT_READ);
                    put("/biz/print/printers", BizPerms.PRINT_READ);
                    put("/biz/print/printers/{printerNo}", BizPerms.PRINT_READ);
                    put("/biz/print/printers/{printerNo}/probes", BizPerms.PRINT_DEVICE);
                    put("/biz/print/printers/{printerNo}/status-changes", BizPerms.PRINT_DEVICE);
                    put("/biz/print/printers/{printerNo}/test-jobs", BizPerms.PRINT_DEVICE);
                    put("/biz/print/reprints", BizPerms.PRINT_REPRINT);
                    // 零售小票并入打印任务（TDD-零售小票并入打印任务 §2）
                    put("/biz/print/ticket/list", BizPerms.PRINT_READ);
                    put("/biz/print/ticket/print", BizPerms.PRINT_SUBMIT);
                    put("/biz/print/ticket/reprint", BizPerms.PRINT_REPRINT);
                    put("/biz/print/ticket/local/report", BizPerms.PRINT_SUBMIT);
                    put("/biz/print/requests", BizPerms.PRINT_READ);
                    put("/biz/print/requests/{requestNo}", BizPerms.PRINT_READ);
                    put(
                            "/biz/print/requests/{requestNo}/generation-retries",
                            BizPerms.PRINT_RESOLVE);
                    put("/biz/print/routes/{routeNo}/versions/{versionNo}/dry-run", BizPerms.PRINT_CONFIG);
                    put("/biz/print/routes/{routeNo}/versions/{versionNo}/publish", BizPerms.PRINT_CONFIG);
                    put("/biz/print/routes", BizPerms.PRINT_CONFIG);
                    put("/biz/print/routes/{routeNo}/versions", BizPerms.PRINT_CONFIG);
                    put("/biz/print/scene-policies", BizPerms.PRINT_CONFIG);
                    put("/biz/print/scene-policies/{scene}", BizPerms.PRINT_CONFIG);
                    put("/biz/print/scenes", BizPerms.PRINT_READ);
                    put("/biz/print/scenes/{scene}/examples", BizPerms.PRINT_CONFIG);
                    put("/biz/print/scenes/{scene}/fields", BizPerms.PRINT_CONFIG);
                    put("/biz/print/simulations", BizPerms.PRINT_SIMULATE);
                    put("/biz/print/simulations/{simulationNo}", BizPerms.PRINT_SIMULATE);
                    put("/biz/print/template-resolutions/preview", BizPerms.PRINT_CONFIG);
                    put("/biz/print/templates/{templateNo}/versions/{versionNo}", BizPerms.PRINT_CONFIG);
                    put("/biz/print/templates/{templateNo}/versions/{versionNo}/preview", BizPerms.PRINT_CONFIG);
                    put("/biz/print/templates/{templateNo}/versions/{versionNo}/publish", BizPerms.PRINT_CONFIG);
                    put("/biz/print/templates", BizPerms.PRINT_CONFIG);
                    put("/biz/print/templates/{templateNo}/versions", BizPerms.PRINT_CONFIG);
                    // Resource registry uses stricter write permission; method security tests
                    // verify read/write separately.
                    // 发票（ADR-063）：同一路径上查与开分属两个码，这里登记读的那一个，开 / 作废在注解里各自判
                    // 门店零售单（TDD-统一订单与开票资料 P1）：建 / 取消用建单码，看单沿订单查看码，
                    // 补开票资料是开票前一步，用开票码（店员有）。改价、零税率 / 免税在服务里按行另判
                    put("/biz/order/summary", BizPerms.ORDER_VIEW);
                    // 金额统计看得到全店收退合计，用对账码；异常收款待办与确认退回都是退款动作
                    put("/biz/order/money-summary", BizPerms.PAY_STATEMENT);
                    put("/biz/store-orders/abnormal-payments", BizPerms.PAY_REFUND);
                    put("/biz/store-orders/abnormal-payments/return", BizPerms.PAY_REFUND);
                    put("/biz/store-orders", BizPerms.ORDER_CREATE);
                    put("/biz/store-orders/offline-import", BizPerms.ORDER_CREATE);
                    // 柜台服务端算价（TDD-零售柜台服务端算价）：试算、看报价、确认报价建单都用建单码；
                    // 改价与整单人工优惠在服务里按「这一单要不要」另判 biz:order:reprice
                    put("/biz/store-order/quote/create", BizPerms.ORDER_CREATE);
                    put("/biz/store-order/quote/get", BizPerms.ORDER_CREATE);
                    put("/biz/store-order/quote/confirm", BizPerms.ORDER_CREATE);
                    put("/biz/store-orders/{storeOrderNo}", BizPerms.ORDER_VIEW);
                    put("/biz/store-orders/{storeOrderNo}/invoice-data", BizPerms.INVOICE_ISSUE);
                    put("/biz/store-orders/{storeOrderNo}/cancel", BizPerms.ORDER_CREATE);
                    // 指定终端收款：复用收银台收款码（TDD-门店销售单指定终端收款，J-3）
                    put("/biz/store-orders/collections", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/split-plans/create", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/split-plans/get", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/split-plans/cancel", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/{storeOrderNo}/terminal-payments", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}", BizPerms.PAY_COLLECT);
                    put("/biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel", BizPerms.PAY_COLLECT);
                    // 发票设置优化 S8：店员可看账户与路由（GET 读码，POST 设置码；同一路径登记读的那一个）
                    put("/biz/invoice-channel-accounts", BizPerms.INVOICE_READ);
                    put("/biz/invoice-channel-accounts/{accountNo}/credentials", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-channel-accounts/{accountNo}/verification", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-channel-requests", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-channel-requests/{requestNo}/cancellation", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-channel-routes", BizPerms.INVOICE_READ);
                    put("/biz/invoice-channel-routes/activations", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-channel-routes/activations/check", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-applications", BizPerms.INVOICE_READ);
                    put("/biz/invoice-applications/{applicationNo}", BizPerms.INVOICE_READ);
                    put("/biz/invoice-applications/{applicationNo}/revisions", BizPerms.INVOICE_READ);
                    put("/biz/invoice-applications/{applicationNo}/events", BizPerms.INVOICE_READ);
                    put("/biz/invoice-applications/{applicationNo}/rejections", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-applications/{applicationNo}/cancellations", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-applications/{applicationNo}/issuances", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoices/{invoiceNo}/deliveries", BizPerms.INVOICE_READ);
                    put("/biz/invoices/{invoiceNo}/documents", BizPerms.INVOICE_READ);
                    put("/biz/invoices/{invoiceNo}/deliveries/{deliveryNo}/resends", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoices/{invoiceNo}/timeline", BizPerms.INVOICE_READ);
                    put("/biz/invoices", BizPerms.INVOICE_READ);
                    put("/biz/invoices/{invoiceNo}", BizPerms.INVOICE_READ);
                    put("/biz/invoices/{invoiceNo}/print-facts", BizPerms.INVOICE_READ);
                    put("/biz/invoices/buyer-preferences", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoices/upload-backlog", BizPerms.INVOICE_READ);
                    put("/biz/invoices/{invoiceNo}/void", BizPerms.INVOICE_VOID);
                    put("/biz/invoices/{invoiceNo}/allowances", BizPerms.INVOICE_VOID);
                    put("/biz/invoices/{invoiceNo}/retransmissions", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoices/{invoiceNo}/provider-checks", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void", BizPerms.INVOICE_VOID);
                    put("/biz/invoices/{invoiceNo}/revocation", BizPerms.INVOICE_VOID);
                    put("/biz/invoices/{invoiceNo}/reissue", BizPerms.INVOICE_ISSUE);
                    put("/biz/invoice-setup/profile", BizPerms.INVOICE_READ);
                    put("/biz/invoice-setup/ranges", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-setup/provider-verification", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-setup/provider-ranges", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-setup/providers", BizPerms.INVOICE_READ);
                    put("/biz/invoice-setup/provider-tracks", BizPerms.INVOICE_SETUP);
                    // 门店开票设定与常用品项（TDD-统一订单与开票资料 P2）：收银员要读（快选），改只给设置码；同一路径登记读的那一个
                    put("/biz/invoice-setup/store-settings", BizPerms.INVOICE_READ);
                    put("/biz/invoice-setup/store-items", BizPerms.INVOICE_READ);
                    put("/biz/invoice-setup/store-items/{storeItemNo}", BizPerms.INVOICE_SETUP);
                    put("/biz/pricing-tax-settings", BizPerms.PRICING_TAX_UPDATE);
                    put("/biz/pricing-tax-settings/reset", BizPerms.PRICING_TAX_UPDATE);
                    put("/biz/personnel/{personnelNo}/assignments", BizPerms.STORE_ADMIN);
                    put("/biz/personnel/{personnelNo}/account-links", BizPerms.STORE_ADMIN);
                    put("/biz/personnel/{personnelNo}/status-changes", BizPerms.STORE_ADMIN);
                    put("/biz/personnel/assignments", BizPerms.STORE_ADMIN);
                    put("/biz/personnel/account-links", BizPerms.STORE_ADMIN);
                    put("/biz/personnel/status-changes", BizPerms.STORE_ADMIN);
                    put("/biz/store-sales-catalog/versions", BizPerms.GOODS);
                    // ---- 进销存（inv_*，独立库）----
                    // 三档权限，判据是「这个动作能改什么」而不是「它在哪一屏」：
                    //   · biz:stock          改库存与开单 —— 店员与理货员每天的活
                    //   · biz:customer       报表与导出 —— 含毛利与销量，是**经营数据**，
                    //                        店员有 biz:stock 但不该看得到
                    //   · biz:store:admin    建仓与改发货源 —— 门店级配置，与改库存是两拨人
                    put("/biz/inventory/summary", BizPerms.STOCK);
                    put("/biz/inventory/balances", BizPerms.STOCK);
                    // 跨店总览。与 balances 同权：都是「看得见这家的货」，只是维度从「一个库位」换成「全部」
                    put("/biz/inventory/cross-store", BizPerms.STOCK);
                    put("/biz/inventory/items/{itemId}", BizPerms.STOCK);
                    put("/biz/inventory/ledger", BizPerms.STOCK);
                    // 开单时挑货。与 balances 同权：都是「看得见这家的货」
                    put("/biz/inventory/pickable", BizPerms.STOCK);
                    /*
                     * 供应商档案（S2/S5）。**与进货同一个码，不新造** ——
                     * 建供应商与记一笔进货是同一件事的两半，分成两个码的结果是
                     * 「能记账但选不到供应商」。
                     */
                    put("/biz/inventory/suppliers", BizPerms.STOCK);
                    put("/biz/inventory/suppliers/{no}", BizPerms.STOCK);
                    put("/biz/inventory/suppliers/{no}/active", BizPerms.STOCK);
                    /*
                     * 承运方只读列表。**在履约域不在进销存**，但判的是进销存的码 ——
                     * 它存在的唯一理由是调拨发货时选「谁在运」，而调拨本身就判 STOCK。
                     * 单为它造一个码，只会多出一种「能调拨但选不到承运方」的角色。
                     */
                    put("/biz/fulfillment/carriers", BizPerms.STOCK);
                    // 界面上的「改数」，底下是一次单件盘点 —— 便捷端点，不是第二条改余额的路
                    put("/biz/inventory/adjust", BizPerms.STOCK);
                    // 按条码找货：只读，与挑货同一档
                    put("/biz/inventory/items/by-barcode", BizPerms.STOCK);
                    // 记不记库存：看用库存的码（店员要看懂某件货为什么不在库存页），改用商品的码
                    put("/biz/inventory/category-setting", BizPerms.STOCK);
                    put("/biz/inventory/category-setting/{categoryNo}", BizPerms.GOODS);
                    put("/biz/goods/inv-mode", BizPerms.STOCK);
                    put("/biz/goods/{goodsNo}/inv-mode", BizPerms.GOODS);
                    // 门店库存同步（第二期）：看用库存的码，开同步 / 期初对齐 / 定线上放多少货是店主级
                    put("/biz/store/{storeNo}/stock-sync", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/stock-alignment", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/stock-alignment/confirm", BizPerms.STORE_ADMIN);
                    put("/biz/store/{storeNo}/stock-alignment/preview", BizPerms.STORE_ADMIN);
                    put("/biz/store/{storeNo}/stock-alignment/batch/{batchNo}", BizPerms.STOCK);
                    put(
                            "/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm",
                            BizPerms.STORE_ADMIN);
                    put("/biz/store/{storeNo}/stock-overview", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/stock-overview/batch", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/stock-reconcile", BizPerms.STORE_ADMIN);
                    put("/biz/store/{storeNo}/stock-reconcile/records", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/stock-reconcile/{operationNo}", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/sell-rules", BizPerms.STOCK);
                    // 门店收款方式（线下收款 / 货到付款）：看用门店的码，改是店主级（控制器里 PUT 挂 store:admin）
                    put("/biz/store/pay-setting", BizPerms.STORE);
                    // 发货设置（TDD-快递100商家寄件 §7）：读 biz:store、写 biz:store:admin，同收款设置
                    put("/biz/store/{storeNo}/ship-setting", BizPerms.STORE);
                    put("/biz/store/ship-setting", BizPerms.STORE);
                    // 门店代码（V357）：它是对外链接 /s/<代码> 里露出来的那一段，改掉等于换掉店铺的门牌 ——
                    // 店主级，与改店名（rename）同档，不是理货员能动的
                    put("/biz/store/slug", BizPerms.STORE_ADMIN);
                    // 商品支持哪几种付款：与上下架同档的经营开关，不进草稿、不重审
                    put("/biz/goods/{goodsNo}/pay-mode", BizPerms.GOODS);
                    // 线下卖出（第三期）：柜台每天在做的事，判库存的码 —— 要店主权限的话店里就没人记得上账
                    put("/biz/store/{storeNo}/offline-sale", BizPerms.STOCK);
                    put("/biz/store/{storeNo}/offline-sale/{docNo}/revoke", BizPerms.STOCK);
                    // 商品页读「这件货在进销存的账」。与 balances 同权：都是「看得见这家的货」
                    put("/biz/inventory/item-by-sku", BizPerms.STOCK);
                    // 设安全库存：判 STOCK 而不是更高的码 —— 阈值是理货员日常要调的东西
                    // （今天补了 5 袋、明天到货 50，线跟着动），与「改库存」同一档
                    put("/biz/inventory/safety-stock", BizPerms.STOCK);
                    put("/biz/inventory/counts", BizPerms.STOCK);
                    put("/biz/inventory/counts/{no}", BizPerms.STOCK);
                    put("/biz/inventory/counts/{no}/lines", BizPerms.STOCK);
                    put("/biz/inventory/counts/{no}/post", BizPerms.STOCK);
                    // 作废还在盘的那张单（c4f51800）：与同资源另外四条同一个码。
                    // **这不是放宽** —— 同一个 STOCK 已经能开单、填数、并且过账（post 才是不可逆
                    // 且动账面的那一步）。作废的权限严格弱于它已经有的，所以判 STOCK 不会让
                    // 任何人多拿到一样东西。⚠️ 代记：开这个端点的会话已结束，见 known-plural-paths.txt。
                    put("/biz/inventory/counts/{no}/void", BizPerms.STOCK);
                    put("/biz/inventory/inbounds", BizPerms.STOCK);
                    put("/biz/inventory/inbounds/{no}", BizPerms.STOCK);
                    put("/biz/inventory/inbounds/{no}/post", BizPerms.STOCK);
                    put("/biz/inventory/inbounds/{no}/void", BizPerms.STOCK);
                    // 出库单**不接受 purpose=SALE**（销售出库只能由预留 commit 产生），
                    // 这一条是 Service 里的闸门，不靠权限码兜
                    put("/biz/inventory/outbounds", BizPerms.STOCK);
                    put("/biz/inventory/outbounds/{no}/post", BizPerms.STOCK);
                    put("/biz/inventory/outbounds/{no}/void", BizPerms.STOCK);
                    put("/biz/inventory/documents", BizPerms.STOCK);
                    put("/biz/inventory/transfers", BizPerms.STOCK);
                    put("/biz/inventory/transfers/{no}", BizPerms.STOCK);
                    put("/biz/inventory/transfers/{no}/ship", BizPerms.STOCK);
                    put("/biz/inventory/transfers/{no}/receive", BizPerms.STOCK);
                    put("/biz/inventory/transfers/{no}/void", BizPerms.STOCK);
                    put("/biz/inventory/locations", BizPerms.STOCK);
                    put("/biz/inventory/locations/{id}/source", BizPerms.STORE_ADMIN);
                    put("/biz/inventory/report/monthly", BizPerms.CUSTOMER);
                    put("/biz/inventory/report/ranking", BizPerms.CUSTOMER);
                    put("/biz/inventory/export", BizPerms.CUSTOMER);

                    // ---- 履约：三种活面对三种对象 ----
                    // 证照识别：与「传资质证件」同一档 —— 能传证的人才能让系统替他读证。
                    // 它不落任何东西（不写库、不进桶），但读到的是身份证与执照的完整字段，
                    // 所以不能按 PUBLIC 放行
                    put("/biz/qualifications/recognize", BizPerms.STORE);

                    // ---- 履约：三种活面对三种对象 ----
                    put("/biz/pickup/arrived", BizPerms.RECEIVE);
                    put("/biz/pickup/picking", BizPerms.RECEIVE);
                    put("/biz/pickup/{orderNo}/report", BizPerms.RECEIVE);
                    put("/biz/pickup/verify", BizPerms.VERIFY);
                    put("/biz/pickup/verify/batch", BizPerms.VERIFY);
                    put("/biz/pickup/verify/search", BizPerms.VERIFY);
                    put("/biz/pickup/orders", BizPerms.VERIFY);
                    put("/biz/pickup/overview", BizPerms.VERIFY);
                    put("/biz/order/{subOrderNo}/ship", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/prepare", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/fulfillment-options", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/fulfillment-change", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/ship/precheck", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/waybill", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/delivered", BizPerms.SHIP);
                    // 快递代下单（TDD-快递100商家寄件）：叫快递就是发货的另一种做法，与发货同一个权限
                    put("/biz/order/{subOrderNo}/express", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/express/quotes", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/express/cancel", BizPerms.SHIP);
                    put("/biz/order/{subOrderNo}/confirm-offline-pay", BizPerms.RECEIVE);

                    // ---- 订单与经营数据 ----
                    put("/biz/order", BizPerms.ORDER_VIEW);
                    put("/biz/order/{subOrderNo}", BizPerms.ORDER_VIEW);
                    put("/biz/order/{subOrderNo}/full", BizPerms.ORDER_VIEW);
                    // 物流轨迹（TDD-物流模块 B2）：看订单的人就能看物流
                    put("/biz/order/{subOrderNo}/trace", BizPerms.ORDER_VIEW);
                    put("/biz/order/{subOrderNo}/inventory-trace", BizPerms.ORDER_VIEW);
                    put("/biz/order/worklist", BizPerms.ORDER_VIEW);
                    put("/biz/order/delivery-tasks", BizPerms.DELIVERY_SELF);
                    put("/biz/order/delivery-completions", BizPerms.DELIVERY_SELF);
                    put("/biz/order/delivery-task/assign", BizPerms.SHIP);
                    put("/biz/order/delivery-task/cancel", BizPerms.SHIP);
                    put("/biz/order/store-delivery-task/list", BizPerms.SHIP);
                    put("/biz/order/delivery-task/courier/list", BizPerms.SHIP);
                    put("/biz/order/delivery-task/start", BizPerms.DELIVERY_SELF);
                    put("/biz/review/replies", BizPerms.REVIEW);
                    put("/biz/order/{subOrderNo}/logistics-updates", BizPerms.ORDER_VIEW);
                    put("/biz/dashboard/stats", BizPerms.CUSTOMER);
                    put("/biz/customers", BizPerms.CUSTOMER);
                    // 跨店总览与对比（B-11.12.5/6）：同样是经营数据，与 /biz/dashboard/stats 同一档。
                    // **不新造码** —— 「跨店」是数据的范围，不是一类新的东西；
                    // 造一个 biz:cross-store 会让老板必须给店长两个码才能看同一批数字。
                    // 能不能看是这个码管的，**买没买是能力位管的**，两道门正交（见控制器注释）
                    put("/biz/cross-store/overview", BizPerms.CUSTOMER);
                    put("/biz/cross-store/compare", BizPerms.CUSTOMER);
                    // 报表（R1 近几日）：与 /biz/dashboard/stats 同一类经营数据，同一个码。
                    // **不新造码** —— 这里没有新的授权语义：能看经营数据的人就该看得到它的历史。
                    put("/biz/report/daily", BizPerms.CUSTOMER);
                    put("/biz/report/goods", BizPerms.CUSTOMER);
                    put("/biz/report/monthly", BizPerms.CUSTOMER);

                    // ---- 商品：改库存与改价是两件事 ----
                    put("/biz/goods", BizPerms.STOCK);
                    put("/biz/payment/shift-cash", BizPerms.POS_SHIFT_OWN);
                    // 班次、钱箱、日结（TDD-班次钱箱日结上服务端 §2.6）：动别人的班另由服务判「看别人的班次」
                    put("/biz/cash-shift/open", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-shift/close", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-shift/current", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-shift/get", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-shift/list", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-entry/create", BizPerms.POS_CASH_OUT);
                    put("/biz/cash-entry/list", BizPerms.POS_SHIFT_OWN);
                    put("/biz/cash-count/create", BizPerms.POS_SHIFT_OWN);
                    put("/biz/day-close/create", BizPerms.POS_SHIFT_DAYEND);
                    put("/biz/day-close/get", BizPerms.POS_SHIFT_DAYEND);
                    put("/biz/day-close/list", BizPerms.POS_SHIFT_DAYEND);
                    put("/biz/register/hold-claims", BizPerms.CASH_RECEIVE);
                    put("/biz/register/hold-releases", BizPerms.CASH_RECEIVE);
                    put("/biz/register/hold-payments", BizPerms.CASH_RECEIVE);
                    put("/biz/register/products", BizPerms.ORDER_CREATE);
                    put("/biz/goods/{goodsNo}", BizPerms.STOCK);
                    put("/biz/goods/{goodsNo}/stock", BizPerms.STOCK);
                    put("/biz/goods/{goodsNo}/store-stock", BizPerms.STOCK);
                    // 改价是定价权，与补货不是一回事 —— 挂 biz:goods 而不是 biz:stock
                    put("/biz/goods/{goodsNo}/store-price", BizPerms.GOODS);
                    // 提交审核与改截单都是「商品」这一档：能建品的人才谈得上提交与改截单
                    put("/biz/goods/{goodsNo}/submit", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/publish", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/publish-preview", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/revisions", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/revisions/{revisionNo}", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/revisions/{revisionNo}/fork", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/draft", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/draft/discard", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/presale", BizPerms.GOODS);
                    put("/biz/goods/save", BizPerms.GOODS);
                    put("/biz/goods/{goodsNo}/toggle", BizPerms.GOODS);
                    put("/biz/goods/recognize", BizPerms.GOODS);
                    // 自动生成图文详情：写的是这家店的商品文案，与建品同一档权限。
                    // 店员（只有 biz:stock）不该能改商品文案
                    put("/biz/goods/describe", BizPerms.GOODS);
                    put("/biz/goods/parse-text", BizPerms.GOODS); // C-AC 快速录入·文字识别
                    put("/biz/goods/zip-plan", BizPerms.GOODS); // 压缩包导入·文件结构归到主图/详情（TDD-商品压缩包导入）
                    // 压缩包导入·服务端解压（小程序端没有本地解压能力）。比 zip-plan 更重：它**真的往媒体库写**，
                    // 所以不能放 PUBLIC —— 登录即可的话，任何商家账号都能拿这个口子往公开桶里塞东西
                    put("/biz/goods/zip-import", BizPerms.GOODS);
                    /*
                     * 规格模板：**从 PUBLIC 移过来的**（2026-08-21）。
                     *
                     * 它此前与类目树、行政区划放在一起，理由是「主数据，不含任何一家店的数据」——
                     * 那句话只对 GET 成立。POST 写的是 `scope=MERCHANT` + `entity_no=当前商家` 的行，
                     * 是这家店的数据；而这张表按路径判权，两个方法只能同进同退。
                     *
                     * 同进同退选 GOODS 而不是留在 PUBLIC：规格模板是建品链路的一环，
                     * 只能改库存的角色（配送员、客服）本来就建不了品，读不到模板没有损失；
                     * 反过来留在 PUBLIC，任何持有 B 端会话的子账号都能给这家店塞模板。
                     */
                    put("/biz/spec-templates", BizPerms.GOODS);
                    // 商品参数（V250）：与销售规格同一条权限 —— 都是建品链路的一环
                    put("/biz/spec-props", BizPerms.GOODS);
                    put("/biz/pickable-props", BizPerms.GOODS);
                    // 自定义规格（V195 的商家覆盖层）：与建品同一个码 —— 能建商品就能给它加一档规格，
                    // 单独开一个码只会让「建品」这件事需要两个授权
                    // 我的资质：与门店设置同一个码 —— 传证是店主的事，而 biz:store 正是那条线
                    put("/biz/qualifications", BizPerms.STORE);
                    put("/biz/qualifications/save", BizPerms.STORE);
                    put("/biz/spec-values", BizPerms.GOODS);
                    put("/biz/spec-dims", BizPerms.GOODS);
                    // 「我的规格」：看自己建的维度、改名、停用。都是商品域的事，同一档权限
                    put("/biz/my-spec-dims", BizPerms.GOODS);
                    put("/biz/store-spec-dims", BizPerms.GOODS);
                    put("/biz/spec-override/{categoryNo}", BizPerms.GOODS);
                    put("/biz/spec-dims/{dimNo}/values", BizPerms.GOODS);
                    // 商品编码批量导入导出（P4）：改的是商品数据，用同一个码
                    put("/biz/sku-identity/export", BizPerms.GOODS);
                    put("/biz/sku-identity/import/plan", BizPerms.GOODS);
                    put("/biz/sku-identity/import", BizPerms.GOODS);
                    // 绑条码：判 GOODS 不是 STOCK —— 它改的是**商品**上的一列（prd_sku.barcode），
                    // 与批量导入同一张表同一批人。理货员扫得了码（找货判 STOCK），
                    // 但把码绑到哪件商品上是商品的事
                    put("/biz/sku-identity/barcode", BizPerms.GOODS);
                    put("/biz/sku-identity/barcode/list", BizPerms.GOODS);
                    put("/biz/sku-identity/barcode/delete", BizPerms.GOODS);
                    put("/biz/sku-identity/barcode/primary/update", BizPerms.GOODS);
                    // 按码找商品：收银、商品、库存三种岗位有其一即可（canAnyBiz），这里登记收银那个
                    put("/biz/sku-identity/lookup", BizPerms.ORDER_CREATE);
                    put("/biz/my-spec-dims/{dimNo}/rename", BizPerms.GOODS);
                    put("/biz/my-spec-dims/{dimNo}/archive", BizPerms.GOODS);
                    // 标准品搜索（TDD-标准品库）：建品链路的一环，与规格模板同一档 ——
                    // 只能改库存的角色（配送员、客服）建不了品，也就用不上标准品
                    put("/biz/spu-std", BizPerms.GOODS);

                    // Same resource has read/write methods; registry records the stricter
                    // permission.
                    put("/biz/entitlement-templates", BizPerms.ENT_TEMPLATE_WRITE);
                    put(
                            "/biz/entitlement-templates/{templateNo}/draft",
                            BizPerms.ENT_TEMPLATE_WRITE);
                    put(
                            "/biz/entitlement-templates/{templateNo}/publish",
                            BizPerms.ENT_TEMPLATE_PUBLISH);
                    put(
                            "/biz/entitlement-templates/{templateNo}/status",
                            BizPerms.ENT_TEMPLATE_PUBLISH);
                    put(
                            "/biz/entitlement-templates/{templateNo}/issue-policy",
                            BizPerms.ENT_ISSUE_MANAGE);
                    put("/biz/entitlement-issue-batches", BizPerms.ENT_ISSUE);
                    put("/biz/entitlement-issue-batches/{batchNo}", BizPerms.ENT_READ);
                    put("/biz/card-product-bindings", BizPerms.GOODS);
                    put("/biz/entitlement-uses/preview", BizPerms.ENT_USE);
                    put("/biz/entitlement-uses", BizPerms.ENT_USE);
                    put("/biz/entitlement-uses/{operationNo}", BizPerms.ENT_READ);
                    put("/biz/entitlement-uses/{operationNo}/cancel", BizPerms.ENT_USE);
                    put("/biz/entitlement-usage", BizPerms.ENT_READ);
                    put("/biz/stored-value/context", BizPerms.SV_PLAN_READ);
                    put("/biz/stored-value/plans", BizPerms.SV_PLAN_MANAGE);
                    put("/biz/stored-value/plans/{planNo}", BizPerms.SV_PLAN_READ);
                    put("/biz/stored-value/plans/{planNo}/status", BizPerms.SV_PLAN_MANAGE);
                    put("/biz/stored-value/account-directory", BizPerms.SV_ACCOUNT_READ);
                    put("/biz/stored-value/accounts/{accountRef}", BizPerms.SV_ACCOUNT_READ);
                    put("/biz/stored-value/records", BizPerms.SV_ACCOUNT_READ);
                    put("/biz/stored-value/records/{recordNo}", BizPerms.SV_ACCOUNT_READ);
                    put("/biz/stored-value/plan-recharges", BizPerms.SV_RECHARGE_CREATE);
                    put("/biz/stored-value/plan-recharges/{rechargeNo}", BizPerms.SV_RECHARGE_READ);
                    put(
                            "/biz/stored-value/plan-recharges/{rechargeNo}/submit",
                            BizPerms.SV_RECHARGE_CREATE);
                    put(
                            "/biz/stored-value/plan-recharges/{rechargeNo}/receive",
                            BizPerms.SV_RECHARGE_RECEIVE);
                    put(
                            "/biz/stored-value/plan-recharges/{rechargeNo}/cancel",
                            BizPerms.SV_RECHARGE_CREATE);
                    put("/biz/stored-value/plan-recharges/resolve", BizPerms.SV_RECHARGE_CREATE);
                    put(
                            "/biz/stored-value/plan-recharges/cancel-create",
                            BizPerms.SV_RECHARGE_CREATE);
                    put("/biz/stored-value/accounts", BizPerms.SV_ACCOUNT_READ);
                    put("/biz/stored-value/consumptions", BizPerms.SV_CONSUME_CREATE);
                    put("/biz/stored-value/consumptions/preview", BizPerms.SV_CONSUME_CREATE);
                    put("/biz/stored-value/recharges", BizPerms.SV_RECHARGE_CREATE);
                    put("/biz/stored-value/recharges/{rechargeNo}", BizPerms.SV_RECHARGE_READ);
                    put(
                            "/biz/stored-value/recharges/{rechargeNo}/cancel",
                            BizPerms.SV_RECHARGE_CREATE);
                    put(
                            "/biz/stored-value/recharges/{rechargeNo}/submit",
                            BizPerms.SV_RECHARGE_CREATE);
                    put(
                            "/biz/stored-value/recharges/{rechargeNo}/receive",
                            BizPerms.SV_RECHARGE_RECEIVE);
                    put("/biz/entitlements/{instanceNo}", BizPerms.ENT_READ);

                    // ---- 营销与报价：都是对钱的承诺 ----
                    put("/biz/groups", BizPerms.CAMPAIGN);
                    // 团详情与散团（s10）：散团会给参团买家退款，与开团同一档
                    put("/biz/group/{groupNo}", BizPerms.CAMPAIGN);
                    put("/biz/group/pickups", BizPerms.CAMPAIGN);
                    // 平台活动报名（s27 · s28）：承诺的是「每单我出多少」，与建活动同一档
                    put("/biz/platform-activity", BizPerms.CAMPAIGN);
                    put("/biz/platform-activity/{activityNo}", BizPerms.CAMPAIGN);
                    put("/biz/platform-activity/{activityNo}/enrollment", BizPerms.CAMPAIGN);
                    put("/biz/platform-activity/{activityNo}/withdraw", BizPerms.CAMPAIGN);
                    put("/biz/group/{groupNo}/dissolve", BizPerms.CAMPAIGN);
                    put("/biz/group-request/pool", BizPerms.CAMPAIGN);
                    put("/biz/group-request/{requestNo}/quote", BizPerms.CAMPAIGN);
                    put("/biz/quote/{quoteNo}/revise", BizPerms.CAMPAIGN);

                    // ---- 评价与售后：对着顾客说话 ----
                    put("/biz/review", BizPerms.REVIEW);
                    put("/biz/review/appeals", BizPerms.REVIEW);
                    put("/biz/review/{reviewNo}", BizPerms.REVIEW);
                    put("/biz/review/{reviewNo}/reply", BizPerms.REVIEW);
                    put("/biz/review/{reviewNo}/appeal", BizPerms.REVIEW);
                    put("/biz/after-sale", BizPerms.AFTERSALE);
                    put("/biz/after-sale/worklist", BizPerms.AFTERSALE);
                    put("/biz/after-sale/{afterSaleNo}", BizPerms.AFTERSALE);
                    put("/biz/after-sale/by-order/{subOrderNo}", BizPerms.AFTERSALE);
                    put("/biz/after-sale/{afterSaleNo}/approve", BizPerms.AFTERSALE);
                    put("/biz/after-sale/{afterSaleNo}/reject", BizPerms.AFTERSALE);
                    put("/biz/after-sale/{afterSaleNo}/receive", BizPerms.AFTERSALE);
                    put("/biz/after-sale/{afterSaleNo}/confirm-refund", BizPerms.AFTERSALE);

                    // ---- 门店经营面 ----
                    put("/biz/store", BizPerms.STORE);
                    // 范围预览：只读、不写库，但读的是这家主体的经营范围与买家分布 —— 与改范围同一把钥匙
                    put("/biz/store/scope-preview", BizPerms.STORE);
                    // 会员（P1）：沿用客户资产那个码 —— 会员就是「我的客户」那一页的升级版
                    put("/biz/members", BizPerms.CUSTOMER);
                    put("/biz/member-code/resolve", BizPerms.CUSTOMER);
                    put("/biz/members/stats", BizPerms.CUSTOMER);
                    put("/biz/members/{memberNo}", BizPerms.CUSTOMER);
                    // 录入与标签（P2）：同一屏、同一批人、同一个码
                    put("/biz/members/tags", BizPerms.CUSTOMER);
                    put("/biz/member-tags", BizPerms.CUSTOMER);
                    put("/biz/member-tags/{tagNo}", BizPerms.CUSTOMER);
                    put("/biz/member-tags/{tagNo}/merge", BizPerms.CUSTOMER);
                    put("/biz/member-segments", BizPerms.CUSTOMER);
                    put("/biz/member-segments/{segmentNo}/remove", BizPerms.CUSTOMER);
                    put("/biz/member-segments/preview", BizPerms.CUSTOMER);
                    // 会员标签与定向营销 批 B：选人试算、批量打标、标签用在哪、人群详情 —— 都是「看会员」的动作
                    put("/biz/members/audience-preview", BizPerms.CUSTOMER);
                    put("/biz/members/tags/batch", BizPerms.CUSTOMER);
                    put("/biz/member-tags/{tagNo}/usage", BizPerms.CUSTOMER);
                    put("/biz/member-segments/{segmentNo}", BizPerms.CUSTOMER);
                    // 同一路径两个方法两种权限：读是 biz:customer，改是 biz:store:admin
                    // （改口径会改变全主体「新客」的含义）。表里按更严的那个记
                    put("/biz/member-settings", BizPerms.STORE_ADMIN);
                    put("/biz/member-grade/get", BizPerms.CUSTOMER);
                    put("/biz/member-grade/publish", BizPerms.STORE_ADMIN);
                    put("/biz/member-grade/stop", BizPerms.STORE_ADMIN);
                    // 券是花钱的东西，与看会员不是一件事：店员该能看名单，不该能发券
                    put("/biz/coupons", BizPerms.CAMPAIGN);
                    put("/biz/coupons/{couponNo}", BizPerms.CAMPAIGN);
                    put("/biz/coupons/{couponNo}/status", BizPerms.CAMPAIGN);
                    put("/biz/coupons/{couponNo}/issue", BizPerms.CAMPAIGN);
                    put("/biz/coupon-issues", BizPerms.CAMPAIGN);
                    put("/biz/coupon/usage/list", BizPerms.CAMPAIGN);
                    // 核销的人是收银台前的店员，不是建券的老板 —— 与自提核销同一个码
                    put("/biz/coupon-redeem/{code}", BizPerms.VERIFY);
                    put("/biz/coupon-redeem", BizPerms.VERIFY);
                    put("/biz/activity-presets", BizPerms.CAMPAIGN);
                    put("/biz/card-product-presets", BizPerms.GOODS);
                    put("/biz/marketing-summary", BizPerms.CAMPAIGN);
                    put("/biz/activities/{activityNo}/effect", BizPerms.CAMPAIGN);
                    put("/biz/activities/{activityNo}/publish", BizPerms.CAMPAIGN);
                    put("/biz/activities", BizPerms.CAMPAIGN);
                    put("/biz/activities/{activityNo}", BizPerms.CAMPAIGN);
                    put("/biz/activities/{activityNo}/status", BizPerms.CAMPAIGN);
                    put("/biz/activity-conflicts", BizPerms.CAMPAIGN);
                    // 社区集单的期与营销入口：期是活动的实例，能建集单活动的人就该能处理它的期
                    put("/biz/marketing/summary", BizPerms.CAMPAIGN);
                    put("/biz/period", BizPerms.CAMPAIGN);
                    put("/biz/period/{periodNo}", BizPerms.CAMPAIGN);
                    put("/biz/period/{periodNo}/cutoff", BizPerms.CAMPAIGN);
                    put("/biz/period/{periodNo}/decision", BizPerms.CAMPAIGN);
                    put("/biz/period/{periodNo}/purchase-lines", BizPerms.CAMPAIGN);
                    // 试算给看会员的人（店员）；真发要 campaign —— 给几百人推消息不是店员该按的
                    put("/biz/member-reach/plan", BizPerms.CUSTOMER);
                    put("/biz/member-reach/send", BizPerms.CAMPAIGN);
                    put("/biz/member-reach/schedule", BizPerms.CAMPAIGN);
                    put("/biz/member-reach/task/{taskNo}/cancel", BizPerms.CAMPAIGN);
                    put("/biz/member-reach/task", BizPerms.CUSTOMER);
                    put("/biz/member-reach/task/{taskNo}", BizPerms.CUSTOMER);
                    // 只改公告：与整份门面同一个码 —— 它写的是同一张表的同一家店
                    put("/biz/store/announcement", BizPerms.STORE);
                    // 删一条常用语：还是那张表那一家店，同一个码
                    put("/biz/store/announcement/recent/remove", BizPerms.STORE);
                    // 门店送货方式（方案 v4）：GET/PUT 同路径同进退，都归门店管理面
                    put("/biz/store/fulfillment", BizPerms.STORE);
                    // POS 端入口：收银岗位（CommerceEndController#pos）
                    put("/biz/stores/{storeNo}/pos/access", BizPerms.RECEIVE);
                    // 预约排期与送货方式同类：都是「这家店怎么履约」的配置，所以共用 STORE
                    put("/biz/stores/{storeNo}/appointment-slots", BizPerms.STORE);
                    put("/biz/appointment-slots/{slotNo}/close", BizPerms.STORE);
                    put("/biz/pickup-points/candidates", BizPerms.STORE);
                    put("/biz/pickup-points", BizPerms.STORE);
                    // 提报新社区与设经营范围是同一件事的两半：能决定「我做哪儿」的人，
                    // 才该能提「这儿还没开」
                    put("/biz/communities/apply", BizPerms.STORE);
                    put("/biz/communities/applies", BizPerms.STORE);
                    // 地图上点中的小区直接开通：它写的是主数据（建一条聚落），
                    // 但触发它的动作就是「设经营范围」—— 与提报同一半，权限也该同一个
                    put("/biz/communities/from-map", BizPerms.STORE);
                    put("/biz/store/qrcode", BizPerms.STORE);
                    put("/biz/store/share-kit", BizPerms.STORE);
                    // 分享海报：与 share-kit 是同一件事的两种载体（一句文案 / 一张图），权限同档
                    put("/biz/store/poster", BizPerms.STORE);
                    put("/biz/delivery/rule", BizPerms.STORE);

                    // ---- 门店结构：改的是主体 ----
                    put("/biz/store/create", BizPerms.STORE_ADMIN);
                    put("/biz/store/rename", BizPerms.STORE_ADMIN);
                    put("/biz/store/settings/basic", BizPerms.STORE_ADMIN);
                    // 联系人与基本资料同档：改的是对外展示的主体联系信息
                    put("/biz/store/settings/contact", BizPerms.STORE_ADMIN);
                    put("/biz/store/settings/hours", BizPerms.STORE);
                    put("/biz/store/status", BizPerms.STORE_ADMIN);
                    put("/biz/store/default", BizPerms.STORE_ADMIN);
                    put("/biz/store/payment", BizPerms.STORE_ADMIN);
                    // 货架读：店长要看得见本店卖哪几类；改货架是店铺配置，收紧到 STORE_ADMIN
                    put("/biz/store/categories", BizPerms.STORE);
                    put("/biz/store/{storeNo}/categories", BizPerms.STORE);
                    put("/biz/auth/pos-pin", BizPerms.ORDER_VIEW);
                    put("/biz/auth/pos-pin/policy", BizPerms.STORE_ADMIN);
                    put("/biz/auth/pos-pin/verify", BizPerms.ORDER_VIEW);
                    put("/biz/auth/pos-pin/recovery/methods", BizPerms.ORDER_VIEW);
                    put("/biz/auth/pos-pin/recovery/challenges", BizPerms.ORDER_VIEW);
                    put("/biz/auth/pos-pin/recovery/challenges/{challengeId}/verify", BizPerms.ORDER_VIEW);
                    put("/biz/auth/pos-pin/recovery", BizPerms.ORDER_VIEW);
                    put("/biz/staff", BizPerms.STORE_ADMIN);
                    put("/biz/staff/status", BizPerms.STORE_ADMIN);
                    put("/biz/staff/{mchAccountNo}/status", BizPerms.STORE_ADMIN); // 旧路径别名，pocket 切换后删除
                    put("/biz/staff/store", BizPerms.STORE_ADMIN);
                    put("/biz/staff/{mchAccountNo}/store", BizPerms.STORE_ADMIN); // 旧路径别名，pocket 切换后删除
                    put("/biz/staff/login", BizPerms.STORE_ADMIN);
                    put("/biz/staff/password", BizPerms.STORE_ADMIN);
                    // 「谁给谁加了什么权限」本身就是权限信息：能看它的人不该比能改它的人多
                    put("/biz/staff/logs", BizPerms.STORE_ADMIN);
                    // 加员工页的默认员工编号（19 号方案 A9）：与加员工同一权限
                    put("/biz/staff/next-employee-code", BizPerms.STORE_ADMIN);
                    put("/biz/staff/password-target", BizPerms.STAFF_PWD_RESET);
                    put("/biz/staff/temp-password", BizPerms.STAFF_PWD_RESET);   // 19 号方案 A12：老板（*）或店长
                    put("/biz/staff/contact", BizPerms.STORE_ADMIN);             // 19 号方案 A13
                    // 角色定义（V71 自定义角色）。与员工管理同一档 ——
                    // **能改角色 = 能一次性改掉所有持有者的能力**，比给某个人授权影响更大
                    put("/biz/roles", BizPerms.STORE_ADMIN);
                    put("/biz/role-templates", BizPerms.STORE_ADMIN);
                    put("/biz/role-template/adopt", BizPerms.STORE_ADMIN);
                    put("/biz/role-template/diff", BizPerms.STORE_ADMIN);
                    put("/biz/role-template/apply", BizPerms.STORE_ADMIN);
                    put("/biz/role-perms", BizPerms.STORE_ADMIN);
                    put("/biz/role", BizPerms.STORE_ADMIN);
                    put("/biz/role/{roleCode}", BizPerms.STORE_ADMIN); // 旧路径别名，pocket 切换后删除
                    put("/biz/role/delete", BizPerms.STORE_ADMIN);
                    put("/biz/role/{roleCode}/delete", BizPerms.STORE_ADMIN); // 旧路径别名，pocket 切换后删除

                    // ---- 钱 ----
                    // 提现（V288 新增）：与结算同一把权限 —— 能看账的才能提钱
                    // 商家端支付（TDD-支付服务-I5接入层 S8）：默认只有主体属主；店长也不碰钱
                    // M5a.5：同一组能力改走业务服务 /biz/payment（旧 /biz/pay 过渡一个版本后删），码逐个对应
                    put("/biz/payment/terminal-profile", BizPerms.PAY_COLLECT);
                    put("/biz/payment/collection", BizPerms.PAY_COLLECT);
                    put("/biz/payment/refund", BizPerms.PAY_REFUND);
                    put("/biz/payment/statement", BizPerms.PAY_STATEMENT);
                    put("/biz/payment/qr-code", BizPerms.PAY_QR);
                    put("/biz/payment/qr-code/disabled", BizPerms.PAY_QR);
                    put("/biz/payment/app-grant", BizPerms.PAY_APP_GRANT);
                    put("/biz/payment/app-grant/{appNo}", BizPerms.PAY_APP_GRANT);
                    // 「收款」Tab（TDD-B端收款订单与商城接口对齐 P1）：列表、查找、详情、查单只读；汇总仍归看账的码
                    put("/biz/payment/orders", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/events", BizPerms.PAY_ORDER_VIEW);
                    // 实时通知（TDD-实时通知模块SSE §2.10）：门店端建连与确认收件箱消息；能收哪些业务另由归属域授权
                    put("/biz/realtime/stream", BizPerms.RECEIVE);
                    put("/biz/realtime/ack", BizPerms.RECEIVE);
                    put("/biz/payment/collect-status", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/orders/lookup", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/orders/{payOrderNo}", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/orders/{payOrderNo}/query", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/orders/summary", BizPerms.PAY_STATEMENT);
                    // 门店收银台（TDD-门店收银台与付款链接 L3–L5）：记录只读跟「收款」Tab 同码；再次分享、作废与生成同码
                    put("/biz/payment/links", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/links/{payOrderNo}/reissue", BizPerms.PAY_COLLECT);
                    put("/biz/payment/links/{payOrderNo}/void", BizPerms.PAY_COLLECT);
                    // App 外收款记录（TDD-商户App外部记账）：GET 列表读 PAY_ORDER_VIEW；POST 的付款方式规则由 ApiActionGuardTest 逐项验证
                    // 门店付款方式（TDD-门店付款方式-App设置）：GET 与 PUT 同一码，只给主体属主
                    put("/biz/payment/store-method", BizPerms.PAY_STORE_METHOD);
                    put("/biz/payment/store-method-preference", BizPerms.PAY_STORE_METHOD);
                    put("/biz/payment/offline-records", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/offline-records/summary", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/payment/offline-records/{recordNo}/correct", BizPerms.PAY_OFFLINE_MANAGE);
                    put("/biz/payment/offline-records/{recordNo}/void", BizPerms.PAY_OFFLINE_MANAGE);
                    put("/biz/payment/offline-records/{recordNo}/refund", BizPerms.CASH_REFUND);
                    // 进项票是财务的事，与结算单同一档：能看账的人才该经手开票与对账
                    // 账期批次：「这一批什么时候放、卡在哪」
                    put("/biz/merchant/payment", BizPerms.FINANCE);
                    // 「能开哪些通道」与「已开的怎么样了」是同一件事的两面，同一档权限
                    put("/biz/merchant/pay-channel", BizPerms.FINANCE);
                    // 申请支付服务（near-pay 平台商户）：与提交进件同一个财务码
                    put("/biz/merchant/pay-service/apply", BizPerms.FINANCE);
                    put("/biz/merchant/onboarding", BizPerms.FINANCE);
                    put("/biz/store/entity/relink-check", BizPerms.STORE_ADMIN);
                    put("/biz/store/entity", BizPerms.STORE_ADMIN);
                    // 台湾 P0 S7b（契约 K3）：门店照片归所选门店，与换主体同一权限
                    put("/biz/store/photos", BizPerms.STORE_ADMIN);
                    put("/biz/store/photo/preview", BizPerms.STORE_ADMIN);
                    // 旧路径别名，ai-shop-bapp 切换后删除（10-pocket接口对照表）
                    put("/biz/store/{storeNo}/entity/relink-check", BizPerms.STORE_ADMIN);
                    put("/biz/store/{storeNo}/entity", BizPerms.STORE_ADMIN);
                    put("/biz/merchant/pay-service", BizPerms.FINANCE);
                    // N2 independent PAY authority; host finance/foundation/source mapping still required.
                    put("/biz/pay/v2/channel-account-claims", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/by-request/{requestNo}", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/{claimNo}", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/{claimNo}/files", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/{claimNo}/files/{fileNo}", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/{claimNo}/commands/{requestNo}", BizPerms.FINANCE);
                    put("/biz/pay/v2/channel-account-claims/{claimNo}/submit", BizPerms.FINANCE);
                    // 欠款：商家要看得到「为什么欠、扣到哪了」，与看账同一档
                    put("/biz/merchant/debt", BizPerms.FINANCE);
                    put("/biz/merchant/payment/{payChannel}/refresh", BizPerms.FINANCE);
                    put("/biz/merchant/payment/store/{storeNo}", BizPerms.FINANCE);
                    // 保证金与额度是钱的事，与结算同权限；不放宽到「登录即可」——
                    // 余额和流水会暴露平台对这家店的风险判断
                    put("/biz/deposit", BizPerms.FINANCE);
                    put("/biz/deposit/txns", BizPerms.FINANCE);
                    /*
                     * 收款账户（ADR-011）。**与结算同权限，不放宽也不收窄**：
                     * 它答的是「货款打到哪张卡」—— 读到的是账户掩码与开户行，
                     * 写进去的是下一期钱的去向，两边都属于钱的事。
                     *
                     * 不单开一个更严的码（比如只给老板）：自营模式下对账、开票、
                     * 收款账户是同一个人在管，拆开只会让他在两个角色之间来回切。
                     */
                    put("/biz/payout-account", BizPerms.FINANCE);
                    /*
                     * 增值包（B-11.13）。挂 STORE_ADMIN 而不是更宽的码：这两条答的是
                     * 「主体买了什么」，与建店、停用、挂收款号同属主体结构面 ——
                     * 而那个码**只在老板手里**（BizPerms 刻意不让它进自定义角色）。
                     * 店长看不到套餐是对的：他不决定要不要升档，而额度数字只会让他去催老板。
                     * 试用更是如此 —— 它是一次「开通」，与建店同一个量级。
                     */
                    put("/biz/plan", BizPerms.STORE_ADMIN);
                    put("/biz/plan/trial", BizPerms.STORE_ADMIN);
                    // P5 wallet reads and consumption recovery keep their existing scoped business
                    // permissions.
                    put(
                            "/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts",
                            BizPerms.SV_ACCOUNT_READ);
                    put(
                            "/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records",
                            BizPerms.SV_ACCOUNT_READ);
                    put(
                            "/biz/stored-value/consumptions/orders/{orderNo}",
                            BizPerms.SV_CONSUME_CREATE);
                    put(
                            "/biz/stored-value/consumptions/orders/{orderNo}/cancel",
                            BizPerms.SV_CONSUME_CREATE);
                    put("/biz/stored-value/consumptions/resolve", BizPerms.SV_CONSUME_CREATE);

                    // The syntax parser also recognizes fully qualified mapping/permission
                    // annotations.
                    put("/biz/stores/{storeNo}/fulfillment/{channel}/impact", BizPerms.STORE);
                    // Pricing, member selection and issuer operations use the existing enforced
                    // business grants.
                    put("/biz/pricing-configs/initialize", BizPerms.PRICING_CONFIG_PUBLISH);
                    put("/biz/pricing-configs/{no}/draft", BizPerms.PRICING_CONFIG_READ);
                    put("/biz/pricing-configs/{no}/preview", BizPerms.PRICING_CONFIG_READ);
                    put("/biz/pricing-configs/{no}/publish", BizPerms.PRICING_CONFIG_PUBLISH);
                    put("/biz/pricing-configs/{no}/rollback", BizPerms.PRICING_CONFIG_PUBLISH);
                    put(
                            "/biz/pricing-configs/{no}/revisions/{revisionNo}",
                            BizPerms.PRICING_CONFIG_READ);
                    put("/biz/pricing-configs/{no}/reset", BizPerms.PRICING_CONFIG_UPDATE);
                    put("/biz/pricing-configs/{no}/upgrade", BizPerms.PRICING_CONFIG_UPDATE);
                    put(
                            "/biz/pricing-manual-policies/{currency}/{reasonCode}/{kind}",
                            BizPerms.FINANCE);
                    put("/biz/pricing-manual-adjustments", BizPerms.CAMPAIGN);
                    put("/biz/pricing-manual-adjustments/{no}", BizPerms.CAMPAIGN);
                    put("/biz/pricing-manual-adjustments/{no}:approve", BizPerms.FINANCE);
                    put("/biz/pricing-manual-adjustments/{no}:quote", BizPerms.CAMPAIGN);
                    // PUT 课税别与商家税配置同码；GET 在方法上仍是 biz:stock（店员看商品要看到课税别）
                    put("/biz/goods/{goodsNo}/skus/{skuNo}/pricing-policy", BizPerms.PRICING_TAX_UPDATE);
                    put(
                            "/biz/stored-value/plan-recharges/confirm-offline",
                            BizPerms.SV_RECHARGE_CREATE);
                    put("/biz/stores/{storeNo}/stored-value/customer-candidates", "biz:customer");
                    put("/biz/stores/{storeNo}/stored-value/customer-selections", "biz:customer");
                    put("/biz/stores/{storeNo}/members", "biz:customer");
                    put("/biz/stored-value/customer-candidates", "biz:customer");
                    put("/biz/stored-value/customer-selections", "biz:customer");
                    put("/biz/stores/{storeNo}/stored-value/issuers", "pay:sv:account:read");
                    put(
                            "/biz/stores/{storeNo}/stored-value/recharge-options",
                            "pay:sv:recharge:create");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-recharges/confirm-offline",
                            "pay:sv:recharge:create");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}",
                            "pay:sv:recharge:read");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-recharges/resolve",
                            "pay:sv:recharge:create");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-recharges/cancel-create",
                            "pay:sv:recharge:create");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}/cancel",
                            "pay:sv:recharge:create");
                    put("/biz/stores/{storeNo}/stored-value/issuer-records", "pay:sv:account:read");
                    put(
                            "/biz/stores/{storeNo}/stored-value/issuer-records/{recordNo}",
                            "pay:sv:account:read");

                    // ALL batch: exact original grants; plugin routes are inspected, never made
                    // public.
                    put("/biz/x/commerce/account-operations", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/account-operations/{operationNo}/attempts",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/account-operations/{operationNo}:refresh",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/account-operations/{operationNo}:recover",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/catalog-scopes/{scopeNo}:preview", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/catalog-scopes", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/catalog-scopes/{scopeNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/accounts", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/accounts/{accountNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/after-sales", BizPerms.AFTERSALE);
                    put("/biz/x/commerce/after-sales/{caseNo}", BizPerms.AFTERSALE);
                    put("/biz/x/commerce/after-sales/{caseNo}:apply-decision", BizPerms.AFTERSALE);
                    put("/biz/x/commerce/accounts/{accountNo}:authorize", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/accounts/{accountNo}:revoke", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/accounts/{accountNo}/authorization-revisions",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/store-publications",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/stock-publications",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/connections", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/connections/{connectionNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/connections/{connectionNo}:verify", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/connections/{connectionNo}:set-status",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/orders/{channelOrderNo}/fulfillments",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/fulfillment-publications",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/operations/{operationNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/orders", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}/revisions", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}/lines", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}:refresh", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/orders/{channelOrderNo}:recover-import",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}:accept", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/orders/{channelOrderNo}:reject", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/providers", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/providers/{providerNo}/profiles", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/redemption-previews",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/redemptions", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/redemptions/{redemptionNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/redemptions/{redemptionNo}:reverse", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/accounts/{accountNo}/statement-imports",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/accounts/{accountNo}/statements", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/statement-lines", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/statistics/sync", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/statistics/providers",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/statistics/order-imports",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/stores/{storeNo}/integration-health",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/inbound-events", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/inbound-events/{eventNo}/receipts", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/inbound-events/{eventNo}:recover", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/resource-mappings", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/resource-mappings/{mappingNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/resource-mappings", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/resource-mappings/{mappingNo}/revisions",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/operations", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/operations/{operationNo}/attempts", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/operations/{operationNo}:refresh", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/operations/{operationNo}:recover", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/x/commerce/catalog-scopes/{scopeNo}/sync-policy",
                            BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/stores/{storeNo}/sync-runs", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/sync-runs/{runNo}", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/sync-runs/{runNo}/items", BizPerms.STORE_ADMIN);
                    put("/biz/x/commerce/sync-runs/{runNo}:cancel-queued", BizPerms.STORE_ADMIN);
                    put("/biz/x/food/bottle-custody", BizPerms.VERIFY);
                    put("/biz/x/food/bottle-custody/{custodyNo}/withdrawals", BizPerms.VERIFY);
                    put("/biz/x/food/bottle-custody/{custodyNo}", BizPerms.VERIFY);
                    put("/biz/x/food/bottle-custody/{custodyNo}/movements", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/grant", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/consume", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/extend", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/banquet-plan", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/confirm-attendance", BizPerms.VERIFY);
                    put("/biz/x/food/service-entitlements/list", BizPerms.VERIFY);
                    // 订单改造 V2：结帐单读、一桌帐单读；后付一桌结帐建门店订单（收款走通用门店订单收款，原整桌当面收款已删）
                    put("/biz/x/food/settlements/{settlementNo}", BizPerms.ORDER_VIEW);
                    put("/biz/x/food/checks/{checkNo}/tender", BizPerms.ORDER_VIEW);
                    put("/biz/x/food/checks/checkout", BizPerms.ORDER_CREATE);
                    put("/biz/stores/{storeNo}/channel-order-policies", BizPerms.STORE_ADMIN);
                    put(
                            "/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}",
                            BizPerms.STORE_ADMIN);
                    put(
                            "/biz/stores/{storeNo}/channel-order-policies/{channelStoreKey}/enabled",
                            BizPerms.STORE);
                    put("/biz/stores/{storeNo}/receivables/{bizNo}", BizPerms.PAY_ORDER_VIEW);
                    put("/biz/stores/{storeNo}/channel-after-sale-decisions", BizPerms.AFTERSALE);
                    put(
                            "/biz/stores/{storeNo}/channel-after-sale-decisions/release-unissued",
                            BizPerms.AFTERSALE);
                    // ---- 存量补登记（门店功能矩阵开发计划 E9，2026-11-09）：以下接口代码里早有 @PreAuthorize，只是表没跟上 ----
                    // 餐饮库存投影（进销存只读看餐饮占用）
                    put("/biz/inventory/food-stock-projections", BizPerms.STOCK);
                    put("/biz/inventory/food-stock-projections/{sourceItemNo}", BizPerms.STOCK);
                    // 服务业人员、资源、排班：改的是门店结构，只有店主（biz:store:admin）
                    put("/biz/personnel", BizPerms.STORE_ADMIN);
                    // 门店可售目录（商品维护用）
                    put("/biz/store-sales-catalog", BizPerms.GOODS);
                    // 连锁门店侧（n_base 四域 WP5，09 §5.2）：他店库存与总部下发的查看、套用，与改价、上下架同一级
                    put("/biz/chain/peer-stock", BizPerms.GOODS);
                    put("/biz/chain/store-dispatches", BizPerms.GOODS);
                    put("/biz/chain/store-dispatch", BizPerms.GOODS);
                    put("/biz/chain/store-dispatches/apply", BizPerms.GOODS);
                    // 方法合规（TDD-零售接口方法合规 §2）：PUT 的 POST 写法、POST 查询的 GET 写法、活动新模型的独立地址。
                    // 码与各自的旧写法相同，RetailMethodPairsTest 按注解逐对核对
                    put("/biz/payment/store-method/update", BizPerms.PAY_STORE_METHOD);
                    put("/biz/payment/store-method-preference/update", BizPerms.PAY_STORE_METHOD);
                    put("/biz/payment/qr-code/disabled/update", BizPerms.PAY_QR);
                    put("/biz/store/pay-setting/update", BizPerms.STORE_ADMIN);
                    put("/biz/store/ship-setting/update", BizPerms.STORE_ADMIN);
                    put("/biz/store/fulfillment/update", BizPerms.STORE);
                    put("/biz/pricing-tax-settings/update", BizPerms.PRICING_TAX_UPDATE);
                    put("/biz/invoice-setup/profile/update", BizPerms.INVOICE_SETUP);
                    put("/biz/invoice-setup/store-settings/update", BizPerms.INVOICE_SETUP);
                    put("/biz/invoices/buyer-preferences/update", BizPerms.INVOICE_ISSUE);
                    put("/biz/member-settings/update", BizPerms.STORE_ADMIN);
                    put("/biz/inventory/safety-stock/update", BizPerms.STOCK);
                    put("/biz/store-orders/split-plan", BizPerms.PAY_COLLECT);
                    put("/biz/unified-activity/list", BizPerms.CAMPAIGN);
                    put("/biz/unified-activity/get", BizPerms.CAMPAIGN);
                    put("/biz/unified-activity/update", BizPerms.CAMPAIGN);
                    put("/biz/unified-activity/status/update", BizPerms.CAMPAIGN);
                    put("/biz/unified-activity/publish", BizPerms.CAMPAIGN);
                }
            };

    /**
     * 汇总型端点：一次返回好几件互不相干的事，<b>任一权限即可进</b>， 粒度由端上按 {@code perms} 裁。
     *
     * <p>单独列一张表而不是丢进 {@link #PUBLIC}：它们仍然要求「在这家店有角色」， 空角色的人一样进不来。混进 PUBLIC 会让人以为这类端点谁都能调。
     *
     * <p>{@code /biz/express/companies} 是另一类「任一」：发货页（{@code biz:ship}）与发货设置页（{@code biz:store}）
     * 都要读这份快递公司清单（TDD-商户App快递公司 E6）。
     */
    private static final Set<String> ANY_OF = Set.of("/biz/register/holds", "/biz/dashboard/todo", "/biz/express/companies");

    /*
     * 注册开店与商城（commerce）。三类判权都不进 REQUIRED，因为它们不是一个固定的 BizPerms 码：
     *  · FOUNDATION_READS：建店前的账号级读取（@perm.merchantAccount()）与所选店成员读取（@perm.memberOfSelectedStore）
     *  · END_ENTRY_DUTY：端准入，码随请求的端变化（@perm.canBiz(@commerceRoutePolicy.entryDuty(..))）
     *  · 商城买家路由（/biz/stores/{storeNo}/mall/**）：可移植 starter 不挂 Spring Security 注解，
     *    每个方法体内调 context.buyer(store, "commerce:…")，宿主按实时会话与门店岗位判权，判不过 403。
     * 下面的 commerceDecisionsAreEnforced 逐条核对代码里真的有这道判权。
     */
    private static final Map<String, String> FOUNDATION_READS = Map.ofEntries(
            Map.entry("/biz/merchant/store-setup", "@perm.merchantAccount()"),
            Map.entry("/biz/merchant/store-creation-context", "@perm.merchantAccount()"),
            Map.entry("/biz/merchant/store-openings", "@perm.merchantAccount()"),
            Map.entry("/biz/merchant/store-opening", "@perm.merchantAccount()"),
            Map.entry("/biz/merchant/store-openings/{requestNo}", "@perm.merchantAccount()"),
            // 本机切店/解绑（09-API设计 §4）：账号级进门，目标店授权在方法内按 resolveStrict 再核
            Map.entry("/biz/devices/current/store", "@perm.merchantAccount()"),
            Map.entry("/biz/devices/current", "@perm.merchantAccount()"),
            Map.entry("/biz/devices/current/delete", "@perm.merchantAccount()"),
            Map.entry("/biz/store/settings", "@perm.merchantAccount()"),
            Map.entry("/biz/business-types", "@perm.merchantAccount()"),
            Map.entry("/biz/business-types/{typeCode}/plans", "@perm.merchantAccount()"),
            Map.entry("/biz/feedback", "@perm.merchantAccount()"),
            Map.entry("/biz/feedback/mine", "@perm.merchantAccount()"),
            Map.entry("/biz/business-types/{typeCode}/feature-matrix", "@perm.merchantAccount()"),
            // 账号级证照（V46 起不再要求选店与 STORE_ADMIN：主体可以先于门店存在）。
            // 归属在方法内按 personalUser() 再核：MCH 员工会话 10403，非本人名下 403
            Map.entry("/biz/entities", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/create-results/{requestNo}", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/create-result", "@perm.merchantAccount()"),
            // 编号不进路径（09-API设计 §0.6）的新路径；上面 /biz/entities/{entity}/… 是 pocket/ai-shop-bapp 的弃用别名
            Map.entry("/biz/entity/profile-template", "@perm.merchantAccount()"),
            // 台湾 P0 S6b（契约 K1）：选新主体时读渠道目录，还没有主体号，账号级
            Map.entry("/biz/pay/v2/channel-catalog", "@perm.merchantAccount()"),
            // 台湾 P0 S4a（契约 K4）：进件状态；主体归属与所选门店在方法内再核
            Map.entry("/biz/entity/onboarding-status", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/onboarding-status/refresh", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/command", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/files", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/channel-requests", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/contact", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/revision-discards", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/file/preview", "@perm.merchantAccount()"),
            Map.entry("/biz/entity", "@perm.merchantAccount()"),
            // 账号级经营实体资料（BizEntityProfileController 类级 @perm.merchantAccount()，owner 在方法内再核）
            Map.entry("/biz/entities/{entity}/profile-template", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/profile-draft", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/profile-draft", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/review-submissions", "@perm.merchantAccount()"),
            Map.entry("/biz/entity/revisions", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/review-submissions", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/commands/{request}", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/files", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/revisions", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/channel-requests", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/contact", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/revision-discards", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/recognitions", "@perm.merchantAccount()"),
            Map.entry("/biz/entity-recognitions", "@perm.merchantAccount()"),
            Map.entry("/biz/entities/{entity}/files/{file}/preview", "@perm.merchantAccount()"),
            Map.entry("/biz/store/context", "@perm.memberOfSelectedStore(#storeNo?:#selected)"),
            // 旧路径别名，pocket 切换后删除（10-pocket接口对照表）
            Map.entry("/biz/stores/{storeNo}/context", "@perm.memberOfSelectedStore(#storeNo)"),
            Map.entry("/biz/stores/{storeNo}/subscription", "@perm.memberOfSelectedStore(#storeNo)"),
            Map.entry("/biz/stores/{storeNo}/entitlements", "@perm.memberOfSelectedStore(#storeNo)"),
            Map.entry("/biz/stores/{storeNo}/features", "@perm.memberOfSelectedStore(#storeNo)"),
            // 连锁门店侧概况（09 §5.2）：所在连锁与同连锁他店，门店成员即可看；门店取 X-Store-No（BizContext 已核成员）
            Map.entry("/biz/chain/overview", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/chain/peer", "@perm.memberOfSelectedStore(#store)"),
            // 手持收银机离线同步（TDD-手持收银机离线同步-第一批）：门店取 X-Store-No；快照另要 biz:order:create
            Map.entry("/biz/store/plan-status", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/store/staff-roster", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/store/snapshots/members", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/store/snapshots/beauty-services", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/store/snapshots/beauty-products", "@perm.memberOfSelectedStore(#store)"),
            Map.entry("/biz/store/snapshots/dine-menu", "@perm.memberOfSelectedStore(#store)"));

    private static final Set<String> END_ENTRY_DUTY =
            Set.of("/biz/stores/{storeNo}/end-sessions", "/biz/stores/{storeNo}/end-access");

    private static final String MALL_BUYER_PREFIX = "/biz/stores/{storeNo}/mall/";

    private static boolean commerceDecided(String path) {
        return FOUNDATION_READS.containsKey(path) || END_ENTRY_DUTY.contains(path)
                || path.startsWith(MALL_BUYER_PREFIX);
    }

    @Test
    @DisplayName("★★★ 商城与建店的判权必须真的落在代码里 —— 注解或方法体内的 context.buyer(..., \"commerce:…\")")
    void commerceDecisionsAreEnforced() throws IOException {
        Set<String> missing = new TreeSet<>();
        Set<String> seen = new TreeSet<>();
        Path support = Path.of("../commerce/commerce-spring-boot-starter/src/main/java",
                "ai/neargo/commerce/starter/http/MallHttpSupport.java");
        var buyerGuard = BizEndpointSource.parse(Files.readString(support)).methods().stream()
                .filter(m -> m.owner().equals("MallHttpSupport") && m.name().equals("buyer"))
                .anyMatch(m -> m.calls("context.buyer(store, capability)"));
        assertThat(buyerGuard).as("Routed purchases must check the buyer's store and capability").isTrue();
        for (var e : sourceEndpoints()) {
            String path = e.path();
            if (!commerceDecided(path)) continue;
            seen.add(path);
            String pre = e.method().annotations().getOrDefault("PreAuthorize", "");
            boolean ok;
            if (FOUNDATION_READS.containsKey(path)) ok = BizEndpointSource.compact(pre).contains(FOUNDATION_READS.get(path));
            else if (END_ENTRY_DUTY.contains(path)) ok = BizEndpointSource.compact(pre).contains("@perm.canBiz(@commerceRoutePolicy.entryDuty(");
            else ok = e.method().calls().stream().anyMatch(c -> c.startsWith("context.buyer(store,\"commerce:")
                    || c.startsWith("buyer(store,\"commerce:"));
            if (!ok) missing.add(path + " " + e.method().owner() + "#" + e.method().name());
        }
        Set<String> stale = new TreeSet<>(FOUNDATION_READS.keySet());
        stale.addAll(END_ENTRY_DUTY);
        stale.removeAll(seen);
        assertThat(missing).as("这些商城/建店端点登记了判权方式，代码里却没有对应的判权：").isEmpty();
        assertThat(stale).as("这些登记的端点已经不存在了：").isEmpty();
        assertThat(seen.stream().filter(p -> p.startsWith(MALL_BUYER_PREFIX)).count())
                .as("一条商城买家路由都没扫到 —— starter 不在扫描范围里了？").isGreaterThan(10);
    }

    @Test
    @DisplayName("★★ 每个 /biz 端点都必须明确它要什么权限 —— 没定的直接报出来")
    void everyBizEndpointHasADecision() throws IOException {
        Set<String> endpoints = scanBizEndpoints();
        assertThat(endpoints).as("一个端点都没扫到，正则或路径变了？").isNotEmpty();

        Set<String> undecided = new TreeSet<>(endpoints);
        undecided.removeAll(REQUIRED.keySet());
        undecided.removeAll(ANY_OF);
        undecided.removeAll(PUBLIC);
        undecided.removeAll(BizResourceAuthorization.paths());
        undecided.removeIf(BizEndpointPermTest::commerceDecided);
        assertThat(undecided)
                .as("这些 /biz 端点还没决定权限 —— 每一个都是潜在的越权口子。\n" + "把它们加进 REQUIRED（要授权）或 PUBLIC（登录即可）：")
                .isEmpty();
    }

    @Test
    @DisplayName("★ 表里不能有已经不存在的端点 —— 名单本身也会过期")
    void noStaleEntries() throws IOException {
        Set<String> endpoints = scanBizEndpoints();
        Set<String> stale = new TreeSet<>(REQUIRED.keySet());
        stale.removeAll(endpoints);
        assertThat(stale).as("这些端点已经不存在了，从 REQUIRED 删掉 —— " + "留着会让人以为某个功能受保护，而它压根没了").isEmpty();
    }

    @Test
    @DisplayName("★ 映射到的权限码必须真的存在于 BizPerms —— 手滑写错等于永远拒绝")
    void allCodesExist() {
        Set<String> known = knownCodes();
        List<String> bad =
                REQUIRED.values().stream().distinct().filter(c -> !known.contains(c)).toList();
        assertThat(bad).as("BizPerms 里没有这些码。写错一个字母，那个端点会对所有人 403，" + "而表现只是「按钮点了没反应」").isEmpty();
    }

    @Test
    @DisplayName("★★★ 表里写了要授权的，代码里必须真的有 @PreAuthorize —— 否则这张表只是许愿")
    void decisionsAreActuallyEnforced() throws IOException {
        Set<String> expected = new TreeSet<>(REQUIRED.keySet());
        expected.addAll(ANY_OF);
        Set<String> missing =
                sourceEndpoints().stream()
                        .filter(e -> expected.contains(e.path()) && !e.method().bizGuard())
                        .map(e -> e.path() + " " + e.method().owner() + "#" + e.method().name())
                        .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        assertThat(missing)
                .as(
                        "这些端点在表里定了权限，但代码里没有 @PreAuthorize —— "
                                + "**表是许愿，注解才是执行**。\n"
                                + "一张全绿但没落地的权限表，比没有表更危险："
                                + "它会让人以为已经防住了：")
                .isEmpty();
    }

    @Test
    void resourceDecisionsHaveLiveActorAndResourceAuthorization() throws IOException {
        BizResourceAuthorization.verify(Path.of("../..").toRealPath(), sourceEndpoints());
    }


    /** Exercise the same AST and authorization parser used by the live endpoint decision guard. */
    private static Set<String> scanGuardedEndpoints(String src) throws IOException {
        return BizEndpointSource.parse(src).endpoints().stream()
                .filter(endpoint -> endpoint.method().bizGuard())
                .map(BizEndpointSource.Endpoint::path)
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
    }

    @Test
    void guardScannerFindsAuthorizationBeforeMapping() throws IOException {
        assertThat(scanGuardedEndpoints("""
                @RequestMapping("/biz/example")
                class Example {
                    @org.springframework.security.access.prepost.PreAuthorize("@perm.canBiz('biz:goods')")
                    @PostMapping("/before")
                    public void before() { }
                }
                """)).containsExactly("/biz/example/before");
    }

    @Test
    void guardScannerFindsAuthorizationAfterMapping() throws IOException {
        assertThat(scanGuardedEndpoints("""
                @RequestMapping("/biz/example")
                class Example {
                    @PostMapping("/after")
                    @PreAuthorize("@perm.canBiz('biz:goods')")
                    public void after() { }
                }
                """)).containsExactly("/biz/example/after");
    }

    @Test
    void guardScannerFindsMultilineAnnotationsBothOrders() throws IOException {
        assertThat(scanGuardedEndpoints("""
                @RequestMapping("/biz/example")
                class Example {
                    @PreAuthorize(
                        "@perm.canAnyBiz('biz:goods', 'biz:stock')")
                    @PostMapping(
                        value = "/before")
                    public void before() { }
                    @PostMapping(
                        "/after")
                    @PreAuthorize(
                        "@perm.canBiz('biz:goods')")
                    public void after() { }
                }
                """)).containsExactly("/biz/example/after", "/biz/example/before");
    }

    @Test
    void guardScannerDoesNotBorrowNeighborAuthorization() throws IOException {
        assertThat(scanGuardedEndpoints("""
                @RequestMapping("/biz/example")
                class Example {
                    @PostMapping("/unguarded-before")
                    public void unguardedBefore() { }
                    @PreAuthorize("@perm.canBiz('biz:goods')")
                    @PostMapping("/guarded-before")
                    public void guardedBefore() { }
                    @PostMapping("/unguarded-between")
                    public void unguardedBetween() { }
                    @PostMapping("/guarded-after")
                    @PreAuthorize("@perm.canBiz('biz:goods')")
                    public void guardedAfter() { }
                    @PostMapping("/unguarded-after")
                    public void unguardedAfter() { }
                }
                """)).containsExactly("/biz/example/guarded-after", "/biz/example/guarded-before");
    }

    @Test
    void guardScannerIgnoresCommentedAuthorization() throws IOException {
        assertThat(scanGuardedEndpoints("""
                @RequestMapping("/biz/example")
                class Example {
                    // @PreAuthorize("@perm.canBiz('biz:goods')")
                    @PostMapping("/unguarded")
                    public void unguarded() { }
                }
                """)).isEmpty();
    }

    @Test
    void guardScannerRejectsMalformedSource() {
        assertThatThrownBy(() -> scanGuardedEndpoints("""
                class Example {
                    @PostMapping("/biz/broken")
                    public void broken( }
                """))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot parse permission source");
    }

    /** 从 BizPerms 源码里抽常量值 —— 与运营端那条守卫同一手法 */
    private static Set<String> knownCodes() {
        Set<String> out = new TreeSet<>();
        for (var f : BizPerms.class.getDeclaredFields()) {
            if (f.getType() == String.class
                    && java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                try {
                    Object v = f.get(null);
                    if (v instanceof String s
                            && (s.startsWith("biz:")
                                    || s.startsWith("pay:ent:")
                                    || s.startsWith("pay:sv:")
                                    || s.startsWith("mch:pay:")
                                    || s.equals(BizPerms.CASH_RECEIVE)
                                    || s.equals(BizPerms.POS_SHIFT_OWN)
                                    || s.equals(BizPerms.POS_CASH_OUT)
                                    || s.equals(BizPerms.POS_SHIFT_DAYEND)
                                    // 宿主端点已退役（ADR-072），码仍给美业模块的开单权限用
                                    || s.equals(BizPerms.CHECKOUT_PREPARE)
                                    || s.equals(BizPerms.MANUAL_CONFIRM))) {
                        out.add(s);
                    }
                } catch (IllegalAccessException ignored) {
                    // 私有常量读不到就跳过 —— 它们不会被 REQUIRED 引用
                }
            }
        }
        return out;
    }

    @Test
    void p0ActionsAndRetainedGuardsMatchTheReviewedInventory() throws IOException {
        var directory = Path.of("../../docs/technical/三组账号与权限");
        var inventory = Files.readAllLines(directory.resolve("执行计划-接口.tsv")).stream()
                .skip(1).map(line -> line.split("\t", -1))
                .filter(row -> Set.of("B1", "B2a").contains(row[1])).toList();
        var ledger = Files.readAllLines(directory.resolve("P0-接口迁移与对比.tsv")).stream()
                .skip(1).map(line -> line.split("\t", -1))
                .collect(java.util.stream.Collectors.toMap(row -> row[1], row -> row));
        assertThat(ledger).hasSize(156);
        assertThat(inventory).hasSize(ledger.size());
        var actual = new ArrayList<String>();
        for (var endpoint : sourceEndpoints()) {
            var method = endpoint.method();
            var annotations = method.annotations();
            String verb = List.of("Get", "Post", "Put", "Patch", "Delete").stream()
                    .filter(v -> annotations.containsKey(v + "Mapping")).findFirst().orElse("?")
                    .toUpperCase(java.util.Locale.ROOT);
            String key = verb + " " + endpoint.path() + " " + method.owner() + "." + method.name();
            actual.add(key + " " + annotations.getOrDefault("PreAuthorize", "—"));
        }
        var frozen = new java.util.HashSet<>(Files.readAllLines(
                Path.of("../shop-gateway/src/main/resources/gateway/biz-p0-legacy.tsv")));
        var expected = new java.util.HashSet<String>();
        for (String[] row : inventory) {
            String[] entry = ledger.get(row[2]);
            assertThat(entry[2]).isEqualTo(row[4]);
            assertThat(entry[3]).isEqualTo(row[5]);
            assertThat(entry[5]).isEqualTo(row[7]);
            String key = row[4] + " " + row[5];
            assertThat(actual.remove(key + " " + entry[6])).as(key).isTrue();
            if ("—".equals(row[7]) || "A0702".equals(row[2]) || "A0822".equals(row[2])) {
                assertThat(entry[6]).isEqualTo(row[6]);
                continue;
            }
            String type = row[10].split("/src/main/java/")[1].replace('/', '.').replace(".java", "");
            expected.add(row[4].replace(' ', '\t') + "\t" + type + "#" + row[5].split("[.]")[1] + "\t" + row[6]);
        }
        assertThat(frozen).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(actual).noneMatch(item -> item.contains("@apiActionGuard."));
    }

    private static List<BizEndpointSource.Endpoint> cachedEndpoints;

    private static List<BizEndpointSource.Endpoint> sourceEndpoints() throws IOException {
        if (cachedEndpoints != null) return cachedEndpoints;
        Path root = Path.of("..").toRealPath();
        List<BizEndpointSource.Endpoint> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path path :
                    files.filter(
                                    p ->
                                            p.toString().contains("/src/main/")
                                                    && p.toString().endsWith(".java"))
                            .toList()) {
                String source = Files.readString(path);
                if (source.contains("/biz"))
                    out.addAll(BizEndpointSource.parse(source).endpoints());
            }
        }
        // These original plugin B sources carry the same explicit permission decision contract.
        // Scan the whole commerce B directory so a future unregistered handler fails closed.
        for (Path source :
                List.of(
                        root.getParent()
                                .resolve(
                                        "backend-plugins/shop-commerce-integration/commerce-web/src/main/java/ai/neargo/shop/commerce/api/biz"),
                        root.getParent()
                                .resolve(
                                        "backend-plugins/shop-industry-food/food-web/src/main/java/ai/neargo/shop/food/api/biz/BizBottleCustodyController.java"),
                        root.getParent()
                                .resolve(
                                        "backend-plugins/shop-industry-food/food-web/src/main/java/ai/neargo/shop/food/api/biz/BizServiceEntitlementController.java"),
                        root.getParent()
                                .resolve(
                                        "backend-plugins/shop-industry-food/food-web/src/main/java/ai/neargo/shop/food/api/biz/BizSettlementController.java"),
                        root.getParent()
                                .resolve(
                                        "backend-plugins/shop-industry-food/food-web/src/main/java/ai/neargo/shop/food/api/biz/BizTenderController.java"))) {
            if (Files.isDirectory(source)) {
                try (Stream<Path> files = Files.walk(source)) {
                    for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList())
                        out.addAll(BizEndpointSource.parse(Files.readString(file)).endpoints());
                }
            } else {
                out.addAll(BizEndpointSource.parse(Files.readString(source)).endpoints());
            }
        }
        cachedEndpoints = List.copyOf(out);
        return cachedEndpoints;
    }

    private static Set<String> scanBizEndpoints() throws IOException {
        return sourceEndpoints().stream()
                .map(BizEndpointSource.Endpoint::path)
                .collect(java.util.stream.Collectors.toSet());
    }
}
