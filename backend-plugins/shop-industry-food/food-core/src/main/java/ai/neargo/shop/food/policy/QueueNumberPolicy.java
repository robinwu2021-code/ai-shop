package ai.neargo.shop.food.policy;

/**
 * 排队短号：一个字母加至少两位流水，如 {@code A01}、{@code B12}、{@code A100}（TDD-餐饮排队短号与再叫一次 §2）。
 * 字母按人数，只为好认；流水按门店、营业日、字母各自从 1 开始。
 */
public final class QueueNumberPolicy {
    private QueueNumberPolicy() { }

    public static String prefix(int partySize) {
        if (partySize < 1) throw new IllegalArgumentException("party size");
        if (partySize <= 2) return "A";
        if (partySize <= 4) return "B";
        return partySize <= 8 ? "C" : "D";
    }

    /** @param last 同店同营业日同字母最后发出的号；今天还没有就是 null */
    public static String next(String prefix, String last) {
        int sequence = last == null ? 0 : Integer.parseInt(last.substring(prefix.length()));
        return prefix + String.format("%02d", Math.addExact(sequence, 1));
    }
}
