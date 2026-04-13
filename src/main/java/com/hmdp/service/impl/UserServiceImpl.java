package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpSession;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public Result sendCode(String phone, HttpSession session) {
        //1.校验手机号
        if (RegexUtils.isPhoneInvalid(phone)) {
            //2.不符合，直接返回错误信息
            return Result.fail("手机格式错误！");
        }
        //生成6位为随机数
        String code = RandomUtil.randomNumbers(6);

        //3.符合，生成验证码
        stringRedisTemplate.opsForValue().set(RedisConstants.LOGIN_CODE_KEY + phone, code, RedisConstants.LOGIN_CODE_TTL, TimeUnit.MINUTES);

        //4.保存验证码到redis
        log.debug("发送短信验证码成功：{}", code);

        //返回ok
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //两个不同的请求接口，每一次都得校验
        //1用户提交手机号
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            //校验手机号不符合则返回错误
            return Result.fail("手机号码格式错误！");
        }
        //2从redis中获取验证码并校验
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        String code = loginForm.getCode();
        if (cacheCode == null || !cacheCode.equals(code)) {
            //3不一致，报错
            return Result.fail("验证码错误");
        }

        //4一致，根据手机号查询用户 select * from user where phone=?
        User user = query().eq("phone", phone).one();


        if (user == null) {
            //5不存在，创建用户并保存
            user = createUserWithPhone(phone);
        }

        //6保存用户信息到redis中
        //6.1生成token作为登录令牌
        String token = UUID.randomUUID().toString(true);

        //6.2将User对象转为HashMap存储
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);

        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO,new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName,fieldValue)->fieldValue.toString()));//将long类型的value转成String

        //6.3存储
        String tokenKey = RedisConstants.LOGIN_USER_KEY + token;

        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        stringRedisTemplate.expire(tokenKey, RedisConstants.LOGIN_USER_TTL, TimeUnit.MINUTES);

        return Result.ok(token);
    }

    @Override
    public Result sign() {
        //1、获取当前登录的用户
        Long userId = UserHolder.getUser().getId();

        //2、获取当前的日期
        LocalDateTime now = LocalDateTime.now();

        //3、拼接key
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = RedisConstants.USER_SIGN_KEY+userId+keySuffix;

        //4、获取今天是本月的第几天
        int dayOfMonth = now.getDayOfMonth();

        //5、写入redis SETBIT key offset 1
        stringRedisTemplate.opsForValue().setBit(key,dayOfMonth-1,true);
        return Result.ok();
    }

    @Override
    public Result signCount() {
        //1、获取当前登录的用户
        Long userId = UserHolder.getUser().getId();

        //2、获取当前的日期
        LocalDateTime now = LocalDateTime.now();

        //3、拼接key
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = RedisConstants.USER_SIGN_KEY+userId+keySuffix;

        //4、获取今天是本月的第几天
        int dayOfMonth = now.getDayOfMonth();

        //5.获取本月截至的所有签到记录，返回的是一个十进制的数组
        List<Long> result = stringRedisTemplate.opsForValue().bitField(key,
                BitFieldSubCommands.create()
                        .get(BitFieldSubCommands.BitFieldType.unsigned(dayOfMonth)).valueAt(0));
        if (result==null||result.isEmpty()){
            //没有任何签到结果
            return Result.ok();
        }
        Long num=result.get(0);
        if (num==null||num==0){
            return Result.ok(0);
        }
        int count=0;
        //6.循环遍历(求包括今天在内的连续签到时间）
        while (true){
            //7.让这个数字与1做与运算，得到最后一个bit位
            //8.判断这个bit位是否为0
            if ((num & 1)==0){
                //如果为0，说明未签到，结束
                break;
            }else {
                //如果不为0，说明已签到 计数器+1
                count++;
            }
            //把数字右移一位，抛弃最后一个bit位，继续下一个bit位
            num>>>=1;
        }

        return Result.ok(count);
    }

    private User createUserWithPhone(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));

        //保存用户
        save(user);
        return user;
    }
}
