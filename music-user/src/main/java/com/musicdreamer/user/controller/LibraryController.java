package com.musicdreamer.user.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/user") @RequiredArgsConstructor
public class LibraryController {
    private final JdbcTemplate db;
    private static final String LIVE="s.deleted=0 AND s.status=1 AND a.deleted=0 AND a.status=1";
    private static final String SONG="s.id,s.song_name AS songName,a.singer_name AS singerName,s.duration,CONCAT('/file/song/',s.id,'/audio') AS audioUrl,IF(s.cover_file_id IS NULL,NULL,CONCAT('/file/song/',s.id,'/cover')) AS coverUrl";
    private int type(String value) {
        if(value.equals("song")) return 1;if(value.equals("playlist")) return 2;
        throw new GlobalException(400,"收藏类型不合法");
    }
    private boolean visible(int type,long id) {
        String sql=type==1?"SELECT COUNT(*) FROM song s JOIN singer a ON a.id=s.singer_id WHERE s.id=? AND "+LIVE:"SELECT COUNT(*) FROM playlist WHERE id=? AND visibility=1 AND deleted=0";
        return db.queryForObject(sql,Integer.class,id)>0;
    }
    @GetMapping("/collections/{type}/{id}") public R<?> collected(@PathVariable String type,@PathVariable long id) {
        return R.ok(Map.of("collected",db.queryForObject("SELECT COUNT(*) FROM user_collect WHERE user_id=? AND type=? AND target_id=? AND deleted=0",Integer.class,RequestUser.id(),type(type),id)>0));
    }
    @PutMapping("/collections/{type}/{id}") public R<?> collect(@PathVariable String type,@PathVariable long id) {
        long uid=RequestUser.id();int t=type(type);
        if(!visible(t,id)) throw new GlobalException(404,"内容暂不可用或非公开");
        db.update("INSERT INTO user_collect(user_id,target_id,type,deleted) VALUES(?,?,?,0) ON DUPLICATE KEY UPDATE deleted=0",uid,id,t);
        return R.ok();
    }
    @DeleteMapping("/collections/{type}/{id}") public R<?> uncollect(@PathVariable String type,@PathVariable long id) {
        db.update("UPDATE user_collect SET deleted=1 WHERE user_id=? AND target_id=? AND type=?",RequestUser.id(),id,type(type));return R.ok();
    }
    @GetMapping("/collections") public R<?> collections(@RequestParam(defaultValue="song") String type,@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size) {
        long uid=RequestUser.id();int t=type(type);current=Math.min(1000000,Math.max(1,current));size=Math.min(100,Math.max(1,size));
        var rows=db.queryForList("SELECT target_id AS id FROM user_collect WHERE user_id=? AND type=? AND deleted=0 ORDER BY id DESC LIMIT ? OFFSET ?",uid,t,size,(current-1)*size);
        List<Map<String,Object>> records=new ArrayList<>();
        for(var row:rows) {
            long id=((Number)row.get("id")).longValue();
            var found=t==1?db.queryForList("SELECT "+SONG+" FROM song s JOIN singer a ON a.id=s.singer_id WHERE s.id=? AND "+LIVE,id):db.queryForList("SELECT p.id,p.playlist_name AS playlistName,p.description,u.nickname AS ownerName,IF(p.cover_file_id IS NULL,NULL,CONCAT('/file/playlist/',p.id,'/cover')) AS coverUrl FROM playlist p JOIN sys_user u ON u.id=p.user_id WHERE p.id=? AND p.visibility=1 AND p.deleted=0",id);
            if(found.isEmpty()) {records.add(Map.of("id",id,"available",false,"name",t==1?"作品暂不可用":"歌单暂不可用"));continue;}
            var item=found.get(0);
            item.put("available",true);records.add(item);
        }
        return R.ok(Map.of("records",records,"total",db.queryForObject("SELECT COUNT(*) FROM user_collect WHERE user_id=? AND type=? AND deleted=0",Long.class,uid,t),"current",current,"size",size));
    }
    @PostMapping("/history/{id}") public R<?> record(@PathVariable long id) {
        long uid=RequestUser.id();if(!visible(1,id)) throw new GlobalException(404,"作品不可播放");
        db.update("INSERT INTO play_history(user_id,song_id,play_time,deleted) VALUES(?,?,NOW(6),0) ON DUPLICATE KEY UPDATE play_time=NOW(6),deleted=0",uid,id);return R.ok();
    }
    @GetMapping("/history") public R<?> history(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size) {
        long uid=RequestUser.id();current=Math.min(1000000,Math.max(1,current));size=Math.min(100,Math.max(1,size));
        var rows=db.queryForList("SELECT song_id AS id,play_time AS playTime FROM play_history WHERE user_id=? AND deleted=0 ORDER BY play_time DESC,id DESC LIMIT ? OFFSET ?",uid,size,(current-1)*size);
        List<Map<String,Object>> records=new ArrayList<>();
        for(var row:rows) {
            long id=((Number)row.get("id")).longValue();
            var found=db.queryForList("SELECT "+SONG+" FROM song s JOIN singer a ON a.id=s.singer_id WHERE s.id=? AND "+LIVE,id);
            Map<String,Object> item=found.isEmpty()?new HashMap<>(Map.of("id",id,"songName","作品暂不可用")):found.get(0);
            item.put("available",!found.isEmpty());item.put("playTime",row.get("playTime"));records.add(item);
        }
        return R.ok(Map.of("records",records,"total",db.queryForObject("SELECT COUNT(*) FROM play_history WHERE user_id=? AND deleted=0",Long.class,uid),"current",current,"size",size));
    }
    @DeleteMapping("/history/{id}") public R<?> deleteHistory(@PathVariable long id) { db.update("UPDATE play_history SET deleted=1 WHERE user_id=? AND song_id=?",RequestUser.id(),id);return R.ok(); }
    @DeleteMapping("/history") public R<?> clearHistory() { db.update("UPDATE play_history SET deleted=1 WHERE user_id=?",RequestUser.id());return R.ok(); }
}
