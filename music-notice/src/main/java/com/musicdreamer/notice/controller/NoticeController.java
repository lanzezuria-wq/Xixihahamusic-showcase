package com.musicdreamer.notice.controller;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/notice") @RequiredArgsConstructor
public class NoticeController {
    private final JdbcTemplate db;
    @GetMapping("/mine") public R<?> mine(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="false") boolean unread) {
        return paged("SELECT id,title,content,is_read AS isRead,target_type AS targetType,target_id AS targetId,create_time AS createTime"," FROM notice WHERE user_id=? AND deleted=0"+(unread?" AND is_read=0":""),new Object[]{RequestUser.id()},"id DESC",current,size);
    }
    @GetMapping("/unread-count") public R<?> count() {return R.ok(db.queryForObject("SELECT COUNT(*) FROM notice WHERE user_id=? AND deleted=0 AND is_read=0",Long.class,RequestUser.id()));}
    @PutMapping("/{id}/read") public R<?> read(@PathVariable long id) {
        long uid=RequestUser.id();
        if(db.queryForObject("SELECT COUNT(*) FROM notice WHERE id=? AND user_id=? AND deleted=0",Integer.class,id,uid)!=1)throw new GlobalException(404,"消息不存在");
        db.update("UPDATE notice SET is_read=1 WHERE id=? AND user_id=?",id,uid);return R.ok();
    }
    @PutMapping("/read-all") public R<?> readAll() {db.update("UPDATE notice SET is_read=1 WHERE user_id=? AND deleted=0",RequestUser.id());return R.ok();}
    @GetMapping("/audits/mine") public R<?> ownAudits(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size) {
        return audits(" WHERE e.recipient_id=?",new Object[]{RequestUser.id()},current,size);
    }
    @GetMapping("/admin/audits") public R<?> adminAudits(@RequestParam(defaultValue="1") int current,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String type,@RequestParam(defaultValue="") String decision) {
        RequestUser.admin();if(q.length()>100)throw new GlobalException(400,"关键词过长");
        List<Object> args=new ArrayList<>();args.add("%"+q.trim()+"%");String where=" WHERE e.target_name LIKE ?";
        if(!type.isEmpty()){where+=" AND e.business_type=?";args.add(type);}
        if(!decision.isEmpty()){where+=" AND e.decision=?";args.add(decision);}
        return audits(where,args.toArray(),current,size);
    }
    private R<?> audits(String where,Object[] args,int current,int size) {
        return paged("SELECT e.id,e.business_type AS businessType,e.business_id AS businessId,e.revision,e.recipient_id AS recipientId,e.actor_id AS actorId,u.nickname AS actorName,e.target_name AS targetName,e.decision,e.reason,e.create_time AS createTime,e.delivered_at AS deliveredAt"," FROM review_event e JOIN sys_user u ON u.id=e.actor_id"+where,args,"e.id DESC",current,size);
    }
    private R<?> paged(String select,String from,Object[] args,String order,int current,int size) {
        current=Math.min(1000000,Math.max(1,current));size=Math.min(100,Math.max(1,size));List<Object> all=new ArrayList<>(Arrays.asList(args));all.add(size);all.add((current-1)*size);
        return R.ok(Map.of("records",db.queryForList(select+from+" ORDER BY "+order+" LIMIT ? OFFSET ?",all.toArray()),"total",db.queryForObject("SELECT COUNT(*)"+from,Long.class,args),"current",current,"size",size));
    }
}
