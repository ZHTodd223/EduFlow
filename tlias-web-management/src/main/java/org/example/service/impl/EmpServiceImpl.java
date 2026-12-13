package org.example.service.impl;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import lombok.extern.slf4j.Slf4j;
import org.example.exception.EmployeeException;
import org.example.mapper.EmpExpMapper;
import org.example.mapper.EmpLogMapper;
import org.example.mapper.EmpMapper;
import org.example.pojo.*;
import org.example.service.EmpService;
import org.example.utils.JwtUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
public class EmpServiceImpl implements EmpService {

    @Autowired
    private EmpMapper empMapper;
    @Autowired
    private EmpExpMapper empExpMapper;
    @Autowired
    private EmpLogMapper empLogMapper;
    @Autowired
    private BCryptPasswordEncoder passwordEncoder;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private static final String LOGIN_FAIL_PREFIX = "tlias:login:fail:";
    private static final int MAX_FAIL_COUNT = 5;
    private static final String FAIL_TTL_SECONDS = "600";

    private static final DefaultRedisScript<Long> LOGIN_FAIL_SCRIPT =
            new DefaultRedisScript<>();

    static {
        LOGIN_FAIL_SCRIPT.setLocation(
                new ClassPathResource("lua/login_fail.lua"));

        LOGIN_FAIL_SCRIPT.setResultType(Long.class);
    }

    // 1. 检查登录失败次数
    private void checkLoginLimit(String username) {
        Long failCount;
        try {
            // 查询 Redis
            String count = redisTemplate.opsForValue().get(LOGIN_FAIL_PREFIX + username);
            // 如果 Key 不存在，允许继续登录
            if (count == null) {
                return;
            }
            failCount = Long.valueOf(count);
        } catch (DataAccessException | NumberFormatException e) {
            log.error("检查登录失败次数异常, username={}", username, e);
            throw new EmployeeException("登录服务暂不可用，请稍后再试");
        }

        // 如果失败次数 >= MAX_FAIL_COUNT，抛出 EmployeeException
        if (failCount >= MAX_FAIL_COUNT) {
            throw new EmployeeException("登录失败次数过多，请稍后再试");
        }
    }

    // 2. 记录登录失败
    private void recordLoginFailure(String username) {
        Long count;
        try {
            // 执行 LOGIN_FAIL_SCRIPT，传入 key 和 FAIL_TTL_SECONDS
            count = redisTemplate.execute(
                    LOGIN_FAIL_SCRIPT,
                    List.of(LOGIN_FAIL_PREFIX + username),
                    FAIL_TTL_SECONDS
            );
        } catch (DataAccessException e) {
            log.error("记录登录失败次数异常, username={}", username, e);
            throw new EmployeeException("登录服务暂不可用，请稍后再试");
        }

        // 防御性判断：脚本返回值异常时拒绝登录
        if (count == null) {
            log.error("Lua 脚本返回值为 null, username={}", username);
            throw new EmployeeException("登录服务暂不可用，请稍后再试");
        }
    }

    // 3. 清除登录失败记录
    private void clearLoginFailure(String username) {
        try {
            // 删除指定的 Redis Key
            redisTemplate.delete(LOGIN_FAIL_PREFIX + username);
        } catch (DataAccessException e) {
            log.error("清除登录失败记录异常, username={}", username, e);
            throw new EmployeeException("登录服务暂不可用，请稍后再试");
        }
    }

