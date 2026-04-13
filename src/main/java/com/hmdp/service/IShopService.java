package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IShopService extends IService<Shop> {

    /**
     * 实现商户缓存查询
     * @param id
     * @return
     */
    Result queryById(Long id);

    /**
     * 更新商铺
     * @param shop
     * @return
     */
    Result update(Shop shop);

    Result queryByTypeId(Integer typeId, Integer current, Double x, Double y);
}
