package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.CategoryVO;
import java.util.List;

/** 平台类目树：B 端选类目（{@code GET /biz/category/tree}）与 C 端分类页（{@code GET /mp/category/tree}）读同一份数据。 */
public interface CategoryTreeService {

    /** 启用中的类目按层级建树；同级按 sort 升序；叶子节点 children 为空列表。 */
    List<CategoryVO> tree();
}
