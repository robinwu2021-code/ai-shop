package ai.neargo.shop.member.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 会员码与顾客引用票据：落平台基础库一次性票据表 {@code auth_ticket}（TDD-会员营销库收敛 P6-I），只存哈希。
 * 用途 {@code MEMBER_CODE} 会员码、{@code CUST_REF} 顾客引用；登录与切换的票据由 LoginTicketServiceImpl 另管。
 */
@Getter
@Setter
@TableName("auth_ticket")
public class MbrIdentityTicket extends BaseEntity {
    private String ticketHash;
    private String purpose;
    private String userNo;
    private String customerNo;
    private String entityNo;
    private String storeNo;
    private String actorNo;
    private String actorRealm;
    private String actorKind;
    private String sourceTicketHash;
    private LocalDateTime issuedAt;
    private LocalDateTime expiresAt;
}
