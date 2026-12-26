package ai.neargo.shop.merchant.service;

import java.util.List;

/**
 * 门店的预约排期。
 *
 * <p><b>只有开与停，没有改</b>：改容量得先回答「已经约进来的怎么办」——
 * 把 capacity 调到比 booked 还小，那几个已经约上的单立刻处于「超卖」状态，
 * 而系统里没有任何地方会报错。要支持的话得先有一套「挤出去谁、怎么通知」的规则，
 * 那是另一件事。现在的做法是：停掉旧的、开一个新的，已约的单不受影响。
 */
public interface AppointmentSlotService {

    /**
     * 开一个时段。
     *
     * @param capacity 这个时段能接几单，必须 ≥ 1 —— 0 等于开了个约不上的档，
     *                 而它在列表里看着和正常的一样
     */
    SlotVO open(String merchantNo, String storeNo, long startAt, long endAt, int capacity);

    /**
     * 停约。<b>不删行</b> —— 已经约进来的单还指着它，删掉的话取消时不知道
     * 该把名额还给谁，商家也查不到那天到底接了几单。
     */
    SlotVO close(String merchantNo, String slotNo);

    /**
     * 这个时段挂在哪家店。不是本主体的时段一律 NOT_FOUND —— 与 {@link #close} 同一个回答。
     *
     * <p>给门店级判权用：按 slotNo 操作的端点路径里没有门店号，得先反查出来再判这个人能不能动那家店。
     */
    String storeOf(String merchantNo, String slotNo);

    /**
     * 列时段。
     *
     * @param onlyBookable true = 只列**买家还约得上的**（可约且没满）。
     *                     C 端传 true，B 端传 false —— 商家要看见自己开的全部，
     *                     包括约满的和停掉的，否则他不知道为什么没人约
     */
    List<SlotVO> list(String storeNo, long fromAt, long toAt, boolean onlyBookable);

    /** 买家可约的时段。没开排期与都约满了，时段都是空的，靠 {@code scheduled} 区分 */
    BookableSlotsVO bookable(String storeNo, long fromAt, long toAt);

    /** 商家工作台要不要给「预约排期」入口：两项任一为真就给 */
    EntryVO entry(String merchantNo, String storeNo);

    /**
     * @param hasAppointmentGoods 本店有没有上门服务商品。没上架的、草稿也算
     * @param hasSlots            本店有没有开过时段。停约的、过期的也算，商家要找得回自己开过的
     */
    record EntryVO(boolean hasAppointmentGoods, boolean hasSlots) {
    }

    /**
     * @param scheduled 这家店用不用排期，与下单同一个判断。
     *                  false 时买家自己选时间；true 时必须从 {@code slots} 里挑一个
     * @param slots     还约得上的，按开始时间升序
     */
    record BookableSlotsVO(boolean scheduled, List<SlotVO> slots) {
    }

    /**
     * @param remaining 剩余名额 = capacity - booked。<b>派生值，不落库</b> ——
     *                  落库就成了第三个可能与前两列对不上的数
     */
    record SlotVO(String slotNo, String storeNo, long startAt, long endAt,
                  int capacity, int booked, int remaining, String status) {
    }
}
