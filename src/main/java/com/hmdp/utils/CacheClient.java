package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.Shop;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static com.hmdp.utils.RedisConstants.LOCK_SHOP_KEY;

@Component
@Slf4j
public class CacheClient {
    private final StringRedisTemplate stringRedisTemplate;

    public CacheClient(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void set(String key, Object value, Long time, TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }

    public void setWithLogicalExpire(String key, Object value, Long time, TimeUnit unit){
        //设置逻辑过期
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));

        //写入Redis
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    public <R,ID>R queryWithPassThrough(
            String keyPrefix, ID id, Class<R> type, Function<ID,R> dbFallback,Long time, TimeUnit unit) {//解决缓存穿透

        String key= keyPrefix + id;
        //1.从redis查询商铺缓存（此处用hash更好，但演示一下string怎么用）
        String json = stringRedisTemplate.opsForValue().get(key);

        //2.判断是否存在
        if(StrUtil.isNotBlank(json)){
            //3.存在，直接返回
            //将JSON字符串 shopJson反序列化为Java对象（Shop类的实例）。
            return JSONUtil.toBean(json, type);
        }

        //判断命中的是不是空值
        if("".equals(json)){
            //是空字符串说明数据库没该数据，返回错误信息
            return null;
        }
        //4.不存在,根据id查询数据库
        R r = dbFallback.apply(id);

        //5.不存在，返回错误
        if (r==null){
            //将空值写入redis,防止一直访问后端 **关键之处**
            stringRedisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
            return null;
        }
        //6.存在，写入redis
        this.set(key,r,time,unit);
        //7.存在，返回
        return  r;
    }

    //线程池
    private static final ExecutorService CACHE_REBUILD_EXECUTOR= Executors.newFixedThreadPool(10);


    private boolean tryLock(String key){//上锁并返回结果
        Boolean flag=stringRedisTemplate.opsForValue().setIfAbsent(key,"1",10,TimeUnit.SECONDS);

        return BooleanUtil.isTrue(flag);
    }

    private void unLock(String key){//解除结果
        stringRedisTemplate.delete(key);
    }

    public <R,ID>R  queryWithLogicalExpire(//使用逻辑过期的方式要提前加载，不然没有就是一直没有。
            String keyPrefix,ID id,Class<R> type,Function<ID,R> dbFallback,Long time, TimeUnit unit) {//解决缓存穿透

        String  key= keyPrefix + id;
        //1.从redis查询商铺缓存（此处用hash更好，但演示一下string怎么用）
        String json = stringRedisTemplate.opsForValue().get(key);

        //2.判断是否存在
        if(StrUtil.isBlank(json)){
            //3.存在，直接返回
            //将JSON字符串 shopJson反序列化为Java对象（Shop类的实例）。
            return null;
        }
        //B.1命中需要把json反序列化为对象
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        //把data数据还原成对应的类型
        R r = JSONUtil.toBean((JSONObject) redisData.getData(),type);
        LocalDateTime expireTime = redisData.getExpireTime();
        //B.2判断是否过期
        if(expireTime.isAfter(LocalDateTime.now())){
            //B.3未过期，直接返回店铺信息
            return r;
        }

        //B.4已过期，需要缓存重建
        //C.缓存重建

        //C.1获取互斥锁
        String lockKey=LOCK_SHOP_KEY+id;
        boolean isLock = tryLock(lockKey);

        //C.2判断是否获取锁成功
        if (isLock){
            //C.3成功，开启独立线程，实现缓存重建
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                    //重建缓存
                    //查数据库
                    R r1=dbFallback.apply(id);

                    //写入缓存
                    this.setWithLogicalExpire(key,r1,time,unit);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    //释放锁
                    unLock(lockKey);
                }
            });
        }

        //6.4返回过期信息
        return  r;
    }
}