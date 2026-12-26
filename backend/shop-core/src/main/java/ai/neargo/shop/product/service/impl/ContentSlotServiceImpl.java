package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.IsoTime;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.TimeInputs;
import ai.neargo.shop.product.dto.SlotVOs.ContentSlotVO;
import ai.neargo.shop.product.dto.SlotVOs.SlotSaveCmd;
import ai.neargo.shop.product.mapper.TopicGoodsSqlMapper;
import ai.neargo.shop.product.policy.TopicTypes;
import ai.neargo.shop.product.service.ContentSlotService;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.store.entity.PrdTopic;
import ai.neargo.shop.store.entity.PrdTopicGoods;
import ai.neargo.shop.store.mapper.TopicMappers.TopicGoodsMapper;
import ai.neargo.shop.store.mapper.TopicMappers.TopicMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 内容位，存在专题表 {@code prd_topic} 里（{@link TopicTypes#SLOTS} 三种类型），商品存 {@code prd_topic_goods}。
 * <b>平台级配置</b>：首页展示什么是全平台一致的事，按运营的商家域裁它没有意义，所以读写都解数据域。
 */
@Service
public class ContentSlotServiceImpl implements ContentSlotService {

    /** 一个楼层里放多少件。超过这个数首页要滑很久，而运营在表单里看不出来。 */
    private static final int MAX_GOODS = 30;

    private final TopicMapper topicMapper;
    private final TopicGoodsMapper topicGoodsMapper;
    private final TopicGoodsSqlMapper topicGoodsSqlMapper;
    private final GoodsQueryPort goodsPort;
    private final ObjectMapper json;

    public ContentSlotServiceImpl(TopicMapper topicMapper, TopicGoodsMapper topicGoodsMapper,
                                  TopicGoodsSqlMapper topicGoodsSqlMapper, GoodsQueryPort goodsPort,
                                  ObjectMapper json) {
        this.topicMapper = topicMapper;
        this.topicGoodsMapper = topicGoodsMapper;
        this.topicGoodsSqlMapper = topicGoodsSqlMapper;
        this.goodsPort = goodsPort;
        this.json = json;
    }

    @Override
    public List<ContentSlotVO> opsSlots(String kind, Boolean enabled, String keyword, boolean showArchived) {
        LambdaQueryWrapper<PrdTopic> w = slots()
                .eq(kind != null && !kind.isBlank(), PrdTopic::getTopicType, kind)
                .eq(enabled != null, PrdTopic::getEnabled, flag(enabled))
                .eq(!showArchived, PrdTopic::getStatus, TopicTypes.ACTIVE)
                .orderByAsc(PrdTopic::getTopicType)
                .orderByAsc(PrdTopic::getSort)
                .orderByDesc(PrdTopic::getId);
        if (keyword != null && !keyword.isBlank()) {
            w.and(q -> q.like(PrdTopic::getTopicNo, keyword).or().like(PrdTopic::getTitle, keyword));
        }
        List<PrdTopic> rows = scoped(() -> topicMapper.selectList(w));
        Map<String, List<String>> goods = goodsOf(rows.stream().map(PrdTopic::getTopicNo).toList());
        return rows.stream().map(r -> toVO(r, goods.getOrDefault(r.getTopicNo(), List.of()))).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ContentSlotVO saveSlot(SlotSaveCmd cmd) {
        if (cmd == null || cmd.title() == null || cmd.title().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String kind = cmd.kind() == null ? TopicTypes.HOME_FLOOR : cmd.kind();
        if (!TopicTypes.SLOTS.contains(kind)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        LocalDateTime online = requireTime(cmd.onlineAt());
        LocalDateTime offline = requireTime(cmd.offlineAt());
        requireOrder(online, offline);
        Map<String, String> goods = checkedGoods(kind, cmd.goodsNos());

        boolean isNew = cmd.slotNo() == null || cmd.slotNo().isBlank();
        PrdTopic row = isNew ? new PrdTopic() : require(cmd.slotNo());
        if (isNew) {
            row.setTopicNo(BizKey.next(BizKey.CONTENT_SLOT));
            row.setStatus(TopicTypes.ACTIVE);
        }
        row.setTitle(cmd.title().trim());
        row.setTopicType(kind);
        row.setSort(cmd.sort() == null ? 0 : cmd.sort());
        row.setCommunityNos(writeJson(dedup(cmd.communityNos())));
        row.setStartAt(online);
        row.setEndAt(offline);
        row.setEnabled(flag(cmd.enabled() == null || cmd.enabled()));
        scoped(() -> isNew ? topicMapper.insert(row) : topicMapper.updateById(row));
        replaceGoods(row.getTopicNo(), goods);
        return view(row.getTopicNo());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ContentSlotVO setEnabled(String slotNo, boolean enabled) {
        PrdTopic row = require(slotNo);
        row.setEnabled(flag(enabled));
        scoped(() -> topicMapper.updateById(row));
        return view(slotNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public ContentSlotVO setSchedule(String slotNo, String onlineAt, String offlineAt) {
        PrdTopic row = require(slotNo);
        LocalDateTime online = requireTime(onlineAt);
        LocalDateTime offline = requireTime(offlineAt);
        requireOrder(online, offline);
        row.setStartAt(online);
        row.setEndAt(offline);
        scoped(() -> topicMapper.updateById(row));
        return view(slotNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public long archive(String slotNo) {
        PrdTopic row = require(slotNo);
        LocalDateTime at = LocalDateTime.now();
        row.setStatus(TopicTypes.ARCHIVED);
        row.setArchivedAt(at);
        scoped(() -> topicMapper.updateById(row));
        return millis(at);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void unarchive(String slotNo) {
        PrdTopic row = require(slotNo);
        // 归档时间要清成空，updateById 会跳过 null 字段，所以显式 set
        scoped(() -> topicMapper.update(null, Wrappers.<PrdTopic>lambdaUpdate()
                .eq(PrdTopic::getId, row.getId())
                .set(PrdTopic::getStatus, TopicTypes.ACTIVE)
                .set(PrdTopic::getArchivedAt, null)));
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 商品校验，返回有序的 货号 → 商家主体号。<b>HOME_FLOOR 必须有货</b>：没有货的楼层在首页上是一块空白，
     * 而运营看着自己刚保存的配置，以为它在生效。
     *
     * <p>其余形态这一版不带内容（没有承接位），传了也不存 —— 存了会变成
     * 「配置在库里、端上没人读」的第二种假象。
     */
    private Map<String, String> checkedGoods(String kind, List<String> raw) {
        if (!TopicTypes.HOME_FLOOR.equals(kind)) {
            return Map.of();
        }
        List<String> nos = dedup(raw);
        if (nos.isEmpty() || nos.size() > MAX_GOODS) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String no : nos) {
            // 货号打错一位不会有任何报错，那一格在首页上**静默消失**
            out.put(no, goodsPort.snapshotOfGoods(no)
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND)).merchantNo());
        }
        return out;
    }

    private void replaceGoods(String topicNo, Map<String, String> entityOfGoods) {
        scoped(() -> topicGoodsSqlMapper.purgeAll(topicNo));
        int sort = 0;
        for (Map.Entry<String, String> e : entityOfGoods.entrySet()) {
            PrdTopicGoods row = new PrdTopicGoods();
            row.setTopicNo(topicNo);
            row.setGoodsNo(e.getKey());
            row.setSkuNo("");
            row.setEntityNo(e.getValue());
            row.setSort(sort++);
            scoped(() -> topicGoodsMapper.insert(row));
        }
    }

    private Map<String, List<String>> goodsOf(List<String> topicNos) {
        if (topicNos.isEmpty()) {
            return Map.of();
        }
        return scoped(() -> topicGoodsMapper.selectList(Wrappers.<PrdTopicGoods>lambdaQuery()
                        .in(PrdTopicGoods::getTopicNo, topicNos)
                        .orderByAsc(PrdTopicGoods::getSort)
                        .orderByAsc(PrdTopicGoods::getId))).stream()
                .collect(Collectors.groupingBy(PrdTopicGoods::getTopicNo,
                        Collectors.mapping(PrdTopicGoods::getGoodsNo, Collectors.toList())));
    }

    /** 去重但**保持顺序** —— 顺序就是展示顺序，用 Set 会把它洗掉。 */
    private static List<String> dedup(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                seen.add(s.trim());
            }
        }
        return new ArrayList<>(seen);
    }

    private static LocalDateTime requireTime(String iso) {
        LocalDateTime at = TimeInputs.jvmLocal(iso);
        if (at == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return at;
    }

    /** 与运营端 mock 同一条规矩：下线不晚于上线的位子，配好当天就是死的 */
    private static void requireOrder(LocalDateTime online, LocalDateTime offline) {
        if (!offline.isAfter(online)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** 只认运营位三种类型：同一张表里还有专题，拿专题号来改内容位要当作不存在 */
    private static LambdaQueryWrapper<PrdTopic> slots() {
        return Wrappers.<PrdTopic>lambdaQuery().in(PrdTopic::getTopicType, TopicTypes.SLOTS);
    }

    private PrdTopic require(String slotNo) {
        PrdTopic row = scoped(() -> topicMapper.selectOne(
                slots().eq(PrdTopic::getTopicNo, slotNo).last("limit 1")));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }

    private static Integer flag(Boolean on) {
        return Boolean.TRUE.equals(on) ? 1 : 0;
    }

    /**
     * 空列表写成 {@code "[]"} 而不是 null。
     *
     * <p><b>写 null 的话「清空」这件事根本不会发生</b>：MyBatis-Plus 的
     * {@code updateById} 会跳过为 null 的字段，那句 set 压根不生成 ——
     * 运营把投放社区删干净、保存、页面提示成功，而库里还是原来那几个社区。
     */
    private String writeJson(List<String> v) {
        return json.writeValueAsString(v == null ? List.of() : v);
    }

    private List<String> readJson(String v) {
        if (v == null || v.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(v, new TypeReference<List<String>>() { });
        } catch (RuntimeException e) {
            // 手改过库、或者早期写坏的行。返回空好过让整页 500
            return List.of();
        }
    }

    private ContentSlotVO view(String slotNo) {
        return toVO(require(slotNo), goodsOf(List.of(slotNo)).getOrDefault(slotNo, List.of()));
    }

    private ContentSlotVO toVO(PrdTopic r, List<String> goodsNos) {
        return new ContentSlotVO(r.getTopicNo(), r.getTitle(), r.getTopicType(),
                r.getSort() == null ? 0 : r.getSort(),
                readJson(r.getCommunityNos()), goodsNos,
                IsoTime.toIso(r.getStartAt()), IsoTime.toIso(r.getEndAt()),
                Integer.valueOf(1).equals(r.getEnabled()),
                r.getArchivedAt() == null ? null : millis(r.getArchivedAt()));
    }

    /** 专题表的时间按 JVM 时区写（与 {@link IsoTime} 一致，部署环境是 UTC） */
    private static long millis(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
