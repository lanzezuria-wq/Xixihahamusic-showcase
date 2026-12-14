package com.musicdreamer.singer.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import com.musicdreamer.common.vo.FileVO;
import com.musicdreamer.singer.client.FileClient;
import com.musicdreamer.singer.entity.Singer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 歌手入驻（M3）与歌手主页。
 *
 * <p>状态机只有三态：0 待审核、1 已通过、2 已驳回。所有会改状态的写操作都带
 * {@code revision} 做乐观锁，避免管理员在旧页面上点通过、把歌手刚改过的资料一起放过去。</p>
 *
 * <p>数据访问统一走 {@link JdbcTemplate}，与歌曲/歌单/评论服务保持一致；MyBatis-Plus
 * 只保留实体注解用于请求体绑定，不再维护第二套 Service/Mapper 实现。</p>
 */
@RestController @RequestMapping("/singer") @RequiredArgsConstructor
public class SingerController {
    private final JdbcTemplate db;
    private final FileClient files;

    /** 申请人本人和管理端能看到全部字段（含审核状态、驳回原因）。 */
    private static final String FIELDS="id,user_id AS userId,singer_name AS singerName,singer_avatar AS singerAvatar,introduction,status,revision,review_reason AS reviewReason,create_time AS createTime";
    /** 公开主页只暴露展示所需字段，另外实时算作品数与总播放量。 */
    private static final String PUBLIC_FIELDS="a.id,a.singer_name AS singerName,IF(a.singer_avatar LIKE '/file/preview/%',CONCAT('/file/singer/',a.id,'/avatar'),NULL) AS singerAvatar,a.introduction,a.create_time AS createTime,"
            +"(SELECT COUNT(*) FROM song s WHERE s.singer_id=a.id AND s.deleted=0 AND s.status=1) AS songCount,"
            +"(SELECT COALESCE(SUM(s.play_count),0) FROM song s WHERE s.singer_id=a.id AND s.deleted=0 AND s.status=1) AS playCount";
    /** 只有审核通过的歌手才对听众可见。 */
    private static final String PUBLIC_WHERE=" FROM singer a WHERE a.deleted=0 AND a.status=1";

    @GetMapping("/me") public R<?> me() {
        var rows=db.queryForList("SELECT "+FIELDS+" FROM singer WHERE user_id=? AND deleted=0",RequestUser.id());
        return R.ok(rows.isEmpty()?null:rows.get(0));
    }

    /**
     * 提交入驻申请；被驳回（2）后再次调用即为「修改后重新提交」，revision 自增，
     * 管理员手上的旧页面就会因为版本不一致而被拒绝，必须刷新。
     */
    @PostMapping("/save") @Transactional public R<?> apply(@RequestBody Singer body) {
        long uid=RequestUser.id();
        if(body.getUserId()!=null && body.getUserId()!=uid) throw new GlobalException(403,"不能代替其他用户申请");
        String name=RequestUser.text(body.getSingerName(),50,"艺名");
        String intro=RequestUser.text(body.getIntroduction(),1000,"创作介绍");
        var old=db.queryForList("SELECT id,status FROM singer WHERE user_id=? AND deleted=0 FOR UPDATE",uid);
        if(old.isEmpty()) db.update("INSERT INTO singer(user_id,singer_name,introduction,status) VALUES(?,?,?,0)",uid,name,intro);
        else {
            if(((Number)old.get(0).get("status")).intValue()!=2) throw new GlobalException(409,"申请已提交或已通过，无需重复申请");
            db.update("UPDATE singer SET singer_name=?,introduction=?,status=0,revision=revision+1,review_reason='' WHERE user_id=? AND deleted=0",name,intro,uid);
        }
        return me();
    }

    /** 管理员审核入驻申请：1 通过、2 驳回，驳回必须写原因。 */
    @PutMapping("/audit/{id}") @Transactional
    public R<?> audit(@PathVariable long id,@RequestParam int status,@RequestParam int revision,@RequestParam(defaultValue="") String reason) {
        RequestUser.admin();
        if(status!=1 && status!=2) throw new GlobalException(400,"审核状态不合法");
        String note=status==2?RequestUser.text(reason,500,"驳回原因"):"";
        var rows=db.queryForList("SELECT user_id,singer_name FROM singer WHERE id=? AND status=0 AND revision=? AND deleted=0 FOR UPDATE",id,revision);
        if(rows.isEmpty()) throw new GlobalException(409,"申请已更新或已审核，请刷新后重试");
        db.update("UPDATE singer SET status=?,review_reason=? WHERE id=?",status,note,id);
        var row=rows.get(0);
        db.update("INSERT INTO review_event(business_type,business_id,revision,recipient_id,actor_id,target_name,decision,reason) VALUES(?,?,?,?,?,?,?,?)","SINGER",id,revision,row.get("user_id"),RequestUser.id(),row.get("singer_name"),status==1?"APPROVED":"REJECTED",note);
        return R.ok();
    }

