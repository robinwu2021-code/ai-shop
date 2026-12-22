package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.policy.TopicTypes;
import ai.neargo.shop.store.entity.PrdTopic;
import ai.neargo.shop.store.entity.PrdTopicGoods;
import ai.neargo.shop.store.mapper.TopicMappers.TopicGoodsMapper;
import ai.neargo.shop.store.mapper.TopicMappers.TopicMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 首页楼层此刻该出哪些货。<b>没配就返回空，由调用方按销量兜底</b> ——
 * 在这里也兜一次的话，「首页该展示什么」就有两处判断，迟早分岔。
 */
@Component
class HomeFloorReader {

    private final TopicMapper topicMapper;
    private final TopicGoodsMapper topicGoodsMapper;
    private final ObjectMapper json;

    HomeFloorReader(TopicMapper topicMapper, TopicGoodsMapper topicGoodsMapper, ObjectMapper json) {
        this.topicMapper = topicMapper;
        this.topicGoodsMapper = topicGoodsMapper;
        this.json = json;
    }

    /**
     * 生效 = 未归档 + 开关开着 + 此刻在上下线时间之间 + 投放社区命中（没写社区 = 全部社区）。
     *
     * @param communityNo 当前社区；为空表示用户还没选社区，只取「全部社区」的位子
     * @return 有序货号，多个楼层按 sort 依次拼接
     */
    List<String> goodsNos(String communityNo) {
        LocalDateTime now = LocalDateTime.now();
        // 平台级配置，C 端会话没有对应的数据域
        return DataScopeContext.executeWithoutScope(() -> {
            List<String> topicNos = topicMapper.selectList(Wrappers.<PrdTopic>lambdaQuery()
                            .eq(PrdTopic::getTopicType, TopicTypes.HOME_FLOOR)
                            .eq(PrdTopic::getStatus, TopicTypes.ACTIVE)
                            .eq(PrdTopic::getEnabled, 1)
                            .and(w -> w.isNull(PrdTopic::getStartAt).or().le(PrdTopic::getStartAt, now))
                            .and(w -> w.isNull(PrdTopic::getEndAt).or().gt(PrdTopic::getEndAt, now))
                            .orderByAsc(PrdTopic::getSort)
                            .orderByAsc(PrdTopic::getId)).stream()
                    .filter(t -> hits(t.getCommunityNos(), communityNo))
                    .map(PrdTopic::getTopicNo).toList();
            if (topicNos.isEmpty()) {
                return List.of();
            }
            Map<String, List<String>> goods = topicGoodsMapper.selectList(Wrappers.<PrdTopicGoods>lambdaQuery()
                            .in(PrdTopicGoods::getTopicNo, topicNos)
                            .orderByAsc(PrdTopicGoods::getSort)
                            .orderByAsc(PrdTopicGoods::getId)).stream()
                    .collect(Collectors.groupingBy(PrdTopicGoods::getTopicNo,
                            Collectors.mapping(PrdTopicGoods::getGoodsNo, Collectors.toList())));
            // 跨楼层去重但保序：同一件货被两个楼层都配上时，按先出现的那个位置展示
            LinkedHashSet<String> out = new LinkedHashSet<>();
            topicNos.forEach(no -> out.addAll(goods.getOrDefault(no, List.of())));
            return new ArrayList<>(out);
        });
    }

    /** 位子没写社区 = 投全部社区（与商品可见性相反的默认：版位是运营给全平台配的） */
    private boolean hits(String communityNosJson, String communityNo) {
        if (communityNosJson == null || communityNosJson.isBlank()) {
            return true;
        }
        List<String> scope;
        try {
            scope = json.readValue(communityNosJson, new TypeReference<List<String>>() { });
        } catch (RuntimeException e) {
            return true;
        }
        return scope.isEmpty() || communityNo != null && !communityNo.isBlank() && scope.contains(communityNo);
    }
}
