package ai.neargo.shop.food.scenario;

import tools.jackson.databind.ObjectMapper;

/**
 * 冻结快照存在 MySQL 的 json 列里，读回来会被重新排版（冒号后加空格、键重排）；H2 原样返回。
 * 生产侧 {@code PublicationDocuments.hash} 先规范化再算哈希，所以测试也按 JSON 结构比，不按原文。
 */
final class JsonSnapshots {
    private static final ObjectMapper JSON = new ObjectMapper();

    private JsonSnapshots() {
    }

    /** 解析后再紧凑输出：{@code "key":value} 这样的片段在两种库上写法一致（键序不影响片段匹配）。 */
    static String compact(String json) {
        return JSON.readTree(json).toString();
    }

    /** 结构相等：对象不看键序。 */
    static boolean sameJson(String left, String right) {
        return JSON.readTree(left).equals(JSON.readTree(right));
    }
}
