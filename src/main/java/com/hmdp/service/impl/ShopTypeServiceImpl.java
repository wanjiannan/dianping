package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import io.netty.util.internal.StringUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IShopTypeService typeService;
    /**
     * 基于redis的商铺查询
     * @return
     */
    public List<ShopType> getTypeList() {
        String key = "cache:shoptype";

        String jsonString = stringRedisTemplate.opsForValue().get(key);

        //查询redis是否有数据
        if (StrUtil.isNotBlank(jsonString)){
            log.info("商户列表有数据，直接redis返回");
            //返回数据
            return JSONUtil.toList(jsonString,ShopType.class);//转换成列表的形式
        }

        //没有数据查询数据库
        List<ShopType> typeList = typeService.query().orderByAsc("sort").list();

        //数据库没有返回错误
        if (typeList==null|| typeList.isEmpty()){
            return new ArrayList<>();
        }

        //将查询到的写入redis
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(typeList));

        log.info("商户列表redis没有数据，直接mysql查询返回");
        //返回
        return typeList;
    }
}
