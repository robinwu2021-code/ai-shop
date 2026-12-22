package ai.neargo.shop.spi.marketing;

/** user → storedvalue：两份人档并成一份时，余额跟着走。 */
public interface StoredValueAccountPort {

    /** 把 {@code fromPersonNo} 名下的储值余额并到 {@code toPersonNo}，返回并了几个账户；可以重复调用 */
    int mergePerson(String fromPersonNo, String toPersonNo);
}
