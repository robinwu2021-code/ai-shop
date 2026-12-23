package ai.neargo.shop.spi.member;

/** user → member。付清与退款不走这里，会员域自己收订单事件（{@code OrderEvents}）。 */
public interface MemberEventPort {

    /**
     * user → member：这份人档刚绑上账号。
     *
     * <p>会员域据此把它名下所有线索会员转正 —— <b>一次绑定，几家商家的会员同时生效</b>。
     *
     * <p>为什么由 user 域主动喊而不是会员域去轮询：转正必须在他登录那一刻就完成，
     * 否则他进店看到的还是「未加入」，而商家那边明明早就录过他。
     *
     * @return 转正了几条。调用方只用于日志，不据此决定成败
     */
    int onPersonBound(String personNo);
}
