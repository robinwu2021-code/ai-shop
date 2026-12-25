package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * 一家店可约的项目，不用登录（TDD-美业顾客可约项目清单）。
 *
 * @param store    与 {@code store/get} 相同；分组在 {@code store.catalog.groups}
 * @param services 已排好序，按 {@code groupKey} 归组；一个都没有时是空表
 */
public record PublicServiceListVO(PublicStoreVO store, List<PublicServiceBriefVO> services) {
    public PublicServiceListVO { services = List.copyOf(services); }
}
