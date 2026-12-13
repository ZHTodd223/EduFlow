package org.example.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.example.exception.DeptException;
import org.example.exception.DeletionNotAllowedException;
import org.example.mapper.DeptMapper;
import org.example.pojo.Dept;
import org.example.service.DeptService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;


@Service
@Slf4j
public class DeptServiceImpl implements DeptService {

    @Autowired
    private DeptMapper deptmapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private static final String DEPT_CACHE_KEY = "tlias:dept:list";

    // 数据库写入成功后删除缓存；删除失败只记录告警，让旧数据在 TTL 到期后自然失效
    private void clearDeptCache() {
        try {
            redisTemplate.delete(DEPT_CACHE_KEY);
        } catch (DataAccessException e) {
            log.warn("部门列表缓存删除失败", e);
        }
    }


    @Override
    public List<Dept> findAll() {

        boolean redisAvailable = true;

        // 1. 尝试读取缓存
        try {

            // 查询 Redis
            String result = redisTemplate.opsForValue().get(DEPT_CACHE_KEY);
            // 判断是否命中
            if (result != null && !result.isEmpty()) {

                List<Dept> depts = objectMapper.readValue(
                        result, new TypeReference<List<Dept>>() {}
                );

                // JSON 合法但内容为 null（例如缓存被写成 "null"）时按未命中处理，继续查库并重建缓存
                if (depts != null) {
                    log.info("部门列表缓存命中");
                    return depts;
                }
                log.warn("部门列表缓存内容为 null，按未命中处理");
            }

        } catch (JsonProcessingException e) {
            log.warn("缓存JSON解析失败", e);
        } catch (DataAccessException e) {
            redisAvailable = false;
            log.warn("Redis读取失败", e);
        }

        // 2. 查询 MySQL
        log.info("查询MySQL部门列表");
        List<Dept> depts = deptmapper.findAll();

        // 3. 尝试写入缓存
        try {
            if (redisAvailable) {
                // JSON 序列化
                String json= objectMapper.writeValueAsString(depts);
                // 写入 Redis，设置TTL
                redisTemplate.opsForValue().set(DEPT_CACHE_KEY, json,30, TimeUnit.MINUTES);
                log.info("部门列表缓存写入成功");
            }
        } catch (JsonProcessingException | DataAccessException e) {
            log.warn("部门列表缓存写入失败", e);
        }

        // 4. 返回数据库结果
        return depts;
    }

    @Override
    public void deleteById(Integer id) {
        log.info("删除部门数据，参数：{}", id);
        int empCount = deptmapper.countEmpByDeptId(id);
        if (empCount > 0) {
            log.warn("删除失败：部门ID {} 下有 {} 名员工", id, empCount);
            throw new DeletionNotAllowedException("对不起，当前部门下有员工，不能直接删除！");
        }
        deptmapper.deleteById(id);
        clearDeptCache();
        log.info("部门删除成功：{}", id);
    }

    @Override
    public void add(Dept dept) {
        //1.必填校验：name 是表中唯一的非空字段，缺失或超长原本会变成 SQL 报错
        String name = dept.getName() == null ? null : dept.getName().trim();
        if (name == null || name.isEmpty() || name.length() > 100) {
            throw new DeptException("部门名称去除首尾空格后长度必须为1到100");
        }
        dept.setName(name);
        //2.给 create_time 和 update_time 赋值
        dept.setCreateTime(LocalDateTime.now());
        dept.setUpdateTime(LocalDateTime.now());
        //3.调用mapper填入数据库
        deptmapper.insert(dept);
        clearDeptCache();

    }

    @Override
    public Dept getById(Integer id) {
        return  deptmapper.getById(id);
    }

    @Override
    public void update(Dept dept) {
        dept.setUpdateTime(LocalDateTime.now());
        deptmapper.update(dept);
        clearDeptCache();
    }
}

