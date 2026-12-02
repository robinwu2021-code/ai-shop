package ai.neargo.shop.product.policy;

import java.util.List;

/** 商品修订 {@code prd_goods_revision.status} 与录入方式的取值（生成实体不带常量，集中在这里）。 */
public final class RevisionStates {

    /** 旧链路「保存即一版」的待审版本 */
    public static final String DRAFT = "DRAFT";
    /** 草稿：编辑中 */
    public static final String EDITING = "EDITING";
    /** 草稿：已提交待审 */
    public static final String SUBMITTED = "SUBMITTED";
    public static final String DISCARDED = "DISCARDED";
    /** 仍算「草稿」的两个状态 */
    public static final List<String> DRAFT_STATES = List.of(EDITING, SUBMITTED);
    public static final String ONLINE = "ONLINE";
    public static final String SUPERSEDED = "SUPERSEDED";
    public static final String REJECTED = "REJECTED";

    /** 录入方式（{@code entry_source}）：手填 */
    public static final String SRC_MANUAL = "MANUAL";
    /** 快速录入（粘贴文字） */
    public static final String SRC_QUICK_TEXT = "QUICK_TEXT";
    /** 压缩包导入 */
    public static final String SRC_ZIP = "ZIP";
    /** 图片识别 */
    public static final String SRC_IMAGE = "IMAGE";

    private RevisionStates() {
    }
}