    /**
     * 分页查询员工数据
     * @param empQueryParam 查询参数
     * @return 分页结果
     */
    @Override
    public PageResult<Emp> list(EmpQueryParam empQueryParam) {
        // 1.分页参数：EmpQueryParam 自带默认值，但查询串写成 page= 时绑定结果是 null，
        //   这里统一兜底并限制上限，避免 pageSize=0 被 PageHelper 当成"不分页"把整表查出来
        Integer page = empQueryParam.getPage() == null ? 1 : empQueryParam.getPage();
        Integer pageSize = empQueryParam.getPageSize() == null ? 10 : empQueryParam.getPageSize();
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw new EmployeeException("页码必须大于等于1，每页数量必须在1到100之间");
        }
        empQueryParam.setPage(page);
        empQueryParam.setPageSize(pageSize);
        //2.设置分页参数
        PageHelper.startPage(page, pageSize);
        //3.查询员工数据
        List<Emp> empList = empMapper.list(empQueryParam);
        //4.封装成分页结果并返回
        PageInfo<Emp> p = new PageInfo<>(empList);
        return new PageResult<Emp>(p.getTotal(),p.getList());
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public void save(Emp emp) {
        // 0. 必填校验：username 是表中唯一带 UNIQUE NOT NULL 的业务字段，
        //    缺失或超长原本会变成 SQL 报错、前端只看到"程序出错啦~"，这里提前给出可读提示
        String username = emp.getUsername() == null ? null : emp.getUsername().trim();
        if (username == null || username.isEmpty() || username.length() > 100) {
            throw new EmployeeException("用户名去除首尾空格后长度必须为1到100");
        }
        emp.setUsername(username);
        if (emp.getName() != null && emp.getName().length() > 100) {
            throw new EmployeeException("姓名不能超过100个字符");
        }

        // 1. 密码处理：必须在 insert 之前
        String rawPassword = emp.getPassword();
        if (rawPassword == null || rawPassword.isBlank()) {
            rawPassword = "123456";                 // Tlias 默认密码
        }
        emp.setPassword(passwordEncoder.encode(rawPassword));

        // 2. 时间字段
        emp.setCreateTime(LocalDateTime.now());
        emp.setUpdateTime(LocalDateTime.now());

        // 3. 保存员工基本信息
        empMapper.insert(emp);

        // 4. 保存工作经历（注意判空）
        List<EmpExpr> empExprs = emp.getExprList();
        if (empExprs != null && !empExprs.isEmpty()) {
            for (EmpExpr empExpr : empExprs) {
                empExpr.setEmpId(emp.getId());
            }
            empExpMapper.insertBatch(empExprs);
        }

        // 5. 记录日志：业务成功后，不放 finally
        EmpLog empLog = new EmpLog(null, LocalDateTime.now(), "新增员工：" + emp);
        empLogMapper.insert(empLog);
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public void delete(List<Integer> ids) {
        //1.删除员工基本信息
        empMapper.deleteByIds(ids);
        //2.删除员工工作经历
        empExpMapper.deleteByEmpIds(ids);
    }

    @Override
    public Emp getInfo(Integer id) {
        //1.查询员工基本信息
        return empMapper.getById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public void update(Emp emp) {
        //0.校验：username 是唯一带 UNIQUE NOT NULL 的业务字段，传了就必须是 1~100 字符，
        //  与 save() 保持一致；传 null 表示本次不修改用户名
        if (emp.getUsername() != null) {
            String username = emp.getUsername().trim();
            if (username.isEmpty() || username.length() > 100) {
                throw new EmployeeException("用户名去除首尾空格后长度必须为1到100");
            }
            emp.setUsername(username);
        }

        //1.根据员工ID修改员工基本信息
        emp.setUpdateTime(LocalDateTime.now());
        if (empMapper.updateById(emp) == 0 && empMapper.getById(emp.getId()) == null) {
            // 用业务异常而不是 IllegalStateException：
            // IllegalStateException 会被兜底处理器捕获，前端只能看到"程序出错啦~"，看不到真实原因
            throw new EmployeeException("员工不存在");
        }

        //2.根据员工ID删除员工工作经历
        //2.1.先根据员工ID删除原有的的工作经历
        empExpMapper.deleteByEmpIds(Arrays.asList(emp.getId()));

        //2.2.再保存新的工作经历
        //  exprList 可能为 null：前端只修改基本信息时不会传工作经历，参考 save() 的判空方式
        List<EmpExpr> empExprs = emp.getExprList();
        if (empExprs != null && !empExprs.isEmpty()) {
            //遍历，为工作经历设置员工ID
            for (EmpExpr empExpr : empExprs) {
                empExpr.setEmpId(emp.getId());
            }
            empExpMapper.insertBatch(empExprs);
        }
    }

    @Override
    public List<Emp> listAll() {
        return empMapper.listAll();

    }



    @Override
    public LoginInfo login(Emp emp) {

        // 1. 校验 username 和 password 是否为空
        if (emp == null
                || emp.getUsername() == null
                || emp.getUsername().isBlank()
                || emp.getPassword() == null
                || emp.getPassword().isEmpty()) {
            throw new EmployeeException("用户名或密码为空");
        }

        Emp e = empMapper.selectByUsername(emp);

        String key;

        if (e == null) {
            // 账号不存在时没有员工 ID 可用，统一按“去首尾空格 + 小写”归并，
            // 避免大小写、尾部空格被当成多个不同的计数 Key，把失败次数拆散
            key = "unknown:" + emp.getUsername().trim().toLowerCase(Locale.ROOT);
        } else {
            key = "emp:" + e.getId();
        }

        checkLoginLimit(key);

        // 5. 判断员工是否存在
        if (e == null) {
            // 记录登录失败次数
            recordLoginFailure(key);
            throw new EmployeeException("用户名或密码错误");
        }

        // 6. BCrypt 校验密码
        if (!passwordEncoder.matches(
                emp.getPassword(), e.getPassword())) {

            // 记录登录失败次数
            recordLoginFailure(key);
            throw new EmployeeException("用户名或密码错误");
        }

        // 7. 登录成功，清除失败次数
        clearLoginFailure(key);

        // 8. 保留原有日志、JWT生成及LoginInfo返回逻辑
        log.info("登录成功，员工ID：{}，用户名：{}", e.getId(), e.getUsername());
        Map<String, Object> claims = new HashMap<>();
        claims.put("id", e.getId());
        claims.put("username", e.getUsername());
        String jwt = JwtUtils.generateToken(claims);
        return new LoginInfo(e.getId(), e.getUsername(), e.getName(), jwt);

    }
}
