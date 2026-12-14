package ai.neargo.shop.merchant.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 设备当前门店（09-API设计 §4）：一台设备（{@code X-Device-Id}）一行，记它现在绑在哪家店。
 *
 * <p>pocket 在 App 内切店时由服务端改绑，返回新店上下文给 App 换 {@code X-Store-No / X-Entity-No}。
 * 这里不是权限来源 —— 每个请求的门店授权仍由 {@code X-Store-No} 现场解析；这一行只记「这台机器在哪家店」。
 */
@Getter
@Setter
@TableName("mch_device_binding")
public class MchDeviceBinding extends BaseEntity {

    public static final String BOUND = "BOUND";
    public static final String UNBOUND = "UNBOUND";

    private String deviceId;
    /** 最近一次改绑的登录人，带前缀（USR: / MCH:） */
    private String actorNo;
    private String entityNo;
    private String storeNo;
    private String status;
    /** 最近一次改绑的 Idempotency-Key；同键换门店拒绝 */
    private String requestKey;
    private LocalDateTime boundAt;
    /** 设备密钥的 SHA-256（十六进制，V753 / 生产脚本 35）；门店代码登录时核对。空 = 没有密钥，这台设备不能用门店代码登录。原文不落库 */
    private String deviceSecretHash;
    private LocalDateTime secretIssuedAt;
    /** 签发人，带前缀（MCH: / USR:） */
    private String secretIssuedBy;
}
