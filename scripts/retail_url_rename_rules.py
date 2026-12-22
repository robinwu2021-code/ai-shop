"""零售商户端 957 个接口改名的决定表。gen-retail-url-rename.py 读它；四条规则本身在 url_naming.py。

三张表，越靠后越具体：
  PREFIX    前缀怎么换（规则 ③ 的拆分表，也收规则 ① 的单复数并存）。最长匹配。
  NOUN_VERB POST 以名词结尾时换成哪个动作词。
  OVERRIDE  自动推不出或推得不对的，逐条写目标。
"""

# 现固定 URL 的前缀 → (目标前缀, 功能模块, 说明)。目标前缀写成与原来相同的单复数，后面统一取单数。
PREFIX = {
    # ── /biz/store 拆开：门店号是作用域，不是路径层级 ──
    '/biz/store/mall/offline/order': ('/biz/mall-offline-order', 'A08', '向平台采购：线下汇款订单'),
    '/biz/store/mall/offline/quotes': ('/biz/mall-offline-quotes', 'A08', '向平台采购：线下报价'),
    '/biz/store/mall/offline/upgrade-quotes': ('/biz/mall-offline-upgrade-quotes', 'A08', '向平台采购：线下升级报价'),
    '/biz/store/mall/orders': ('/biz/mall-orders', 'A08', '向平台采购：订单'),
    '/biz/store/mall/order': ('/biz/mall-order', 'A08', '向平台采购：订单'),
    '/biz/store/mall/products': ('/biz/mall-products', 'A08', '向平台采购：可买的方案'),
    '/biz/store/mall/quotes': ('/biz/mall-quotes', 'A08', '向平台采购：报价'),
    '/biz/store/mall/upgrade-quotes': ('/biz/mall-upgrade-quotes', 'A08', '向平台采购：升级报价'),
    '/biz/store/chain-changes': ('/biz/chain/store-changes', 'A10', '连锁：门店换连锁'),
    '/biz/store/chain-invitations': ('/biz/chain/franchise-invitation', 'A10', '连锁：加盟邀请'),
    '/biz/store/staff-roster': ('/biz/staff/roster', 'B01', '员工：登录名册'),
    '/biz/store/categories': ('/biz/store-categories', 'C03', '商品：门店分类'),
    '/biz/store/offline-sale': ('/biz/offline-sale', 'E13', '收款：离线销售补传'),
    '/biz/store/members': ('/biz/members', 'J02', '会员'),
    '/biz/store/stored-value/activities': ('/biz/stored-value/store-activities', 'J06', '储值：门店活动'),
    '/biz/store/stored-value/activity': ('/biz/stored-value/store-activity', 'J06', '储值：门店活动'),
    '/biz/store/stored-value/activity-context': ('/biz/stored-value/store-activity/context', 'J06', '储值：门店活动'),
    '/biz/store/stored-value/activity-presets': ('/biz/stored-value/store-activity/presets', 'J06', '储值：门店活动'),
    '/biz/store/stored-value/activity-schedules': ('/biz/stored-value/store-activity/schedules', 'J06', '储值：门店活动'),
    '/biz/store/stored-value/customer-candidates': ('/biz/stored-value/store-customer-candidates', 'J06', '储值：门店选顾客'),
    '/biz/store/stored-value/customer-selections': ('/biz/stored-value/store-customer-selections', 'J06', '储值：门店选顾客'),
    '/biz/store/stored-value/customer-selection': ('/biz/stored-value/store-customer-selection', 'J06', '储值：门店选顾客'),
    '/biz/store/stored-value/issuer': ('/biz/stored-value/store-issuer', 'X', '储值：门店发卡方'),
    '/biz/store/stored-value': ('/biz/stored-value', 'J06', '储值'),
    '/biz/store/stock-alignment': ('/biz/inventory/stock-alignment', 'L10', '库存：同步对齐'),
    '/biz/store/stock-overview': ('/biz/inventory/stock-overview', 'L10', '库存：同步概况'),
    '/biz/store/stock-reconcile': ('/biz/inventory/stock-reconcile', 'L10', '库存：对帐'),
    '/biz/store/stock-sync': ('/biz/inventory/stock-sync', 'L10', '库存：同步设定'),
    '/biz/store/sell-rules': ('/biz/inventory/sell-rules', 'X', '库存：售卖规则'),
    '/biz/store/snapshots': ('/biz/snapshots', 'N06', '设备：离线资料下载'),
    '/biz/store/receivable': ('/biz/receivable', 'X', '应收'),
    '/biz/store/channel-after-sale-decisions': ('/biz/channel-after-sale-decisions', 'X', '渠道订单：售后裁决'),
    '/biz/store/channel-order-policies': ('/biz/channel-order-policies', 'X', '渠道订单：接单策略'),
    '/biz/store/channel-order-policy': ('/biz/channel-order-policy', 'X', '渠道订单：接单策略'),
    '/biz/store/fulfillment': ('/biz/fulfillment/setting', 'X', '配送：门店配送方式'),
    '/biz/store/ship-setting': ('/biz/fulfillment/ship-setting', 'X', '配送：发货设置'),
    '/biz/store/appointment-slots': ('/biz/appointment-slots', 'X', '预约时段'),
    '/biz/store/pay-setting': ('/biz/pay-setting/store', 'A05', '收款设置：门店收款参数'),
    '/biz/store/payment': ('/biz/pay-setting/store-payment', 'A05', '收款设置：门店用哪个收款商户'),
    '/biz/store/pos/access': ('/biz/store/pos-access', 'A07', '门店：收银端准入'),
    '/biz/store/settings': ('/biz/store/setting', 'A03', '门店：资料设置'),
    '/biz/stores': ('/biz/store', 'A01', '门店'),
    # ── /biz/payment 拆开 ──
    '/biz/payment/collect-status': ('/biz/pay-setting/collect-status', 'A05', '收款设置：能不能收款'),
    '/biz/payment/store-method': ('/biz/pay-setting/store-method', 'A05', '收款设置：门店收款方式'),
    '/biz/payment/store-method-preference': ('/biz/pay-setting/method-preference', 'A05', '收款设置：收款方式排序'),
    '/biz/payment/qr-code': ('/biz/pay-qr-code', 'A06', '立牌收款码'),
    '/biz/payment/offline-records': ('/biz/offline-records', 'E02', '现金与其他付款登记'),
    '/biz/payment/offline-record': ('/biz/offline-record', 'E02', '现金与其他付款登记'),
    '/biz/payment/links': ('/biz/pay-links', 'E07', '付款链接'),
    '/biz/payment/link': ('/biz/pay-link', 'E07', '付款链接'),
    '/biz/payment/events': ('/biz/pay-events', 'E12', '收款结果推送'),
    '/biz/payment/orders': ('/biz/pay-orders', 'E12', '支付单'),
    '/biz/payment/order': ('/biz/pay-order', 'E12', '支付单'),
    '/biz/payment/refund': ('/biz/pay-refund', 'F07', '支付单退款（旧退款路）'),
    '/biz/payment/shift-cash': ('/biz/shift/cash', 'I04', '交班：班次现金'),
    '/biz/payment/statement': ('/biz/report/pay-statement', 'M03', '报表：线上收款对帐'),
    '/biz/payment/terminal-profile': ('/biz/device/terminal-profile', 'N04', '设备：刷卡终端登记'),
    '/biz/payment/app-grant': ('/biz/pay-app-grant', 'X', '应用授权'),
    # ── /biz/brand 拆开 ──
    '/biz/brand/marketing': ('/biz/brand-marketing', 'X', '品牌营销治理'),
    '/biz/brand/stored-value/activities': ('/biz/stored-value/brand-activities', 'X', '储值：品牌活动'),
    '/biz/brand/stored-value/activity': ('/biz/stored-value/brand-activity', 'X', '储值：品牌活动'),
    '/biz/brand/stored-value/activity-context': ('/biz/stored-value/brand-activity/context', 'X', '储值：品牌活动'),
    '/biz/brand/stored-value/activity-presets': ('/biz/stored-value/brand-activity/presets', 'X', '储值：品牌活动'),
    '/biz/brand/stored-value/activity-schedules': ('/biz/stored-value/brand-activity/schedules', 'X', '储值：品牌活动'),
    '/biz/brand/stored-value/issuer': ('/biz/stored-value/brand-issuer', 'X', '储值：品牌发卡方'),
    '/biz/brand/stored-value/store-breakdown': ('/biz/stored-value/brand-store-breakdown', 'X', '储值：品牌报表'),
    '/biz/brand/stored-value/summary': ('/biz/stored-value/brand-summary', 'X', '储值：品牌报表'),
    '/biz/brands': ('/biz/brands', 'A10', '品牌'),
    # ── /biz/management 去掉（评审 U4）──
    '/biz/management/stored-value': ('/biz/stored-value', 'X', '储值治理'),
    '/biz/management/context': ('/biz/space/context', 'X', '管理空间'),
    '/biz/management/spaces': ('/biz/spaces', 'X', '管理空间'),
    '/biz/entity/stored-value': ('/biz/stored-value', 'X', '储值治理'),
}