    /** 管理端入驻列表：按状态筛选、按艺名搜索。 */
    @GetMapping("/page") public R<?> page(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) Integer status,@RequestParam(defaultValue="") String q) {
        RequestUser.admin(); current=Math.max(1,current);size=Math.min(100,Math.max(1,size));
        if(q.length()>100) throw new GlobalException(400,"关键词过长");
        String where=" FROM singer WHERE deleted=0 AND singer_name LIKE ?"+(status==null?"":" AND status="+status);
        String key="%"+q.trim()+"%";
        return R.ok(Map.of("records",db.queryForList("SELECT "+FIELDS+where+" ORDER BY id DESC LIMIT ? OFFSET ?",key,size,(current-1)*size),"total",db.queryForObject("SELECT COUNT(*)"+where,Long.class,key),"current",current,"size",size));
    }

    /** 歌手详情：审核中的记录只有本人和管理员能看。 */
    @GetMapping("/get/{id}") public R<?> get(@PathVariable long id) {
        var rows=db.queryForList("SELECT "+FIELDS+" FROM singer WHERE id=? AND deleted=0",id);
        if(rows.isEmpty()) throw new GlobalException(404,"歌手不存在");
        var row=rows.get(0); if(((Number)row.get("status")).intValue()!=1) RequestUser.owner(((Number)row.get("userId")).longValue());
        return R.ok(row);
    }

    @GetMapping("/detail/{id}") public R<?> detail(@PathVariable long id) { return get(id); }

    @GetMapping("/getByUserId/{userId}") public R<?> byUser(@PathVariable long userId) {
        var rows=db.queryForList("SELECT id FROM singer WHERE user_id=? AND deleted=0",Long.class,userId);
        if(rows.isEmpty()) throw new GlobalException(404,"歌手不存在"); return get(rows.get(0));
    }

    /** 兼容旧客户端的全量更新入口：被驳回时按重新提交处理。 */
    @PutMapping("/update") public R<?> update(@RequestBody Singer body) {
        if(body.getId()==null) throw new GlobalException(400,"缺少歌手ID");
        var rows=db.queryForList("SELECT user_id FROM singer WHERE id=? AND deleted=0",Long.class,body.getId());
        if(rows.isEmpty()) throw new GlobalException(404,"歌手不存在");
        RequestUser.owner(rows.get(0));
        body.setUserId(RequestUser.id()); return apply(body);
    }

    @DeleteMapping("/delete/{id}") public R<?> delete(@PathVariable long id) {
        RequestUser.admin();
        if(db.queryForObject("SELECT COUNT(*) FROM song WHERE singer_id=? AND deleted=0",Integer.class,id)>0) throw new GlobalException(409,"歌手存在作品，不能删除");
        if(db.update("UPDATE singer SET deleted=1 WHERE id=? AND deleted=0",id)==0) throw new GlobalException(404,"歌手不存在");
        return R.ok();
    }

    // ---------------- 公开主页（不需要登录） ----------------

    /** 歌手广场：只列审核通过的歌手，按作品数与播放量排序。 */
    @GetMapping("/public/page") public R<?> publicPage(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q) {
        current=Math.max(1,current);size=Math.min(100,Math.max(1,size));
        if(q.length()>100) throw new GlobalException(400,"关键词过长");
        String where=PUBLIC_WHERE+" AND a.singer_name LIKE ?";
        String key="%"+q.trim()+"%";
        return R.ok(Map.of(
                "records",db.queryForList("SELECT "+PUBLIC_FIELDS+where+" ORDER BY songCount DESC,playCount DESC,a.id ASC LIMIT ? OFFSET ?",key,size,(current-1)*size),
                "total",db.queryForObject("SELECT COUNT(*)"+PUBLIC_WHERE+" AND a.singer_name LIKE ?",Long.class,key),
                "current",current,"size",size));
    }

    /**
     * 歌手公开主页。未通过审核的歌手按 404 处理而不是 403——
     * 对外不暴露「这个 id 存在但没过审」这一信息。
     */
    @GetMapping("/public/{id}") public R<?> publicDetail(@PathVariable long id) {
        var rows=db.queryForList("SELECT "+PUBLIC_FIELDS+PUBLIC_WHERE+" AND a.id=?",id);
        if(rows.isEmpty()) throw new GlobalException(404,"歌手不存在或尚未通过审核");
        return R.ok(rows.get(0));
    }

    // ---------------- 入驻后的资料维护 ----------------

    /**
     * 修改歌手资料。
     *
     * <p>规则按状态分开，避免「通过后再改艺名绕过审核」：</p>
     * <ul>
     *   <li>待审核（0）：不允许改，先等审核结果；</li>
     *   <li>已通过（1）：简介直接生效；艺名变更要重新审核（status 回 0，revision+1）；</li>
     *   <li>已驳回（2）：修改即重新提交，同样回到待审核。</li>
     * </ul>
     */
    @PutMapping("/profile") @Transactional public R<?> profile(@RequestBody Singer body) {
        long uid=RequestUser.id();
        var rows=db.queryForList("SELECT id,status,singer_name FROM singer WHERE user_id=? AND deleted=0 FOR UPDATE",uid);
        if(rows.isEmpty()) throw new GlobalException(404,"请先提交入驻申请");
        var row=rows.get(0);
        int status=((Number)row.get("status")).intValue();
        if(status==0) throw new GlobalException(409,"申请审核中，暂不能修改资料");
        long id=((Number)row.get("id")).longValue();
        String name=RequestUser.text(body.getSingerName(),50,"艺名");
        String intro=body.getIntroduction()==null?"":body.getIntroduction().trim();
        if(intro.length()>1000) throw new GlobalException(400,"创作介绍不能超过1000字");
        boolean rename=!name.equals(String.valueOf(row.get("singer_name")));
        if(status==2 || rename) {
            db.update("UPDATE singer SET singer_name=?,introduction=?,status=0,revision=revision+1,review_reason='' WHERE id=? AND deleted=0",name,intro,id);
        } else {
            db.update("UPDATE singer SET introduction=? WHERE id=? AND deleted=0",intro,id);
        }
        return me();
    }

    /**
     * 更换头像：审核中的申请不允许换（管理员看到的必须是申请人提交的那一版），
     * 通过或被驳回后都可以换。
     */
    @PostMapping(value="/avatar",consumes="multipart/form-data") @Transactional public R<?> avatar(@RequestPart("file") MultipartFile file) {
        long uid=RequestUser.id();
        var rows=db.queryForList("SELECT id,status FROM singer WHERE user_id=? AND deleted=0 FOR UPDATE",uid);
        if(rows.isEmpty()) throw new GlobalException(404,"请先提交入驻申请");
        if(((Number)rows.get(0).get("status")).intValue()==0) throw new GlobalException(409,"申请审核中，暂不能更换头像");
        String url=uploadAvatar(file,uid);
        db.update("UPDATE singer SET singer_avatar=? WHERE user_id=? AND deleted=0",url,uid);
        return me();
    }

    /** 提交申请时一并上传头像（表单字段与旧前端保持一致）。 */
    @PostMapping(value="/saveWithAvatar",consumes="multipart/form-data")
    @Transactional public R<?> withAvatar(@RequestParam(required=false) Long userId,@RequestParam String singerName,@RequestParam(defaultValue="原创音乐创作者") String introduction,@RequestPart(required=false) MultipartFile file) {
        long uid=RequestUser.id();
        if(userId!=null && userId!=uid) throw new GlobalException(403,"不能代替其他用户申请");
        Singer body=new Singer();body.setUserId(uid);body.setSingerName(singerName);body.setIntroduction(introduction);
        apply(body);
        if(file!=null && !file.isEmpty()) {
            String url=uploadAvatar(file,uid);
            db.update("UPDATE singer SET singer_avatar=? WHERE user_id=? AND deleted=0",url,uid);
        }
        return me();
    }

    // ---------------- 内部方法 ----------------

    /**
     * 头像走文件服务：先按 MIME / 扩展名挡掉非图片，再调 music-file 上传。
     * 部分客户端给的是 application/octet-stream，所以「MIME 是 image/*」或「扩展名是图片」满足其一即放行。
     */
    private String uploadAvatar(MultipartFile file,long uid) {
        if(file==null || file.isEmpty()) throw new GlobalException(400,"请选择头像图片");
        String contentType=file.getContentType();
        String name=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase();
        boolean imageType=contentType!=null && contentType.toLowerCase().startsWith("image/");
        boolean imageExt=List.of(".jpg",".jpeg",".png",".gif",".webp",".bmp").stream().anyMatch(name::endsWith);
        if(!imageType && !imageExt) throw new GlobalException(400,"头像必须是图片文件");
        R<FileVO> uploaded;
        try {
            uploaded=files.upload("image",file,uid);
        } catch (feign.FeignException fe) {
            // 文件服务返回非 2xx：把状态码和响应体带出来，定位是参数被拒还是文件服务自己报错
            throw new GlobalException(502,"头像上传失败（文件服务返回 "+fe.status()+"）："+detail(fe));
        } catch (Exception e) {
            throw new GlobalException(502,"头像上传失败："+detail(e));
        }
        if(uploaded==null || !Objects.equals(uploaded.getCode(),200) || uploaded.getData()==null || uploaded.getData().getPreviewUrl()==null)
            throw new GlobalException(502,"头像上传失败，请重试");
        return uploaded.getData().getPreviewUrl();
    }

    /** 异常摘要压成一行并截断，避免把整段堆栈塞进响应。 */
    private String detail(Exception e) {
        String msg=e.getMessage();
        if(msg==null || msg.isBlank()) return e.getClass().getSimpleName();
        String one=msg.replaceAll("\\s+"," ").trim();
        return one.length()>300?one.substring(0,300)+"...":one;
    }
}
