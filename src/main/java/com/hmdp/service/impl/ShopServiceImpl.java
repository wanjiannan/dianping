package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.ReactiveSetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private CacheClient cacheClient;
    /**
     * 实现商户缓存查询
     * @param id
     * @return
     */
    public Result queryById(Long id) {

        //解决缓存穿透
//        Shop shop = cacheClient
//                .queryWithPassThrough(
//                        RedisConstants.CACHE_SHOP_KEY,id,Shop.class,this::getById,RedisConstants.CACHE_SHOP_TTL,TimeUnit.MINUTES);

        //互斥锁解决缓存击穿
        //Shop shop = queryWithMutex(id);

        //逻辑过期解决缓存击穿
        Shop shop = cacheClient.queryWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY,id,Shop.class,this::getById,20L,TimeUnit.SECONDS);
        if (shop == null) {
            return Result.fail("店铺不存在！");
        }
        //7.存在，返回
        return  Result.ok(shop);
    }

    //线程池
    private static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);

//    public Shop queryWithLogicalExpire(Long id) {//解决缓存穿透
//
//        String key= RedisConstants.CACHE_SHOP_KEY + id;
//        //1.从redis查询商铺缓存（此处用hash更好，但演示一下string怎么用）
//        String shopJson = stringRedisTemplate.opsForValue().get(key);
//
//        //2.判断是否存在
//        if(StrUtil.isBlank(shopJson)){
//            //3.存在，直接返回
//            //将JSON字符串 shopJson反序列化为Java对象（Shop类的实例）。
//            return null;
//        }
//        //B.1命中需要把json反序列化为对象
//        RedisData redisData = JSONUtil.toBean(shopJson, RedisData.class);
//        //把data数据还原成对应的类型
//        JSONObject data = (JSONObject) redisData.getData();
//        Shop shop = JSONUtil.toBean(data, Shop.class);
//        LocalDateTime expireTime = redisData.getExpireTime();
//        //B.2判断是否过期
//        if(expireTime.isAfter(LocalDateTime.now())){
//            //B.3未过期，直接返回店铺信息
//            return shop;
//        }
//
//        //B.4已过期，需要缓存重建
//        //C.缓存重建
//
//        //C.1获取互斥锁
//        String lockKey=RedisConstants.LOCK_SHOP_KEY+id;
//        boolean isLock = tryLock(lockKey);
//
//        //C.2判断是否获取锁成功
//        if (isLock){
//            //C.3成功，开启独立线程，实现缓存重建
//            CACHE_REBUILD_EXECUTOR.submit(()->{
//                try {
//                    //重建缓存
//                    this.saveShop2Redis(id,20L);
//                } catch (Exception e) {
//                    throw new RuntimeException(e);
//                } finally {
//                    //释放锁
//                    unLock(lockKey);
//                }
//            });
//        }
//
//        //6.4返回过期信息
//        return  shop;
//    }


    public Shop queryWithMutex(Long id) {//解决缓存击穿

        String key= RedisConstants.CACHE_SHOP_KEY + id;
        //1.从redis查询商铺缓存（此处用hash更好，但演示一下string怎么用）
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        //2.判断是否存在
        if(StrUtil.isNotBlank(shopJson)){
            //3.存在，直接返回
            //将JSON字符串 shopJson反序列化为Java对象（Shop类的实例）。
            return JSONUtil.toBean(shopJson, Shop.class);
        }

        //判断命中的是不是空值
        if(shopJson!=null){
            //是空字符串说明数据库没该数据，返回错误信息
            return null;
        }
        //即没存在数据库,中也没存在redis中

        //A实现缓存创建
        //A.1获取互斥锁
        String lockKey="lock:shop:"+id;
        Shop shop=null;

        try {
            //上锁并返回结果
            boolean islock = tryLock(lockKey);
            //A.2判断是否获取成功
            if(!islock){
                //A.3如果失败，休眠并重试
                Thread.sleep(50);
                return queryWithMutex(id);
            }

            //4.不存在,根据id查询数据库
            shop = getById(id);
            //模拟重建的延时
            //Thread.sleep(200);
            //5.不存在
            if (shop==null){
                //将空值写入redis
                stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
                return null;
            }
            //6.存在，写入redis
            stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(shop),RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);//将Java对象 shop序列化为JSON字符串。并存入redis

        }catch (InterruptedException e){
            throw new RuntimeException(e);
        }finally {
            //A.4释放互斥锁
            unLock(lockKey);
        }

        //7.存在，返回
        return  shop;
    }

    /*public Shop queryWithPassThrough(Long id) {//解决缓存穿透

        String key= RedisConstants.CACHE_SHOP_KEY + id;
        //1.从redis查询商铺缓存（此处用hash更好，但演示一下string怎么用）
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        //2.判断是否存在
        if(StrUtil.isNotBlank(shopJson)){
            //3.存在，直接返回
             //将JSON字符串 shopJson反序列化为Java对象（Shop类的实例）。
            return JSONUtil.toBean(shopJson, Shop.class);
        }

        //判断命中的是不是空值
        if("".equals(shopJson)){
            //是空字符串说明数据库没该数据，返回错误信息
            return null;
        }
        //4.不存在,根据id查询数据库
        Shop shop = getById(id);

        //5.不存在，返回错误
        if (shop==null){
            //将空值写入redis,防止一直访问后端 **关键之处**
            stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
            return null;
        }
        //6.存在，写入redis
        stringRedisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(shop),RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);//将Java对象 shop序列化为JSON字符串。并存入redis
        //7.存在，返回
        return  shop;
    }
    */

    /**
     * 互斥锁
     * @param key
     * @return
     */
    private boolean tryLock(String key){//上锁并返回结果
        Boolean flag=stringRedisTemplate.opsForValue().setIfAbsent(key,"1",10,TimeUnit.SECONDS);

        return BooleanUtil.isTrue(flag);
    }

    private void unLock(String key){//解除结果
        stringRedisTemplate.delete(key);
    }

//    public  void saveShop2Redis(Long id,Long expireSeconds) throws InterruptedException {
//        //1.查询店铺数据
//        Shop shop=getById(id);
//        Thread.sleep(200);
//        //2.封装逻辑过期时间
//        RedisData redisData = new RedisData();
//        redisData.setData(shop);
//        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
//        //3.写入redis
//        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,JSONUtil.toJsonStr(redisData));
//
//    }

    /**
     * 更新商铺
     * @param shop
     * @return
     */
    @Transactional
    public Result update(Shop shop) {
        Long id=shop.getId();
        if(id==null){
            return Result.fail("商铺id不能为空！");
        }
        //更新数据库
        updateById(shop);
        //删除缓存
        stringRedisTemplate.delete(RedisConstants.CACHE_SHOP_KEY+id);

        return Result.ok();
    }


}
