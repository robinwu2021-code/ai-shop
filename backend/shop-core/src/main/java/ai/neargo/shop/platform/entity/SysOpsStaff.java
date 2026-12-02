package ai.neargo.shop.platform.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 运营员工。与 C 端用户是**两套体系**（realm=OPERATOR vs CONSUMER）。
 *
 * <p>同一个人可能既是运营也是消费者，但两个身份的权限、会话、审计完全独立 ——
 * 合成一张表的话，「给自己加个管理员角色」会退化成一次普通的用户更新。
 */
@Getter
@Setter
@TableName("ops_staff")
public class SysOpsStaff extends BaseEntity {

    private String staffNo;
    private String username;

    /** 生产存 bcrypt；一期是占位哈希，接 auth-core 时替换。 */
    private String password;

    private String realName;

    // 角色只在 sys_role_member（OpsStaffRoles）；ops_staff.roles 列停读停写，保留一版后删（TDD-B端角色授权单一真源 AC6）

    private String status;

    /**
     * 首登必须改密。
     *
     * <p>建号时后端生成随机初始密码、<b>只在创建响应里返回一次</b> ——
     * 那个密码经过了建号人的屏幕与剪贴板，可能还有一条聊天记录，
     * 它只是「拿到账号」的凭据，不是长期口令。
     */
    private Boolean mustChangePassword;

    /**
     * 免二次验证（白名单）。第二因子整体开着时，勾了的账号只凭密码登录、不发邮件验证码。
     * 由有员工管理权限的人在员工账号页逐个勾选，不能给自己勾；变更与每次免验证登录都进审计。
     */
    private Boolean secondFactorExempt;

    /**
     * 数据域：<b>空 = 不限定（全量）</b>，不是「还没配」。
     *
     * <p>⚠️ <b>当前只存不用</b> —— 各域的查询还没有按它裁剪。
     * 配了以为限定住了而实际没有，比不配更危险，所以 UI 上标明了尚未生效。
     * 真正的裁剪是单独一批（要动几十处查询，漏一处就是越权）。
     */
    private String merchantNo;

    private String communityNo;

    private String pickupNo;

    /** 最近登录时刻（毫秒）。停用一个长期没登录的账号之前要知道这个。 */
    private Long lastLoginAt;
}
