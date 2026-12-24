package ai.neargo.shop.member.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/** 谁被打了哪个标签。<b>只存 {@code tagNo}</b>，文本在字典里。 */
@Getter
@Setter
@TableName("mbr_member_tag")
public class MbrMemberTag extends BaseEntity {

    /** 按沉睡天数自动打上的，{@link #taggedBy} 记它；人回来了只去掉这些，商家手工打的不动 */
    public static final String BY_SYSTEM = "SYSTEM";

    private String entityNo;
    private String memberNo;
    private String tagNo;
    private String tagType;

    /** 谁打的：经办人号，自动打的是 {@link #BY_SYSTEM} */
    private String taggedBy;

    private LocalDateTime taggedAt;
}