# GET、路径是单数、但其实返回多条的处理方法（靠方法名认）。
LIST_HANDLERS = {'list', 'orders', 'messages', 'periods', 'staffList', 'listPersonnel', 'reachTasks'}

# 复数写法、其实只有一份的东西：取单数，不加 list。
SINGLETON_PLURAL = {'settings', 'store-settings', 'sell-rules', 'pricing-tax-settings', 'member-settings',
                    'instructions'}

# POST 以名词结尾 → 动作词（可带一段子资源）。左边是现在的最后一段。
NOUN_VERB = {
    'rejections': 'reject', 'issuances': 'issue', 'revisions': 'revise', 'submissions': 'submit',
    'resumptions': 'resume', 'activations': 'activate', 'activation': 'activate',
    'decisions': 'decide', 'decision': 'decide', 'retries': 'retry', 'reprints': 'reprint',
    'resends': 'resend', 'retransmissions': 'retransmit', 'copies': 'copy', 'checks': 'check',
    'probes': 'probe', 'enrollment': 'enroll', 'acceptances': 'accept', 'generations': 'generate',
    'revocation': 'revoke', 'revocations': 'revoke', 'verification': 'verify',
    # 名词拆成「子资源/动作」
    'review-submissions': 'review/submit', 'revision-discards': 'revision/discard',
    'delivery-completions': 'delivery/complete', 'hold-claims': 'hold/claim', 'hold-payments': 'hold/pay',
    'hold-releases': 'hold/release', 'provider-checks': 'provider/check',
    'provider-verification': 'provider/verify', 'configuration-checks': 'configuration/check',
    'credential-rotations': 'credential/rotate', 'connection-changes': 'connection/update',
    'generation-retries': 'generation/retry', 'uncertainty-resolutions': 'uncertainty/resolve',
    'dispute-resolutions': 'dispute/resolve', 'disputes': 'dispute/create',
    'reconciliation-confirmations': 'reconcile', 'receipt-confirmations': 'confirm',
    'manual-confirmations': 'confirm', 'stale-releases': 'release', 'extra-copies': 'copy',
    'result-queries': 'result/refresh', 'download-grants': 'download', 'test-jobs': 'test',
    'adjustments': 'adjust', 'refund-previews': 'refund/preview', 'stop-issuance': 'issuance/stop',
    'cancel-create': 'creation/cancel', 'confirm-offline': 'offline/confirm',
    'access-refresh': 'access/refresh', 'release-unissued': 'release', 'confirm-refund': 'refund/confirm',
    'confirm-offline-pay': 'offline-pay/confirm', 'parse-text': 'text/parse', 'zip-import': 'zip/import',
    'zip-plan': 'zip/plan', 'audience-preview': 'audience/preview', 'scope-preview': 'scope/preview',
    'verify-password': 'password/verify', 'staff-login': 'staff/login', 'delivered': 'deliver',
    'arrived': 'arrive', 'files': 'file/upload', 'photos': 'photo/upload', 'fulfillment-change': 'fulfillment/update',
}

