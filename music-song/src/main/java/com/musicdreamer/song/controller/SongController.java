package com.musicdreamer.song.controller;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import com.musicdreamer.song.cache.SongCache;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.sql.Statement;
import java.util.*;

@RestController @RequestMapping("/song") @RequiredArgsConstructor
public class SongController {
    private final JdbcTemplate db;
    private final SongCache cache;
    public record Submission(String songName,Long audioFileId,Long coverFileId,Integer duration,String lyric) {}
    private static final String FROM=" FROM song s JOIN singer a ON a.id=s.singer_id AND a.deleted=0 ";
    private static final String LIVE="s.deleted=0 AND s.status=1 AND a.status=1";
    private static final String PUBLIC="s.id,a.id AS singerId,s.song_name AS songName,a.singer_name AS singerName,s.duration,s.lyric,s.play_count AS playCount,s.create_time AS createTime,CONCAT('/file/song/',s.id,'/audio') AS audioUrl,IF(s.cover_file_id IS NULL,NULL,CONCAT('/file/song/',s.id,'/cover')) AS coverUrl";
    private static final String PRIVATE=PUBLIC+",s.status,s.revision,s.audio_file_id AS audioFileId,s.cover_file_id AS coverFileId,s.review_reason AS reviewReason,a.user_id AS userId";
    @GetMapping("/public/page") public R<?> page(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="latest") String sort,@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="24") int size,@RequestParam(required=false) Long singerId) {
        if(q.length()>100) throw new GlobalException(400,"关键词过长");
        current=Math.max(1,current); size=Math.min(100,Math.max(1,size));
        // 按歌手主页进来看作品时带 singerId；参数由 Spring 转成 Long，不拼原始字符串
        String where=" WHERE "+LIVE+" AND (s.song_name LIKE ? OR a.singer_name LIKE ?)"+(singerId==null?"":" AND s.singer_id="+singerId);
        String key="%"+q.trim()+"%";
        String order="popular".equals(sort)?"s.play_count DESC,s.id DESC":"s.id DESC";
        return R.ok(Map.of("records",db.queryForList("SELECT "+PUBLIC+FROM+where+" ORDER BY "+order+" LIMIT ? OFFSET ?",key,key,size,(current-1)*size),"total",db.queryForObject("SELECT COUNT(*)"+FROM+where,Long.class,key,key),"current",current,"size",size));
    }
    /** 详情读缓存：命中直接返回，未命中回源再写回。 */
    @GetMapping("/public/{id}") public R<?> detail(@PathVariable long id) {
        var versions=db.queryForList("SELECT CONCAT(s.revision,':',a.revision) AS cacheVersion"+FROM+" WHERE s.id=? AND "+LIVE,id);
        if(versions.isEmpty()) throw new GlobalException(404,"作品已下架或尚未发布");
        Object version=versions.get(0).get("cacheVersion");
        Map<String,Object> cached=cache.get(id);
        if(cached!=null && version!=null && version.equals(cached.get("cacheVersion"))) return R.ok(publicView(cached));
        Map<String,Object> song=live(id);
        cache.put(id,song);
        return R.ok(publicView(song));
    }
    private Map<String,Object> publicView(Map<String,Object> song) {
        var result=new LinkedHashMap<>(song);result.remove("cacheVersion");return result;
    }
    /** 管理端看缓存命中率，用于对比开启前后的差别。 */
    @GetMapping("/admin/cache-stats") public R<?> cacheStats() { RequestUser.admin(); return R.ok(cache.stats()); }
    @PostMapping("/public/{id}/play") @Transactional public R<?> play(@PathVariable long id) {
        int n=db.update("UPDATE song s JOIN singer a ON a.id=s.singer_id SET s.play_count=s.play_count+1 WHERE s.id=? AND "+LIVE,id);
        if(n==0) throw new GlobalException(404,"作品已下架或尚未发布");
        db.update("INSERT INTO song_play_daily(song_id,play_date,plays) VALUES(?,CURRENT_DATE(),1) ON DUPLICATE KEY UPDATE plays=plays+1",id);
        cache.evict(id);
        return R.ok();
    }
    private Map<String,Object> live(long id) {
        var rows=db.queryForList("SELECT "+PUBLIC+",CONCAT(s.revision,':',a.revision) AS cacheVersion"+FROM+" WHERE s.id=? AND "+LIVE,id);
        if(rows.isEmpty()) throw new GlobalException(404,"作品已下架或尚未发布"); return rows.get(0);
    }
    @GetMapping("/mine") public R<?> mine() { return R.ok(db.queryForList("SELECT "+PRIVATE+FROM+" WHERE s.deleted=0 AND a.user_id=? ORDER BY s.id DESC",RequestUser.id())); }
    /** 创作者工作台顶部统计：各状态作品数与总播放量，没入驻的用户返回全 0。 */
    @GetMapping("/mine/stats") public R<?> myStats() {
        var rows=db.queryForList("SELECT COUNT(*) AS total,COALESCE(SUM(s.status=0),0) AS pending,COALESCE(SUM(s.status=1),0) AS published,COALESCE(SUM(s.status=2),0) AS offline,COALESCE(SUM(s.status=3),0) AS rejected,COALESCE(SUM(s.play_count),0) AS playCount"+FROM+" WHERE s.deleted=0 AND a.user_id=?",RequestUser.id());
        return R.ok(rows.isEmpty()?Map.of("total",0,"pending",0,"published",0,"offline",0,"rejected",0,"playCount",0):rows.get(0));
    }
    @GetMapping("/admin/page") public R<?> admin(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q,@RequestParam(required=false) Integer status) {
        RequestUser.admin();size=Math.min(100,Math.max(1,size));current=Math.max(1,current);
        if(q.length()>100) throw new GlobalException(400,"关键词过长");
        String where=" WHERE s.deleted=0 AND (s.song_name LIKE ? OR a.singer_name LIKE ?)"+(status==null?"":" AND s.status="+status);
        String key="%"+q.trim()+"%";
        return R.ok(Map.of("records",db.queryForList("SELECT "+PRIVATE+FROM+where+" ORDER BY s.id DESC LIMIT ? OFFSET ?",key,key,size,(current-1)*size),"total",db.queryForObject("SELECT COUNT(*)"+FROM+where,Long.class,key,key),"current",current,"size",size));
    }
    private long singer() {
        var ids=db.queryForList("SELECT id FROM singer WHERE user_id=? AND status=1 AND deleted=0",Long.class,RequestUser.id());
        if(ids.isEmpty()) throw new GlobalException(403,"请先通过歌手入驻审核"); return ids.get(0);
    }
    private void file(Long id,String type,boolean required) {
        if(id==null) { if(required) throw new GlobalException(400,"请上传音频"); return; }
        if(db.queryForObject("SELECT COUNT(*) FROM file_metadata WHERE id=? AND uploader_id=? AND biz_type=? AND deleted=0",Integer.class,id,RequestUser.id(),type)!=1) throw new GlobalException(403,"文件不存在、类型不符或不属于本人");
    }
    private void validate(Submission b) {
        RequestUser.text(b.songName(),100,"作品名"); file(b.audioFileId(),"song",true); file(b.coverFileId(),"image",false);
        if(b.duration()==null || b.duration()<1 || b.duration()>7200) throw new GlobalException(400,"音频时长需在1秒至2小时之间");
        if(b.lyric()!=null && b.lyric().length()>20000) throw new GlobalException(400,"歌词不能超过20000字");
    }
    @PostMapping("/submit") @Transactional public R<?> submit(@RequestBody Submission b) {
        long sid=singer(); validate(b);
        var key=new GeneratedKeyHolder();
        db.update(c->{ var ps=c.prepareStatement("INSERT INTO song(singer_id,song_name,song_url,audio_file_id,cover_file_id,duration,lyric,status) VALUES(?,?,'',?,?,?,?,0)",Statement.RETURN_GENERATED_KEYS); ps.setLong(1,sid); ps.setString(2,b.songName().trim()); ps.setLong(3,b.audioFileId()); ps.setObject(4,b.coverFileId()); ps.setInt(5,b.duration()); ps.setString(6,b.lyric()); return ps; },key);
        return R.ok(Map.of("id",Objects.requireNonNull(key.getKey()).longValue()));
    }
    @PutMapping("/{id}") @Transactional public R<?> edit(@PathVariable long id,@RequestBody Submission b) {
        long sid=singer(); owned(id); validate(b);
        int n=db.update("UPDATE song SET song_name=?,audio_file_id=?,cover_file_id=?,duration=?,lyric=?,status=0,revision=revision+1,review_reason='' WHERE id=? AND singer_id=? AND deleted=0",b.songName().trim(),b.audioFileId(),b.coverFileId(),b.duration(),b.lyric(),id,sid);
        if(n!=1) throw new GlobalException(409,"作品状态已变更"); cache.evict(id); return R.ok();
    }
    private void owned(long id) {
        var rows=db.queryForList("SELECT a.user_id"+FROM+" WHERE s.id=? AND s.deleted=0 FOR UPDATE",id);
        if(rows.isEmpty()) throw new GlobalException(404,"作品不存在"); RequestUser.owner(((Number)rows.get(0).get("user_id")).longValue());
    }
    @PutMapping("/{id}/audit") @Transactional
    public R<?> audit(@PathVariable long id,@RequestParam int status,@RequestParam int revision,@RequestParam(defaultValue="") String reason) {
        RequestUser.admin();if(status!=1 && status!=3) throw new GlobalException(400,"审核状态不合法");
        String note=status==3?RequestUser.text(reason,500,"驳回原因"):"";
        var rows=db.queryForList("SELECT a.user_id,s.song_name"+FROM+" WHERE s.id=? AND s.status=0 AND s.revision=? AND s.deleted=0 AND a.status=1 FOR UPDATE",id,revision);
        if(rows.isEmpty()) throw new GlobalException(409,"作品已更新或已审核，请刷新后重试");
        db.update("UPDATE song SET status=?,review_reason=? WHERE id=?",status,note,id);
        cache.evict(id);
        var row=rows.get(0);
        db.update("INSERT INTO review_event(business_type,business_id,revision,recipient_id,actor_id,target_name,decision,reason) VALUES(?,?,?,?,?,?,?,?)","SONG",id,revision,row.get("user_id"),RequestUser.id(),row.get("song_name"),status==1?"APPROVED":"REJECTED",note);
        return R.ok();
    }
    @PostMapping("/{id}/offline") @Transactional
    public R<?> offline(@PathVariable long id,@RequestParam int revision,@RequestParam String reason) {
        RequestUser.admin();String note=RequestUser.text(reason,500,"下架原因");
        var rows=db.queryForList("SELECT a.user_id,s.song_name"+FROM+" WHERE s.id=? AND s.status=1 AND s.revision=? AND s.deleted=0 FOR UPDATE",id,revision);
        if(rows.isEmpty()) throw new GlobalException(409,"作品已变更或已下架，请刷新");
        db.update("UPDATE song SET status=2,review_reason=? WHERE id=?",note,id);
        cache.evict(id);
        var row=rows.get(0);
        db.update("INSERT INTO review_event(business_type,business_id,revision,recipient_id,actor_id,target_name,decision,reason) VALUES(?,?,?,?,?,?,?,?)","SONG",id,revision,row.get("user_id"),RequestUser.id(),row.get("song_name"),"OFFLINE",note);
        return R.ok();
    }
    @PostMapping("/{id}/withdraw") @Transactional public R<?> withdraw(@PathVariable long id) {
        owned(id); if(db.update("UPDATE song SET status=2 WHERE id=? AND status=1 AND deleted=0",id)!=1) throw new GlobalException(409,"只能下架已发布作品"); cache.evict(id); return R.ok();
    }
    /**
     * 删除作品（逻辑删除，音频文件保留，便于事后追溯）。
     *
     * <p>创作者只能删自己的、且必须是未上架状态（待审核 / 驳回 / 下架）——
     * 上架中的作品先下架再删，避免正在被歌单引用的作品突然消失；管理员不受此限制。</p>
     */
    @DeleteMapping("/{id}") @Transactional public R<?> delete(@PathVariable long id) {
        var rows=db.queryForList("SELECT a.user_id,s.status"+FROM+" WHERE s.id=? AND s.deleted=0 FOR UPDATE",id);
        if(rows.isEmpty()) throw new GlobalException(404,"作品不存在");
        var row=rows.get(0);
        if(!RequestUser.isAdmin()) {
            RequestUser.owner(((Number)row.get("user_id")).longValue());
            if(((Number)row.get("status")).intValue()==1) throw new GlobalException(409,"已上架作品请先下架再删除");
        }
        if(db.update("UPDATE song SET deleted=1 WHERE id=? AND deleted=0",id)!=1) throw new GlobalException(409,"作品状态已变更，请刷新后重试");
        cache.evict(id);
        return R.ok();
    }
}
