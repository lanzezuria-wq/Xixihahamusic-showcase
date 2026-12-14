package com.musicdreamer.playlist.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.sql.Statement;
import java.util.*;

@RestController @RequestMapping("/playlist") @RequiredArgsConstructor
public class PlaylistController {
    private final JdbcTemplate db;
    public record Form(String playlistName,String description,Long coverFileId,Integer visibility) {}
    private static final String FIELDS="p.id,p.user_id AS userId,p.playlist_name AS playlistName,p.description,p.visibility,p.create_time AS createTime,u.nickname AS ownerName,IF(p.cover_file_id IS NULL OR p.visibility=0,NULL,CONCAT('/file/playlist/',p.id,'/cover')) AS coverUrl";
    private static final String FROM=" FROM playlist p JOIN sys_user u ON u.id=p.user_id ";
    private Map<String,Object> own(long id,boolean lock) {
        var rows=db.queryForList("SELECT * FROM playlist WHERE id=? AND user_id=? AND deleted=0"+(lock?" FOR UPDATE":""),id,RequestUser.id());
        if(rows.isEmpty()) throw new GlobalException(404,"歌单不存在或无权访问");return rows.get(0);
    }
    private void validate(Form f) {
        RequestUser.text(f.playlistName(),100,"歌单名");
        if(f.description()!=null && f.description().length()>1000) throw new GlobalException(400,"介绍不能超过1000字");
        if(f.visibility()!=null && f.visibility()!=0 && f.visibility()!=1) throw new GlobalException(400,"歌单可见性不合法");
        if(f.coverFileId()!=null && db.queryForObject("SELECT COUNT(*) FROM file_metadata WHERE id=? AND uploader_id=? AND biz_type='image' AND deleted=0",Integer.class,f.coverFileId(),RequestUser.id())!=1) throw new GlobalException(403,"封面不属于本人或已失效");
    }
    @PostMapping @Transactional public R<?> create(@RequestBody Form f) {
        long uid=RequestUser.id();validate(f);var key=new GeneratedKeyHolder();
        db.update(c->{var ps=c.prepareStatement("INSERT INTO playlist(user_id,playlist_name,description,cover_file_id,visibility) VALUES(?,?,?,?,?)",Statement.RETURN_GENERATED_KEYS);ps.setLong(1,uid);ps.setString(2,f.playlistName().trim());ps.setString(3,f.description()==null?"":f.description());ps.setObject(4,f.coverFileId());ps.setInt(5,f.visibility()==null?0:f.visibility());return ps;},key);
        return R.ok(Map.of("id",Objects.requireNonNull(key.getKey()).longValue()));
    }
    @PutMapping("/{id}") @Transactional public R<?> update(@PathVariable long id,@RequestBody Form f) {
        own(id,true);validate(f);db.update("UPDATE playlist SET playlist_name=?,description=?,cover_file_id=?,visibility=? WHERE id=?",f.playlistName().trim(),f.description()==null?"":f.description(),f.coverFileId(),f.visibility()==null?0:f.visibility(),id);return R.ok();
    }
    @DeleteMapping("/{id}") @Transactional public R<?> delete(@PathVariable long id) { own(id,true);db.update("UPDATE playlist SET deleted=1 WHERE id=?",id);return R.ok(); }
    @GetMapping("/mine") public R<?> mine(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size) { return list(current,size," WHERE p.deleted=0 AND p.user_id=?",new Object[]{RequestUser.id()}); }
    @GetMapping("/public/page") public R<?> browse(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q) {
        if(q.length()>100) throw new GlobalException(400,"关键词过长");return list(current,size," WHERE p.deleted=0 AND p.visibility=1 AND p.playlist_name LIKE ?",new Object[]{"%"+q.trim()+"%"});
    }
    private R<?> list(int current,int size,String where,Object[] args) {
        current=Math.min(1000000,Math.max(1,current));size=Math.min(100,Math.max(1,size));
        List<Object> params=new ArrayList<>(Arrays.asList(args));params.add(size);params.add((current-1)*size);
        return R.ok(Map.of("records",db.queryForList("SELECT "+FIELDS+FROM+where+" ORDER BY p.id DESC LIMIT ? OFFSET ?",params.toArray()),"total",db.queryForObject("SELECT COUNT(*)"+FROM+where,Long.class,args),"current",current,"size",size));
    }
    @GetMapping("/{id}") public R<?> detail(@PathVariable long id) { own(id,false);return details(id,true); }
    @GetMapping("/public/{id}") public R<?> publicDetail(@PathVariable long id) {
        if(db.queryForObject("SELECT COUNT(*) FROM playlist WHERE id=? AND visibility=1 AND deleted=0",Integer.class,id)!=1) throw new GlobalException(404,"歌单不存在或非公开");return details(id,false);
    }
    private R<?> details(long id,boolean owner) {
        var head=db.queryForList("SELECT "+FIELDS+",p.cover_file_id AS coverFileId"+FROM+" WHERE p.id=? AND p.deleted=0"+(owner?" AND p.user_id=?":" AND p.visibility=1"),owner?new Object[]{id,RequestUser.id()}:new Object[]{id});
        if(head.isEmpty()) throw new GlobalException(404,"歌单不存在或无权访问");
        var data=head.get(0);
        var links=db.queryForList("SELECT song_id AS id FROM playlist_song WHERE playlist_id=? AND deleted=0 ORDER BY id",id);
        List<Map<String,Object>> songs=new ArrayList<>();
        for(var link:links) {
            long sid=((Number)link.get("id")).longValue();
            var live=db.queryForList("SELECT s.id,s.song_name AS songName,a.singer_name AS singerName,s.duration,CONCAT('/file/song/',s.id,'/audio') AS audioUrl,IF(s.cover_file_id IS NULL,NULL,CONCAT('/file/song/',s.id,'/cover')) AS coverUrl FROM song s JOIN singer a ON a.id=s.singer_id WHERE s.id=? AND s.status=1 AND s.deleted=0 AND a.status=1 AND a.deleted=0",sid);
            if(!live.isEmpty()) {live.get(0).put("available",true);songs.add(live.get(0));}
            else if(owner) songs.add(new HashMap<>(Map.of("id",sid,"songName","作品暂不可用","available",false)));
        }
        data.put("songs",songs);data.put("songCount",songs.stream().filter(s->Boolean.TRUE.equals(s.get("available"))).count());
        if(!owner) data.remove("coverFileId");
        if(owner && ((Number)data.get("visibility")).intValue()==0) data.put("coverUrl",null);
        return R.ok(data);
    }
    @PutMapping("/{id}/songs/{songId}") @Transactional public R<?> add(@PathVariable long id,@PathVariable long songId) {
        own(id,true);
        if(db.queryForObject("SELECT COUNT(*) FROM song s JOIN singer a ON a.id=s.singer_id WHERE s.id=? AND s.status=1 AND s.deleted=0 AND a.status=1 AND a.deleted=0",Integer.class,songId)!=1) throw new GlobalException(404,"只能添加已发布歌曲");
        db.update("INSERT INTO playlist_song(playlist_id,song_id,deleted) VALUES(?,?,0) ON DUPLICATE KEY UPDATE deleted=0",id,songId);return R.ok();
    }
    @DeleteMapping("/{id}/songs/{songId}") @Transactional public R<?> remove(@PathVariable long id,@PathVariable long songId) {
        own(id,true);db.update("UPDATE playlist_song SET deleted=1 WHERE playlist_id=? AND song_id=?",id,songId);return R.ok();
    }
}