# 储值按功能模块分成两个前缀：门店日常（J06 加值与纪录、D07 消费）留在 /biz/stored-value，
# 品牌与管理空间的治理（发卡方、政策、结算、活动审批）进 /biz/stored-value-governance。
# 判定：功能列是这一类的行，目标前缀整体换掉。
GOVERNANCE_FEATURE = 'J09'
GOVERNANCE_FROM, GOVERNANCE_TO = '/biz/stored-value/', '/biz/stored-value-governance/'

# 评审明细里还列着、代码里已经删掉的接口（v2 删旧活动接口时删的）。不出目标，也不计数。
REMOVED = {('GET', '/biz/campaign'), ('POST', '/biz/campaign'), ('POST', '/biz/campaign/toggle')}

# 两个处理方法做的是同一件事（一个按路径取编号、一个按请求体取），目标合成一个地址。
MERGE = {
    'POST /biz/review/reply',
    'POST /biz/entity/onboarding-status/refresh',
}

# 活动新旧两套模型共用地址，靠控制器分：键再带控制器名。
# (现固定 URL 方法, 现固定 URL[, 控制器]) → '目标方法 目标 URL'
OVERRIDE = {
    # ── A 门店、开通与方案 ──
    ('POST', '/biz/auth/identities'): 'POST /biz/auth/identity/list',
    ('GET', '/biz/context'): 'GET /biz/auth/context',
    ('POST', '/biz/merchant/quick-start'): 'POST /biz/merchant/quick-start/create',
    ('POST', '/biz/entity/contact'): 'POST /biz/entity/contact/update',
    ('POST', '/biz/entity/recognitions'): 'POST /biz/entity/recognition/create',
    ('POST', '/biz/entity-recognitions'): 'POST /biz/entity/recognition/prepare',
    ('POST', '/biz/entity/onboarding-status'): 'POST /biz/entity/onboarding-status/refresh',
    ('POST', '/biz/entity/stored-value/financial-permissions'): 'POST /biz/stored-value-governance/financial-permission/prepare',
    ('GET', '/biz/merchant/apply'): 'GET /biz/merchant/application',
    ('POST', '/biz/merchant/onboarding'): 'POST /biz/merchant/onboarding/submit',
    ('GET', '/biz/pay/v2/merchant-creations/by-request'): 'GET /biz/pay/v2/merchant-creation/get',
    ('GET', '/biz/pay/v2/merchant-profile-revisions/by-request'): 'GET /biz/pay/v2/merchant-profile-revision/get',
    ('GET', '/biz/pay/v2/onboarding/draft/command'): 'GET /biz/pay/v2/onboarding/draft-command/get',
    ('POST', '/biz/pay/v2/onboarding/newebpay-materials'): 'POST /biz/pay/v2/onboarding/newebpay-material/seal',
    ('POST', '/biz/store/entity'): 'POST /biz/store/entity/claim',
    ('POST', '/biz/store/settings/basic'): 'POST /biz/store/setting/basic/update',
    ('POST', '/biz/store/settings/contact'): 'POST /biz/store/setting/contact/update',
    ('POST', '/biz/store/settings/hours'): 'POST /biz/store/setting/hours/update',
    ('POST', '/biz/merchant/payment'): 'POST /biz/merchant/payment/submit',
    ('POST', '/biz/merchant/payment/store'): 'POST /biz/merchant/payment/store/open',
    ('GET', '/biz/store/pay-setting'): 'GET /biz/pay-setting/store',
    ('GET', '/biz/payment/qr-code'): 'GET /biz/pay-qr-code/list',
    ('POST', '/biz/store/end-sessions'): 'POST /biz/store/end-session/issue',
    ('POST', '/biz/plan/purchase/evidence'): 'POST /biz/plan/purchase/evidence/reserve',
    ('POST', '/biz/plan/purchase/evidence/content'): 'POST /biz/plan/purchase/evidence/upload',
    ('POST', '/biz/plan/trial'): 'POST /biz/plan/trial/start',
    ('POST', '/biz/store/mall/offline/order/evidence'): 'POST /biz/mall-offline-order/evidence/reserve',
    ('POST', '/biz/store/mall/offline/order/evidence/content'): 'POST /biz/mall-offline-order/evidence/upload',
    ('POST', '/biz/store/mall/offline/order/instructions'): 'POST /biz/mall-offline-order/instruction/issue',
    ('POST', '/biz/store/mall/order/payments'): 'POST /biz/mall-order/pay',
    ('GET', '/biz/brand/commands'): 'GET /biz/brand/command/get',
    ('GET', '/biz/brand/legal-entity/commands'): 'GET /biz/brand/legal-entity/command/get',
    ('POST', '/biz/chain/peer-stock'): 'POST /biz/chain/peer-stock/list',
    # ── B 员工与权限 ──
    ('PUT', '/biz/auth/pos-pin/recovery'): 'POST /biz/auth/pos-pin-recovery/update',
    ('POST', '/biz/auth/pos-pin/recovery/challenges'): 'POST /biz/auth/pos-pin-recovery/challenge',
    ('POST', '/biz/auth/pos-pin/recovery/challenge/verify'): 'POST /biz/auth/pos-pin-recovery/verify',
    ('GET', '/biz/auth/pos-pin/recovery/methods'): 'GET /biz/auth/pos-pin-recovery/method/list',
    ('POST', '/biz/auth/password/reset/otp'): 'POST /biz/auth/password/reset-otp/send',
    ('POST', '/biz/staff/login'): 'POST /biz/staff/login/update',
    ('POST', '/biz/personnel/account-links'): 'POST /biz/personnel/account/link',
    ('POST', '/biz/personnel/assignments'): 'POST /biz/personnel/assign',
    ('POST', '/biz/staff/next-employee-code'): 'POST /biz/staff/employee-code/get',
    ('POST', '/biz/staff/password'): 'POST /biz/staff/password/reset',
    ('POST', '/biz/staff/password-target'): 'POST /biz/staff/password-target/get',
    ('POST', '/biz/staff/store'): 'POST /biz/staff/store/grant',
    ('POST', '/biz/staff/temp-password'): 'POST /biz/staff/temp-password/reissue',
    ('GET', '/biz/role-perms'): 'GET /biz/role/perm/list',
    ('POST', '/biz/auth/manager-grants'): 'POST /biz/auth/manager-grant/issue',
    ('POST', '/biz/auth/manager-grants/offline'): 'POST /biz/auth/manager-grant/offline/issue',
    ('POST', '/biz/review/replies'): 'POST /biz/review/reply',
    # ── C 商品 ──
    ('POST', '/biz/goods/presale'): 'POST /biz/goods/presale/update',
    ('POST', '/biz/goods/stock'): 'POST /biz/goods/stock/update',
    ('POST', '/biz/goods/store-price'): 'POST /biz/goods/store-price/update',
    ('POST', '/biz/goods/store-stock'): 'POST /biz/goods/store-stock/update',
    ('POST', '/biz/sku-identity/barcode'): 'POST /biz/sku-identity/barcode/bind',
    ('GET', '/biz/spec-dim/values'): 'GET /biz/spec-value/list',
    ('POST', '/biz/store-sales-catalog/versions'): 'POST /biz/store-sales-catalog/publish',
    # ── D 开单 ──
    ('POST', '/biz/coupon-redeem'): 'POST /biz/coupon/redeem',
    ('GET', '/biz/coupon-redeem'): 'GET /biz/coupon/peek',
    ('POST', '/biz/stored-value/consumptions/order/refund'): 'POST /biz/stored-value/consumption/refund',
    ('GET', '/biz/stored-value/consumptions/order'): 'GET /biz/stored-value/consumption/get',
    ('POST', '/biz/stored-value/consumptions/order/cancel'): 'POST /biz/stored-value/consumption/cancel',
    # ── E 收款 ──
    ('POST', '/biz/store-order/terminal-payment/list'): 'GET /biz/store-order/terminal-payment/list',
    ('POST', '/biz/store-order/terminal-payment/get'): 'GET /biz/store-order/terminal-payment/get',
    ('POST', '/biz/store-order/terminal-refund/get'): 'GET /biz/store-order/terminal-refund/get',
    ('POST', '/biz/store-orders/refunds/get'): 'GET /biz/store-order/refund/get',
    ('POST', '/biz/store-orders/split-plans/get'): 'GET /biz/store-order/split-plan/get',
    ('POST', '/biz/payment/collection'): 'POST /biz/pay-collection/create',
    ('GET', '/biz/payment/events'): 'GET /biz/pay-event/stream',
    ('POST', '/biz/payment/order/query'): 'POST /biz/pay-order/refresh',
    ('POST', '/biz/store-orders/offline-import'): 'POST /biz/store-order/offline/import',
    ('POST', '/biz/store/offline-sale'): 'POST /biz/offline-sale/create',
    ('POST', '/biz/store/offline-sale/revoke'): 'POST /biz/offline-sale/cancel',
    # ── F 订单与退款 ──
    ('GET', '/biz/payment/refund'): 'GET /biz/pay-refund/list',
    ('POST', '/biz/payment/refund'): 'POST /biz/pay-refund/create',
    ('POST', '/biz/order/waybill'): 'POST /biz/order/waybill/correct',
    # ── G 开票 ──
    ('POST', '/biz/invoice-setup/provider-ranges'): 'POST /biz/invoice-setup/provider-range/sync',
    ('POST', '/biz/invoice-setup/provider-tracks'): 'POST /biz/invoice-setup/provider-track/upload',
    ('POST', '/biz/invoice-channel-account/credentials'): 'POST /biz/invoice-channel-account/credential/submit',
    ('POST', '/biz/invoices'): 'POST /biz/invoice/issue',
    # ── H 打印 ──
    ('POST', '/biz/print/reprints'): 'POST /biz/print/job/batch/reprint',
    ('POST', '/biz/print/agent/enrollments'): 'POST /biz/print/agent/enrollment/issue',
    # ── J 会员 ──
    ('POST', '/biz/members'): 'POST /biz/member/enroll',
    ('POST', '/biz/store/members'): 'POST /biz/member/create',
    ('POST', '/biz/members/tags'): 'POST /biz/member/tag',
    ('POST', '/biz/members/tags/batch'): 'POST /biz/member/batch/tag',
    ('POST', '/biz/stored-value/issuer/configuration-versions'): 'POST /biz/stored-value-governance/issuer/configuration-version/create',
    ('GET', '/biz/store/stored-value/issuers'): 'GET /biz/stored-value/issuer-option/list',
    ('GET', '/biz/stored-value/brand-capability'): 'GET /biz/stored-value-governance/brand-capability',
    ('GET', '/biz/stored-value/governance-capability'): 'GET /biz/stored-value-governance/capability',
    # ── 方法合规已经给出新写法的，目标与旧写法那一行相同 ──
    ('POST', '/biz/space/grant/delete'): 'POST /biz/space/grant/revoke',
    ('GET', '/biz/store-orders/refund'): 'GET /biz/store-order/refund/get',
    ('GET', '/biz/store-orders/split-plan'): 'GET /biz/store-order/split-plan/get',
    ('POST', '/biz/payment/qr-code/disabled/update'): 'POST /biz/pay-qr-code/status/update',
    # ── K 营销 ──
    ('GET', '/biz/activities', 'BizVersionedActivityController'): 'GET /biz/unified-activity/list',
    ('POST', '/biz/activities', 'BizVersionedActivityController'): 'POST /biz/unified-activity/update',
    ('GET', '/biz/activity', 'BizVersionedActivityController'): 'GET /biz/unified-activity/get',
    ('PUT', '/biz/activity/status', 'BizVersionedActivityController'): 'POST /biz/unified-activity/status/update',
    ('POST', '/biz/activity/publish'): 'POST /biz/unified-activity/publish',
    ('POST', '/biz/activity-conflicts'): 'POST /biz/activity/conflict/check',
    ('GET', '/biz/marketing-summary'): 'GET /biz/marketing/summary',
    ('GET', '/biz/marketing/summary'): 'GET /biz/period/marketing-summary',
    ('POST', '/biz/pickup/verify/batch'): 'POST /biz/pickup/batch/verify',
    # ── L 库存 ──
    ('GET', '/biz/inventory/item-by-sku'): 'GET /biz/inventory/item/by-sku',
    ('POST', '/biz/store/stock-overview/batch'): 'POST /biz/inventory/stock-overview/list',
    ('POST', '/biz/store/stock-reconcile'): 'POST /biz/inventory/stock-reconcile/create',
    # ── N 设备与系统 ──
    ('POST', '/biz/devices/current/store'): 'POST /biz/device/current/store/switch',
    ('POST', '/biz/payment/terminal-profile'): 'POST /biz/device/terminal-profile/get',
    ('POST', '/biz/push-token'): 'POST /biz/push-token/register',
    # ── 功能清单没列的 ──
    ('POST', '/biz/payout-account'): 'POST /biz/payout-account/submit',
    ('POST', '/biz/feedback'): 'POST /biz/feedback/submit',
    ('GET', '/biz/geo/estates/counts'): 'GET /biz/geo/estate/count',
    ('GET', '/biz/regions'): 'GET /biz/region/child/list',
    ('GET', '/biz/regions/search'): 'GET /biz/region/list',
    ('POST', '/biz/upload/image'): 'POST /biz/image/upload',
    ('GET', '/biz/brand/marketing/commands'): 'GET /biz/brand-marketing/command/get',
    ('POST', '/biz/brand/marketing/commands'): 'POST /biz/brand-marketing/command/execute',
    ('DELETE', '/biz/space/grant'): 'POST /biz/space/grant/revoke',
    ('GET', '/biz/store/stored-value/financial-brand-change-original'): 'GET /biz/stored-value/financial-brand-change/original',
    ('GET', '/biz/payment/app-grant'): 'GET /biz/pay-app-grant/list',
    ('POST', '/biz/payment/app-grant'): 'POST /biz/pay-app-grant/create',
    ('POST', '/biz/payment/app-grant/delete'): 'POST /biz/pay-app-grant/revoke',
    ('POST', '/biz/checkout/offline-receipts'): 'POST /biz/checkout/offline-receipt/confirm',
    ('POST', '/biz/service-order/manual-receipts'): 'POST /biz/service-order/manual-receipt/confirm',
    ('POST', '/biz/entitlement-template/draft'): 'POST /biz/entitlement-template/draft/update',
    ('POST', '/biz/entitlement-template/issue-policy'): 'POST /biz/entitlement-template/issue-policy/update',
    ('GET', '/biz/entitlement-usage'): 'GET /biz/entitlement/usage',
    ('GET', '/biz/communities/applies'): 'GET /biz/community/application/list',
    ('POST', '/biz/communities/from-map'): 'POST /biz/community/create',
    ('GET', '/biz/pricing/fee-scope/adjustments'): 'GET /biz/pricing/fee-scope-adjustment/list',
    ('POST', '/biz/pricing/fee-scope/adjustment/apply'): 'POST /biz/pricing/fee-scope-adjustment/apply',
    ('GET', '/biz/store/freight-template'): 'GET /biz/freight-template/get',
    ('GET', '/biz/store/ship-setting'): 'GET /biz/fulfillment/ship-setting',
    ('POST', '/biz/store/appointment-slots'): 'POST /biz/appointment-slot/open',
}
