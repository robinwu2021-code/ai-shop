package ai.neargo.shop.message.impl;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.spi.notify.WxSubscribePort;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.message.FeedbackDiagnostics;
import ai.neargo.shop.message.dto.MessageVOs.DiagnosticVO;
import ai.neargo.shop.message.dto.MessageVOs.FaqVO;
import ai.neargo.shop.message.dto.MessageVOs.FeedbackVO;
import ai.neargo.shop.message.dto.MessageVOs.MessageVO;
import ai.neargo.shop.message.dto.MessageVOs.PaymentUnread;
import ai.neargo.shop.message.dto.MessageVOs.NotifyQuotaVO;
import ai.neargo.shop.message.dto.MessageVOs.TemplateVO;
import ai.neargo.shop.message.dto.MessageVOs.TicketVO;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.message.entity.MsgSubscribe;
import ai.neargo.shop.message.entity.MsgTemplate;
import ai.neargo.shop.message.entity.SysNotifyLog;
import ai.neargo.shop.message.entity.MsgTicket;
import ai.neargo.shop.message.entity.MsgFaq;
import ai.neargo.shop.message.mapper.MessageMappers.FaqMapper;
import ai.neargo.shop.message.mapper.MessageMappers.MessageMapper;
import ai.neargo.shop.message.mapper.MessageMappers.SubscribeMapper;
import ai.neargo.shop.message.mapper.MessageMappers.TemplateMapper;
import ai.neargo.shop.message.mapper.MessageMappers.TicketMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class MessageServiceImpl implements MessageService {

    private static final Logger log = LoggerFactory.getLogger(MessageServiceImpl.class);

    private final MessageMapper messageMapper;
    private final TicketMapper ticketMapper;
    private final TemplateMapper templateMapper;
    private final ai.neargo.shop.spi.platform.SettingPort settingPort;
    private final ai.neargo.shop.spi.platform.OpsStaffPort opsStaffPort;
    private final SubscribeMapper subscribeMapper;
    /** 外发模板的发送量从这张表数 —— 它们不写 notify_message */
    private final ai.neargo.shop.message.mapper.MessageMappers.NotifyLogMapper notifyLogMapper;
    private final FaqMapper faqMapper;
    @Autowired
    private WxSubscribePort wxSubscribePort;
    private final ai.neargo.shop.spi.platform.AuditLogPort auditLogPort;
    private final RateLimiter rateLimiter;
    private final ObjectMapper json;

    /**
     * 商户回报的频率闸：同一账号 10 分钟 5 条（已拍板 P3）。正常使用碰不到，刷单会被挡；
     * 被拒的那次不计数（{@link RateLimiter} 只在放行时计数）。要运营可调再挪到配置项。
     */
    private static final RateRule FEEDBACK_RULE = RateRule.of("feedback-submit", Duration.ofMinutes(10), 5);
    /** 「我的回报」只给最近这么多条：App 不分页，再旧的不在 App 里展示 */
    private static final int MY_FEEDBACK_LIMIT = 50;

    public MessageServiceImpl(MessageMapper messageMapper, TicketMapper ticketMapper,
                              SubscribeMapper subscribeMapper,
                              TemplateMapper templateMapper,
                              ai.neargo.shop.spi.platform.SettingPort settingPort,
                              ai.neargo.shop.spi.platform.OpsStaffPort opsStaffPort,
                              ai.neargo.shop.message.mapper.MessageMappers.NotifyLogMapper notifyLogMapper,
                              FaqMapper faqMapper,
                              ai.neargo.shop.spi.platform.AuditLogPort auditLogPort,
                              RateLimiter rateLimiter, ObjectMapper json) {
        this.templateMapper = templateMapper;
        this.settingPort = settingPort;
        this.opsStaffPort = opsStaffPort;
        this.messageMapper = messageMapper;
        this.ticketMapper = ticketMapper;
        this.subscribeMapper = subscribeMapper;
        this.notifyLogMapper = notifyLogMapper;
        this.faqMapper = faqMapper;
        this.auditLogPort = auditLogPort;
        this.rateLimiter = rateLimiter;
        this.json = json;
    }

    @Override
    public void push(String userNo, String type, String title, String body,
                     String link, String dedupKey) {
        pushTo(MsgMessage.RECEIVER_USER, userNo, type, title, body, link, dedupKey);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public void pushTo(String receiverType, String receiverNo, String type,
                       String title, String body, String link, String dedupKey) {
        pushTo(receiverType, receiverNo, type, title, body, link, dedupKey, null);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public void pushTo(String receiverType, String receiverNo, String type,
                       String title, String body, String link, String dedupKey, BizRef biz) {
        if (receiverNo == null || receiverNo.isBlank()) {
            // 事件里没带收件人：记日志但不抛 —— 抛了会让整条事件卡在队列里反复重试
            log.warn("skip message without receiver: title={} dedup={}", title, dedupKey);
            return;
        }
        /*
         * **查重要连软删的行一起看**（见 MessageMapper#countByDedupKeyIncludingDeleted）：
         * uk_msg_dedup 是单列唯一键、不含 deleted，而 selectCount 走逻辑删除过滤 ——
         * 口径不一致时「查重说没用过 → insert → 撞唯一键」，那条事件会无限重投。
         */
        boolean exists = DataScopeContext.executeWithoutScope(() ->
                messageMapper.countByDedupKeyIncludingDeleted(dedupKey)) > 0;
        if (exists) {
            return;   // 事件重投是正常现象，静默跳过而不是报错
        }

        MsgMessage m = new MsgMessage();
        m.setMessageNo(BizKey.next(BizKey.MESSAGE));
        m.setReceiverType(receiverType);
        m.setReceiverNo(receiverNo);
        m.setMsgType(type);
        m.setTitle(title);
        m.setBody(body);
        m.setLink(link);
        m.setIsRead(false);
        m.setDedupKey(dedupKey);
        m.setAt(System.currentTimeMillis());
        if (biz != null) {
            m.setBizType(biz.bizType());
            m.setBizNo(biz.bizNo());
            m.setStoreNo(biz.storeNo());
            m.setEntityNo(biz.entityNo());
        }
        DataScopeContext.executeWithoutScope(() -> messageMapper.insert(m));
    }

    @Override
    public Set<String> atMarketingDailyLimit(List<String> userNos) {
        return userNos.isEmpty() ? Set.of() : atMarketingDailyLimit(userNos, notifyQuota().dailyPerUser());
    }

    private Set<String> atMarketingDailyLimit(List<String> userNos, int limit) {
        if (limit <= 0) {
            return Set.copyOf(userNos);
        }
        long dayStart = BusinessCalendar.current().todayStartMillis();
        return DataScopeContext.executeWithoutScope(() -> Set.copyOf(messageMapper.<String>selectObjs(
                Wrappers.<MsgMessage>lambdaQuery().select(MsgMessage::getReceiverNo)
                        .eq(MsgMessage::getReceiverType, MsgMessage.RECEIVER_USER)
                        .eq(MsgMessage::getMsgType, MsgMessage.MARKETING)
                        .in(MsgMessage::getReceiverNo, userNos)
                        .ge(MsgMessage::getAt, dayStart)
                        .groupBy(MsgMessage::getReceiverNo)
                        .having("COUNT(*) >= {0}", limit))));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public boolean inboxMarketing(String userNo, String title, String body, String link, String dedupKey) {
        if (userNo == null || userNo.isBlank()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (!atMarketingDailyLimit(List.of(userNo)).isEmpty()) {
            return false;
        }
        // 同 pushTo：查重要连软删的行一起看，否则撞 uk_msg_dedup
        boolean exists = DataScopeContext.executeWithoutScope(() ->
                messageMapper.countByDedupKeyIncludingDeleted(dedupKey)) > 0;
        if (exists) {
            return false;
        }
        MsgMessage m = new MsgMessage();
        m.setMessageNo(BizKey.next(BizKey.MESSAGE));
        m.setReceiverType(MsgMessage.RECEIVER_USER);
        m.setReceiverNo(userNo);
        m.setMsgType(MsgMessage.MARKETING);
        m.setTitle(title);
        m.setBody(body);
        m.setLink(link);
        m.setIsRead(false);
        m.setDedupKey(dedupKey);
        m.setAt(now);
        DataScopeContext.executeWithoutScope(() -> messageMapper.insert(m));
        return true;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public boolean pushMarketing(String userNo, String templateNo, String title, String body,
                                 String link, String dedupKey) {
        if (userNo == null || userNo.isBlank() || templateNo == null || templateNo.isBlank()) {
            log.warn("skip marketing message without userNo/templateNo: dedup={}", dedupKey);
            return false;
        }
        // 停用即刻生效：运营停掉扰民模板的那一刻起，引用它的推送一条都不该再出去
        MsgTemplate tpl = templateMapper.selectOne(Wrappers.<MsgTemplate>lambdaQuery()
                .eq(MsgTemplate::getTemplateNo, templateNo).last("limit 1"));
        if (tpl == null || Boolean.FALSE.equals(tpl.getEnabled())) {
            log.info("[quota] 模板不存在或已停用，营销消息拦下 template={} user={}", templateNo, userNo);
            return false;
        }

        NotifyQuotaVO quota = notifyQuota();
        long now = System.currentTimeMillis();
        if (!atMarketingDailyLimit(List.of(userNo), quota.dailyPerUser()).isEmpty()) {
            return false;
        }

        // 同模板最小间隔 —— notify_message.templateNo 为此存在（见实体注释）
        boolean recent = DataScopeContext.executeWithoutScope(() ->
                messageMapper.selectCount(Wrappers.<MsgMessage>lambdaQuery()
                        .eq(MsgMessage::getReceiverType, MsgMessage.RECEIVER_USER)
                        .eq(MsgMessage::getReceiverNo, userNo)
                        .eq(MsgMessage::getTemplateNo, templateNo)
                        .ge(MsgMessage::getAt, now - quota.minIntervalHours() * 3600_000L))) > 0;
        if (recent) {
            log.info("[quota] 模板间隔拦下 user={} template={}", userNo, templateNo);
            return false;
        }

        // 同 pushTo：查重要连软删的行一起看，否则撞 uk_msg_dedup
        boolean exists = DataScopeContext.executeWithoutScope(() ->
                messageMapper.countByDedupKeyIncludingDeleted(dedupKey)) > 0;
        if (exists) {
            return false;
        }
        MsgMessage m = new MsgMessage();
        m.setMessageNo(BizKey.next(BizKey.MESSAGE));
        m.setReceiverType(MsgMessage.RECEIVER_USER);
        m.setReceiverNo(userNo);
        m.setMsgType(MsgMessage.MARKETING);
        m.setTemplateNo(templateNo);
        m.setTitle(title);
        m.setBody(body);
        m.setLink(link);
        m.setIsRead(false);
        m.setDedupKey(dedupKey);
        m.setAt(now);
        DataScopeContext.executeWithoutScope(() -> messageMapper.insert(m));
        return true;
    }

    @Override
    public List<MessageVO> list(String receiverType) {
        return rows(receiverType).stream().map(this::toVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public List<MessageVO> markRead(String receiverType, String messageNo) {
        MsgMessage m = messageMapper.selectOne(Wrappers.<MsgMessage>lambdaQuery()
                .eq(MsgMessage::getMessageNo, messageNo)
                // 属主 + 收件箱都进查询条件：messageNo 可猜，且同一个人的
                // C/B 两个收件箱不能互相标已读（会把对方的角标悄悄清掉）
                .eq(MsgMessage::getReceiverType, receiverType)
                .eq(MsgMessage::getReceiverNo, SecurityUtils.currentUserNo())
                .last("limit 1"));
        if (m == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        m.setIsRead(true);
        messageMapper.updateById(m);
        return list(receiverType);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public List<MessageVO> markAllRead(String receiverType) {
        MsgMessage patch = new MsgMessage();
        patch.setIsRead(true);
        messageMapper.update(patch, Wrappers.<MsgMessage>lambdaUpdate()
                .eq(MsgMessage::getReceiverType, receiverType)
                .eq(MsgMessage::getReceiverNo, SecurityUtils.currentUserNo())
                .eq(MsgMessage::getIsRead, false));
        return list(receiverType);
    }

    @Override
    public long unreadCount(String receiverType) {
        return unreadCountOf(receiverType, SecurityUtils.currentUserNo());
    }

    @Override
    public List<PaymentUnread> paymentUnreadScopes() {
        return messageMapper.paymentUnreadScopes(SecurityUtils.currentUserNo());
    }

    @Override
    public long unreadCountOf(String receiverType, String receiverNo) {
        return messageMapper.selectCount(Wrappers.<MsgMessage>lambdaQuery()
                .eq(MsgMessage::getReceiverType, receiverType)
                .eq(MsgMessage::getReceiverNo, receiverNo)
                .eq(MsgMessage::getIsRead, false));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public void subscribe(List<String> templateIds, boolean accepted) {
        String userNo = SecurityUtils.currentUserNo();
        List<String> requested = templateIds == null ? List.of() : templateIds;
        var allowed = WxSubscribePort.SCENES.stream()
                .map(wxSubscribePort::templateId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (requested.size() > 3 || requested.stream().anyMatch(id -> id == null || !allowed.contains(id))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        for (String templateId : new LinkedHashSet<>(requested)) {
            MsgSubscribe existing = subscribeMapper.selectOne(Wrappers.<MsgSubscribe>lambdaQuery()
                    .eq(MsgSubscribe::getUserNo, userNo)
                    .eq(MsgSubscribe::getTemplateId, templateId).last("limit 1"));
            if (existing != null) {
                existing.setAccepted(accepted);
                if (accepted) {
                    // 一次性订阅：每次「允许」都是新攒一次发送额度，不是覆盖开关
                    existing.setQuota((existing.getQuota() == null ? 0 : existing.getQuota()) + 1);
                }
                existing.setAt(System.currentTimeMillis());
                subscribeMapper.updateById(existing);
                continue;
            }
            MsgSubscribe s = new MsgSubscribe();
            s.setUserNo(userNo);
            s.setTemplateId(templateId);
            s.setAccepted(accepted);
            s.setQuota(accepted ? 1 : 0);
            s.setAt(System.currentTimeMillis());
            subscribeMapper.insert(s);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public TicketVO createTicket(String subject, String content, String orderNo) {
        MsgTicket t = new MsgTicket();
        t.setTicketNo(BizKey.next(BizKey.TICKET));
        t.setUserNo(SecurityUtils.currentUserNo());
        t.setSubject(subject);
        t.setContent(content);
        t.setOrderNo(orderNo);
        t.setStatus(MsgTicket.OPEN);
        t.setSource(MsgTicket.SOURCE_C_USER);
        t.setStoreDropped(false);
        ticketMapper.insert(t);
        notifyHandlers(t);
        return toVO(t);
    }

    /*
     * P-N-1：新工单进有权处理的客服的收件箱。同域直推，不绕 Outbox ——
     * 工单和通知在同一个事务里，没有跨域一致性问题要解。
     * 按权限码找人而不是按角色名：角色随时会被运营改组（见 OpsStaffPort）。
     * 商户回报走同一条：客服在同一个工单池里处理两种来源。
     */
    private void notifyHandlers(MsgTicket t) {
        for (String staffNo : opsStaffPort.staffNosWithPerm(Perms.MESSAGE_TICKET_HANDLE)) {
            pushTo(MsgMessage.RECEIVER_OPS, staffNo, SYSTEM,
                    "新工单", "「" + t.getSubject() + "」等待处理",
                    "/messages?tab=tickets",   // ops-web 的工单池就在消息页的 tickets tab
                    "TICKET:" + t.getTicketNo() + ":" + staffNo);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public FeedbackVO createMerchantFeedback(MerchantFeedbackCommand cmd) {
        String userNo = SecurityUtils.currentUserNo();
        if (!rateLimiter.tryAcquire("feedback:submit:" + userNo, FEEDBACK_RULE).allowed()) {
            throw BizException.of(ErrorCode.TOO_MANY_REQUESTS);
        }
        String description = cmd.description().strip();
        MsgTicket t = new MsgTicket();
        t.setTicketNo(BizKey.next(BizKey.TICKET));
        t.setUserNo(userNo);
        // 客服列表一眼能扫：[分类] + 描述前 40 字
        t.setSubject("[" + cmd.category() + "] " + FeedbackDiagnostics.truncate(description, 40));
        t.setContent(description);
        t.setStatus(MsgTicket.OPEN);
        t.setSource(MsgTicket.SOURCE_B_MERCHANT);
        t.setCategory(cmd.category());
        t.setStoreNo(cmd.storeNo());
        t.setStoreDropped(cmd.storeDropped());
        t.setClientVersion(FeedbackDiagnostics.truncate(cmd.appVersion().strip(), 32));
        t.setClientPlatform(clientPlatform(cmd.platform()));
        t.setErrorCode(FeedbackDiagnostics.truncate(cmd.errorCode(), 64));
        t.setPage(FeedbackDiagnostics.truncate(cmd.page(), 128));
        List<DiagnosticVO> diagnostics = FeedbackDiagnostics.sanitize(cmd.diagnostics());
        t.setDiagnostics(diagnostics.isEmpty() ? null : json.writeValueAsString(diagnostics));
        ticketMapper.insert(t);
        notifyHandlers(t);
        return toFeedbackVO(t);
    }

    /** App 送的是 Dart {@code TargetPlatform.name}：android / iOS；桌面与调试环境的值归 OTHER，不拒单 */
    private static String clientPlatform(String platform) {
        if (platform == null) {
            return "OTHER";
        }
        return switch (platform.strip().toLowerCase(java.util.Locale.ROOT)) {
            case "android" -> "ANDROID";
            case "ios" -> "IOS";
            default -> "OTHER";
        };
    }

    @Override
    public List<FeedbackVO> myMerchantFeedback() {
        return ticketMapper.selectList(Wrappers.<MsgTicket>lambdaQuery()
                        .eq(MsgTicket::getSource, MsgTicket.SOURCE_B_MERCHANT)
                        .eq(MsgTicket::getUserNo, SecurityUtils.currentUserNo())
                        .orderByDesc(MsgTicket::getId)
                        .last("limit " + MY_FEEDBACK_LIMIT)).stream()
                .map(this::toFeedbackVO).toList();
    }

    @Override
    public List<DiagnosticVO> ticketDiagnostics(String ticketNo) {
        MsgTicket t = requireTicket(ticketNo);
        if (t.getDiagnostics() == null || t.getDiagnostics().isBlank()) {
            return List.of();
        }
        return json.readValue(t.getDiagnostics(), new TypeReference<List<DiagnosticVO>>() { });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public int purgeTicketDiagnostics(LocalDateTime createdBefore) {
        // update(null, wrapper)：显式 set null —— updateById 会跳过 null 字段，那句 set 根本不生成
        return ticketMapper.update(null, Wrappers.<MsgTicket>lambdaUpdate()
                .set(MsgTicket::getDiagnostics, null)
                .isNotNull(MsgTicket::getDiagnostics)
                .lt(MsgTicket::getCreatedAt, createdBefore));
    }

    private FeedbackVO toFeedbackVO(MsgTicket t) {
        return new FeedbackVO(t.getTicketNo(), t.getCategory(), t.getContent(), t.getStatus(), t.getReply(),
                t.getStoreNo(),
                t.getCreatedAt() == null ? null : t.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toString(),
                t.getRepliedAt() == null ? null : Instant.ofEpochMilli(t.getRepliedAt()).toString());
    }

    @Override
    public List<TicketVO> myTickets() {
        // 只看 C 端来源：商户回报的提单人号段与 C 端账号只是恰好不撞，不能靠它隔离（F6）
        return ticketMapper.selectList(Wrappers.<MsgTicket>lambdaQuery()
                        .eq(MsgTicket::getSource, MsgTicket.SOURCE_C_USER)
                        .eq(MsgTicket::getUserNo, SecurityUtils.currentUserNo())
                        .orderByDesc(MsgTicket::getId)).stream()
                .map(this::toVO).toList();
    }

    @Override
    public TicketVO ticket(String ticketNo) {
        MsgTicket t = ticketMapper.selectOne(Wrappers.<MsgTicket>lambdaQuery()
                .eq(MsgTicket::getTicketNo, ticketNo)
                .eq(MsgTicket::getSource, MsgTicket.SOURCE_C_USER)
                .eq(MsgTicket::getUserNo, SecurityUtils.currentUserNo())
                .last("limit 1"));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return toVO(t);
    }

    @Override
    public List<FaqVO> faq() {
        return faqMapper.selectList(Wrappers.<MsgFaq>lambdaQuery()
                        .eq(MsgFaq::getPublished, true)
                        .orderByAsc(MsgFaq::getSort))
                .stream().map(f -> FaqVO.forC(f.getQuestion(), f.getAnswer(), f.getCategory()))
                .toList();
    }

    // ---------------------------------------------------------------- 平台侧（P-14.2）

    @Override
    public List<TicketVO> opsTickets(String status) {
        return opsTickets(status, null);
    }

    @Override
    public List<TicketVO> opsTickets(String status, String source) {
        /*
         * 不按 userNo 过滤 —— 这是平台视角，要看到所有人的单。
         * C 端的 myTickets() 才带 userNo 条件，两者的区别就在这一行。
         */
        return ticketMapper.selectList(Wrappers.<MsgTicket>lambdaQuery()
                        .eq(status != null && !status.isBlank(), MsgTicket::getStatus, status)
                        .eq(source != null && !source.isBlank(), MsgTicket::getSource, source)
                        // 未处理的排前面，同状态内新单在前：客服要先看没人管过的
                        .orderByAsc(MsgTicket::getStatus)
                        .orderByDesc(MsgTicket::getId)).stream()
                .map(this::toVO).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public TicketVO replyTicket(String ticketNo, String reply, String operatorNo) {
        if (reply == null || reply.isBlank()) {
            // 空回复会让工单变成 REPLIED 而用户什么也没收到 —— 比不回更糟，
            // 因为它把单子从待处理队列里移走了
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MsgTicket t = requireTicket(ticketNo);
        if (MsgTicket.CLOSED.equals(t.getStatus())) {
            // 用 CONFLICT 而不是 ORDER_STATE_ILLEGAL：后者的名字里带 ORDER，
            // 出现在工单的错误链路上会让排查的人先去翻订单状态机
            throw BizException.of(ErrorCode.CONFLICT);
        }
        t.setReply(reply);
        t.setRepliedAt(System.currentTimeMillis());
        t.setRepliedBy(operatorNo);
        t.setStatus(MsgTicket.REPLIED);
        ticketMapper.updateById(t);
        if (MsgTicket.SOURCE_B_MERCHANT.equals(t.getSource())) {
            /*
             * F8：商户回报的回复要让他知道。推给提单的商户账号（RECEIVER_STAFF），**账号级、不带门店** ——
             * GET /biz/message 只按收件人查，选哪家店都看得到。dedup 带回复时刻：同一张单可以回不止一次。
             */
            pushTo(MsgMessage.RECEIVER_STAFF, t.getUserNo(), SYSTEM, "问题回报有回复",
                    "回报 " + t.getTicketNo() + "：" + FeedbackDiagnostics.truncate(reply.strip(), 120),
                    null, "FEEDBACK_REPLY:" + t.getTicketNo() + ":" + t.getRepliedAt());
        }
        return toVO(t);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public TicketVO closeTicket(String ticketNo, String operatorNo) {
        MsgTicket t = requireTicket(ticketNo);
        if (MsgTicket.CLOSED.equals(t.getStatus())) {
            return toVO(t);   // 幂等：重复关闭不报错
        }
        t.setStatus(MsgTicket.CLOSED);
        // 关单也记处理人：没回复直接关的单，事后要能查是谁关的
        t.setRepliedBy(operatorNo);
        ticketMapper.updateById(t);
        return toVO(t);
    }

    /** 平台侧按单号取单，**不带 userNo 条件** —— 客服要处理的是别人的单 */
    private MsgTicket requireTicket(String ticketNo) {
        MsgTicket t = ticketMapper.selectOne(Wrappers.<MsgTicket>lambdaQuery()
                .eq(MsgTicket::getTicketNo, ticketNo).last("limit 1"));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return t;
    }

    private List<MsgMessage> rows(String receiverType) {
        return messageMapper.selectList(Wrappers.<MsgMessage>lambdaQuery()
                .eq(MsgMessage::getReceiverType, receiverType)
                .eq(MsgMessage::getReceiverNo, SecurityUtils.currentUserNo())
                .orderByDesc(MsgMessage::getAt).orderByDesc(MsgMessage::getId));
    }

    private MessageVO toVO(MsgMessage m) {
        return new MessageVO(m.getMessageNo(), m.getMsgType(), m.getTitle(), m.getBody(),
                m.getLink(), Boolean.TRUE.equals(m.getIsRead()), m.getAt() == null ? 0L : m.getAt(),
                m.getBizType(), m.getBizNo(), m.getStoreNo(), m.getEntityNo());
    }

    // ---------------------------------------------------------------- 运营侧 FAQ（P-14.2.4）

    @Override
    public ai.neargo.shop.common.PageData<FaqVO> opsFaqs(long page, long size) {
        // 运营编辑视图：所有条目，含草稿
        List<FaqVO> all = faqMapper.selectList(Wrappers.<MsgFaq>lambdaQuery()
                        .orderByAsc(MsgFaq::getSort)).stream()
                .map(this::toFaqVO).toList();
        return ai.neargo.shop.common.PageData.ofAll(all, page, size);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public FaqVO saveFaq(SaveFaqCommand cmd, String operatorNo) {
        if (cmd.faqNo() != null && !cmd.faqNo().isBlank()) {
            // 更新
            MsgFaq f = faqMapper.selectOne(Wrappers.<MsgFaq>lambdaQuery()
                    .eq(MsgFaq::getFaqNo, cmd.faqNo()).last("limit 1"));
            if (f == null) throw BizException.of(ErrorCode.NOT_FOUND);
            f.setQuestion(cmd.question());
            f.setAnswer(cmd.answer());
            f.setCategory(cmd.category() == null ? f.getCategory() : cmd.category());
            f.setSort(cmd.sort() == null ? f.getSort() : cmd.sort());
            faqMapper.updateById(f);
            auditLogPort.record("FAQ_UPDATE", f.getFaqNo(), cmd.question());
            return toFaqVO(f);
        }
        // 新建
        MsgFaq f = new MsgFaq();
        f.setFaqNo(BizKey.next("FAQ"));
        f.setQuestion(cmd.question());
        f.setAnswer(cmd.answer() == null ? "" : cmd.answer());
        f.setCategory(cmd.category() == null ? "" : cmd.category());
        f.setSort(cmd.sort() == null ? 0 : cmd.sort());
        f.setPublished(false); // 草稿状态，显式上架才对 C 端可见
        faqMapper.insert(f);
        auditLogPort.record("FAQ_CREATE", f.getFaqNo(), cmd.question());
        return toFaqVO(f);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public FaqVO setFaqPublished(String faqNo, boolean published, String operatorNo) {
        MsgFaq f = faqMapper.selectOne(Wrappers.<MsgFaq>lambdaQuery()
                .eq(MsgFaq::getFaqNo, faqNo).last("limit 1"));
        if (f == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (published && (f.getAnswer() == null || f.getAnswer().isBlank())) {
            // 空答案比没有条目更糟：用户点进去只看到空白
            throw BizException.of(ErrorCode.FAQ_ANSWER_REQUIRED);
        }
        f.setPublished(published);
        faqMapper.updateById(f);
        auditLogPort.record(published ? "FAQ_PUBLISH" : "FAQ_UNPUBLISH", faqNo, f.getQuestion());
        return toFaqVO(f);
    }

    // ---------------------------------------------------------------- 运营侧工单（补齐）

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public TicketVO assignTicket(String ticketNo, String assigneeNo, String operatorNo) {
        MsgTicket t = requireTicket(ticketNo);
        t.setAssignedTo(assigneeNo);
        t.setAssignedAt(System.currentTimeMillis());
        ticketMapper.updateById(t);
        auditLogPort.record("TICKET_ASSIGN", ticketNo, "指派给 " + assigneeNo);
        return toVO(t);
    }

    @Override
    public TicketVO addProxyAction(String ticketNo, String action, String operatorNo) {
        // 只写审计日志：代客操作本身已在对应业务端点完成，这里只留痕「在工单上下文里做的」
        MsgTicket t = requireTicket(ticketNo);
        auditLogPort.record("TICKET_PROXY_ACTION", ticketNo, action);
        return toVO(t);
    }

    private FaqVO toFaqVO(MsgFaq f) {
        return new FaqVO(f.getFaqNo(), f.getQuestion(), f.getAnswer(), f.getCategory(),
                f.getSort(), f.getPublished());
    }

    private TicketVO toVO(MsgTicket t) {
        return new TicketVO(t.getTicketNo(), t.getSubject(), t.getContent(), t.getOrderNo(),
                t.getStatus(), t.getReply(),
                t.getCreatedAt() == null ? 0L
                        : t.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                t.getRepliedAt(),
                t.getSource() == null ? MsgTicket.SOURCE_C_USER : t.getSource(), t.getCategory(), t.getStoreNo(),
                Boolean.TRUE.equals(t.getStoreDropped()), t.getClientVersion(), t.getClientPlatform());
    }
    // ---------------------------------------------------------------- 平台侧 · 触达（P-14.1）

    /** 频控参数键与默认值。默认**保守**：没配过不等于不限 */
    private static final String QUOTA_KEY = "notify.quota";
    private static final String QUOTA_DEFAULT = "{\"dailyPerUser\":5,\"minIntervalHours\":24}";

    @Override
    public List<TemplateVO> opsTemplates() {
        long since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        return templateMapper.selectList(Wrappers.<MsgTemplate>lambdaQuery()
                        // 同一模板号的多语言必须相邻：按 id 排的话，
                        // 后补的英文译文会掉到列表最后，与它的中文原文隔着十几行
                        .orderByAsc(MsgTemplate::getTemplateNo)
                        .orderByAsc(MsgTemplate::getLang)).stream()
                .map(t -> new TemplateVO(t.getTemplateNo(), t.getName(), t.getChannel(),
                        // 同一个模板号现在会有多行（每种语言一行，V145）——
                        // 不下发 lang 的话，运营在列表上看到两条一模一样的
                        t.getLang(), t.getContent(), t.getProviderTemplateId(),
                        !Boolean.FALSE.equals(t.getEnabled()),
                        sentCountOf(t, since)))
                .toList();
    }

    @Override
    public ai.neargo.shop.common.PageData<ai.neargo.shop.message.dto.MessageVOs.InAppLogVO>
            opsInAppMessages(String receiverType, String receiverNo,
                             String from, String to, long page, long size) {
        /*
         * 与发送记录同一套口径（见 NotifyLogServiceImpl.list）：
         * 「到 X 日」含当天，所以是次日零点的开区间；条件值先算好再传 ——
         * MyBatis-Plus 的 ge(condition, col, value) 的 value 是提前求值的。
         */
        Long fromAt = dayStart(from);
        Long toAt = dayEndExclusive(to);
        var q = Wrappers.<MsgMessage>lambdaQuery()
                .eq(receiverType != null && !receiverType.isBlank(),
                        MsgMessage::getReceiverType, receiverType)
                .eq(receiverNo != null && !receiverNo.isBlank(),
                        MsgMessage::getReceiverNo, receiverNo)
                .ge(fromAt != null, MsgMessage::getAt, fromAt)
                .lt(toAt != null, MsgMessage::getAt, toAt)
                .orderByDesc(MsgMessage::getId);
        // 平台侧运维视图，没有数据域概念；走库分页，这张表会一直涨
        return DataScopeContext.executeWithoutScope(() ->
                ai.neargo.shop.common.MybatisPages.of(
                        messageMapper.selectPage(
                                com.baomidou.mybatisplus.extension.plugins.pagination.Page
                                        .of(page, size), q)
                                .convert(m -> new ai.neargo.shop.message.dto.MessageVOs.InAppLogVO(
                                        m.getMessageNo(), m.getReceiverType(), m.getReceiverNo(),
                                        m.getMsgType(), m.getTitle(), m.getTemplateNo(),
                                        Boolean.TRUE.equals(m.getIsRead()), m.getAt()))));
    }

    /** notify_message.at 存的是毫秒时间戳，不是 DATETIME —— 与 sys_notify_log 不同，别照抄 */
    private Long dayStart(String day) {
        return day == null || day.isBlank() ? null
                : java.time.LocalDate.parse(day.trim()).atStartOfDay(BusinessCalendar.current().zone()).toInstant().toEpochMilli();
    }

    private Long dayEndExclusive(String day) {
        return day == null || day.isBlank() ? null
                : java.time.LocalDate.parse(day.trim()).plusDays(1).atStartOfDay(BusinessCalendar.current().zone()).toInstant().toEpochMilli();
    }

    /**
     * 近 30 天发送量。**按通道取不同的真源** —— 这是这个数唯一能对的方式：
     *
     * <ul>
     *   <li>站内信：它就是 {@code notify_message} 那张表</li>
     *   <li>其余四条外发通道：它们**不写** {@code notify_message}，只写 {@code sys_notify_log}</li>
     * </ul>
     *
     * <p>此前一律按 {@code notify_message} 数，于是外发模板<b>永远显示 0</b> ——
     * 而 {@code TPL_SMS_OTP} 真发了十几次。运营拿这一列判断「哪条模板可以下线」，
     * 一个恒为 0 的数会让他把还在用的模板停掉。
     */
    private long sentCountOf(MsgTemplate t, long since) {
        if (MsgTemplate.CHANNEL_INAPP.equals(t.getChannel())) {
            return messageMapper.selectCount(Wrappers.<MsgMessage>lambdaQuery()
                    .eq(MsgMessage::getTemplateNo, t.getTemplateNo())
                    .ge(MsgMessage::getAt, since));
        }
        java.time.LocalDateTime from = java.time.Instant.ofEpochMilli(since)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime();
        return DataScopeContext.executeWithoutScope(() ->
                notifyLogMapper.selectCount(Wrappers.<SysNotifyLog>lambdaQuery()
                        .eq(SysNotifyLog::getTemplateNo, t.getTemplateNo())
                        .ge(SysNotifyLog::getCreatedAt, from)));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.NOTIFICATION_TX_MANAGER)
    public TemplateVO setTemplateEnabled(String templateNo, boolean enabled, String operatorNo) {
        MsgTemplate t = templateMapper.selectOne(Wrappers.<MsgTemplate>lambdaQuery()
                .eq(MsgTemplate::getTemplateNo, templateNo).last("limit 1"));
        if (t == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        t.setEnabled(enabled);
        templateMapper.updateById(t);
        return opsTemplates().stream()
                .filter(v -> v.templateNo().equals(templateNo)).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    @Override
    public NotifyQuotaVO notifyQuota() {
        return parseQuota(settingPort.get(QUOTA_KEY, QUOTA_DEFAULT));
    }

    @Override
    public NotifyQuotaVO saveNotifyQuota(int dailyPerUser, int minIntervalHours, String operatorNo) {
        if (dailyPerUser <= 0 || minIntervalHours <= 0) {
            // 0 等于没有频控，但界面上看着像配了 —— 比不配更危险
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        settingPort.put(QUOTA_KEY,
                "{\"dailyPerUser\":%d,\"minIntervalHours\":%d}".formatted(dailyPerUser, minIntervalHours),
                operatorNo);
        return new NotifyQuotaVO(dailyPerUser, minIntervalHours);
    }

    /** 只有两个整数，手解比引 JSON 依赖轻；解析失败回落默认值而不是抛异常 —— 频控读不出来不该让页面打不开 */
    private NotifyQuotaVO parseQuota(String jsonText) {
        return new NotifyQuotaVO(intField(jsonText, "dailyPerUser", 5),
                intField(jsonText, "minIntervalHours", 24));
    }

    private static int intField(String jsonText, String key, int fallback) {
        var m = java.util.regex.Pattern.compile("\"" + key + "\"\\s*:\\s*(\\d+)").matcher(jsonText);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }

}
