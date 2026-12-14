package com.musicdreamer.user.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.result.ResultCodeEnum;
import com.musicdreamer.user.entity.User;
import com.musicdreamer.user.service.UserService;
import lombok.RequiredArgsConstructor;
import com.musicdreamer.common.util.RequestUser;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    @PostMapping("/avatar")
    @org.springframework.transaction.annotation.Transactional
    public R<?> avatar(@RequestBody Avatar body) {
        long uid = RequestUser.id();
        if (body == null || body.fileId() == null || db.queryForList("SELECT id FROM file_metadata WHERE id=? AND uploader_id=? AND biz_type='image' AND deleted=0 FOR UPDATE", Long.class, body.fileId(), uid).isEmpty())
            throw new GlobalException(400, "请选择本人上传的有效图片");
        User safe = new User(); safe.setId(uid); safe.setAvatar("/file/avatar/" + uid);
        // 使用关联表保存文件标识，公开头像不暴露任意文件读取入口。
        db.update("INSERT INTO user_avatar(user_id,file_id) VALUES(?,?) ON DUPLICATE KEY UPDATE file_id=VALUES(file_id)", uid, body.fileId());
        userService.updateById(safe);
        return R.ok(safe.getAvatar());
    }
    public record Avatar(Long fileId) {}

    /**
     * 根据id查询用户
     */
    @GetMapping("/get/{id}")
    public R<User> getUserById(@PathVariable("id") Long id){
        RequestUser.owner(id);
        User user = userService.getById(id);
        if(user == null){
            throw new GlobalException(ResultCodeEnum.USER_NOT_EXIST);
        }
        return R.ok(user);
    }

    /**
     * 获取"当前登录用户"信息
     * 网关 JwtAuthFilter 已经把 userId 塞进 X-User-Id header，
     * 这里直接读取即可（不需要再校验 token）
     */
    @GetMapping("/me")
    public R<User> me(@RequestHeader("X-User-Id") Long userId) {
        User user = userService.getById(userId);
        if (user == null) {
            throw new GlobalException(ResultCodeEnum.USER_NOT_EXIST);
        }
        return R.ok(user);
    }

    /**
     * 新增用户
     */
    @PostMapping("/save")
    public R<Void> saveUser(@RequestBody User user){
        throw new GlobalException(405,"用户管理仅提供查询，请通过注册创建普通账号");
    }

    /**
     * 修改用户
     */
    @PutMapping("/update")
    public R<Void> updateUser(@RequestBody User user){
        if (user.getId() == null) throw new GlobalException(400,"缺少用户ID");
        if(user.getId()!=RequestUser.id()) throw new GlobalException(403,"只能修改本人资料");
        User safe = new User(); safe.setId(user.getId());
        safe.setNickname(RequestUser.text(user.getNickname(),50,"昵称"));
        String email=user.getEmail()==null?"":user.getEmail().trim();
        String phone=user.getPhone()==null?"":user.getPhone().trim();
        if(email.length()>100 || (!email.isEmpty() && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))) throw new GlobalException(400,"邮箱格式不正确");
        if(!phone.isEmpty() && !phone.matches("[0-9]{6,11}")) throw new GlobalException(400,"手机号需为6–11位数字");
        safe.setEmail(email); safe.setPhone(phone);

        userService.updateById(safe);
        return R.ok();
    }

    /**
     * 删除用户
     */
    @DeleteMapping("/delete/{id}")
    public R<Void> deleteUser(@PathVariable Long id){
        throw new GlobalException(405,"用户管理不提供删除或封号操作");
    }

    /**
     * 分页查询
     */
    @GetMapping("/page")
    public R<Page<User>> pageUser(@RequestParam(value = "current", defaultValue = "1") long current,
                                  @RequestParam(value = "size", defaultValue = "10") long size,@RequestParam(defaultValue="") String q){
        RequestUser.admin();
        Page<User> page = new Page<>(Math.max(1,current),Math.min(100,Math.max(1,size)));
        Page<User> resPage = userService.page(page, new LambdaQueryWrapper<User>().and(w -> w.like(User::getUsername,q).or().like(User::getNickname,q)));

        return R.ok(resPage);
    }
}
