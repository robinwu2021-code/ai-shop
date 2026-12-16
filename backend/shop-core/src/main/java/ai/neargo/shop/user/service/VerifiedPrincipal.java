package ai.neargo.shop.user.service;

/**
 * 已验明的登录凭证，登录票据带着它走完「选身份」这一步。
 *
 * <p>会员端与商家端共用这个值，所以不放在会员的 {@link AuthService} 里：
 * 商家端不得依赖会员登录服务（{@code MerchantLoginIsolationTest}）。
 *
 * @param userNo 会员端是会员号；商家端是商家登录人号（{@code mch_login.login_no}）
 */
public record VerifiedPrincipal(String type, String value, String userNo) {
}
