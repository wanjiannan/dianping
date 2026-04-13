package com.hmdp;

import com.hmdp.entity.Shop;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisIdWorker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@SpringBootTest
class HmDianPingApplicationTests {

    @Autowired
    private CacheClient cacheClient;
    @Autowired
    private ShopServiceImpl shopService;

    @Autowired
    private RedisIdWorker redisIdWorker;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private ExecutorService es= Executors.newFixedThreadPool(500);

    @Test
    void testSaveShop() {
        Shop shop = shopService.getById(1L);

        cacheClient.setWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY+1L,shop,10L, TimeUnit.SECONDS);
    }

    @Test
    void testWorker() throws InterruptedException {
        // ↓ 主线程执行
        CountDownLatch latch = new CountDownLatch(300);

        // ↓ 主线程定义任务
        Runnable task = () -> {
            // ↓ 工作线程执行（并发）
            for (int i = 0; i < 100; i++) {
                long id = redisIdWorker.nextId("order");
                System.out.println("id=" + id);
            }
            // ↓ 工作线程执行
            latch.countDown();
        };

        // ↓ 主线程记录开始时间
        long begin = System.currentTimeMillis();

        // ↓ 主线程提交300个任务
        for (int i = 0; i < 300; i++) {
            es.submit(task);  // 提交到线程池，由工作线程执行
        }

        // ↓ 主线程在此阻塞，等待所有工作线程完成
        latch.await();  // 主线程WAITING状态

        // ↓ 主线程恢复执行
        long end = System.currentTimeMillis();
        System.out.println("time=" + (end - begin));
    }

    //Lambda表达式访问的外部变量必须是final或effectively final（事实上不可变）
    @Test
    void testThread(){
        ExecutorService ex1 = Executors.newFixedThreadPool(22);
        int count = 0;
        for (int i = 0; i < 10; i++) {
            ex1.submit(()->{
                System.out.println("任务执行中：count={}");
            });
        }

        // 关闭线程池
        ex1.shutdown();
    }
    @Test
    void loadShopData(){
        //1、查询店铺信息
        List<Shop> list = shopService.list();
        //2.把店铺分组，按照typeId分组，typeId一致的放到一个集合
        Map<Long, List<Shop>> map = list.stream().collect(Collectors.groupingBy(Shop::getTypeId));
        //3.分批写入Redis
        for (Map.Entry<Long, List<Shop>> entry : map.entrySet()) {
            //3.1获取类型id
            Long typeId = entry.getKey();
            String key="shop:geo:"+typeId;
            //3.2获取同类型的店铺的集合
            List<Shop> value = entry.getValue();
            ArrayList<RedisGeoCommands.GeoLocation<String>> locations = new ArrayList<>(value.size());
            //3.3写入redis GEOADD key 经度 纬度 member
            for (Shop shop:value){
                locations.add(new RedisGeoCommands.GeoLocation<>(shop.getId()
                        .toString(),new Point(shop.getX(), shop.getY())));
            }
            stringRedisTemplate.opsForGeo().add(key,locations);
        }
    }

    @Test
    void testHyperLogLog(){
        String[] values=new String[1000];
        int j=0;
        for (int i=0;i<1000000;i++){
            j=i % 1000;
            values[j]= "user_"+i;
            if (j==999){
                //发送到redis
                stringRedisTemplate.opsForHyperLogLog().add("hl2",values);
            }
        }
        //统计数量
        Long count = stringRedisTemplate.opsForHyperLogLog().size("hl2");
        System.out.println("count="+count);
    }
}
