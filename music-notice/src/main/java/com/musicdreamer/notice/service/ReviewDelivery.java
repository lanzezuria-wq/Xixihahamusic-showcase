package com.musicdreamer.notice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Review commits independently. This worker can restart without losing or duplicating notices. */
@Slf4j @Service @RequiredArgsConstructor
public class ReviewDelivery {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    @Scheduled(fixedDelayString="${music.notice.delivery-delay:3000}")
    public void deliver() {
        try {
            var ids=db.queryForList("SELECT id FROM review_event WHERE delivered_at IS NULL AND next_attempt<=NOW() ORDER BY id LIMIT 20",Long.class);
            for(long id:ids) {
                try {
                    transactions.executeWithoutResult(tx->{
                        var rows=db.queryForList("SELECT * FROM review_event WHERE id=? FOR UPDATE",id);
                        if(rows.isEmpty() || rows.get(0).get("delivered_at")!=null) return;
                        var row=rows.get(0);
                        String type=row.get("business_type").toString(),decision=row.get("decision").toString();
                        String title=(type.equals("SONG")?"歌曲":"歌手入驻")+switch(decision){case "APPROVED"->"审核通过";case "REJECTED"->"审核未通过";default->"已下架";};
                        db.update("INSERT INTO notice(user_id,title,content,event_id,target_type,target_id) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE event_id=VALUES(event_id)",row.get("recipient_id"),title,row.get("target_name")+"："+(row.get("reason").toString().isBlank()?"审核已通过，欢迎分享你的音乐。":row.get("reason")),id,type,row.get("business_id"));
                        db.update("UPDATE review_event SET delivered_at=NOW(),last_error='' WHERE id=?",id);
                    });
                } catch(Exception e) {
                    log.warn("审核通知暂未投递，事件{}将重试",id);
                    try {db.update("UPDATE review_event SET retry_count=retry_count+1,next_attempt=DATE_ADD(NOW(),INTERVAL 10 SECOND),last_error='投递失败，等待重试' WHERE id=? AND delivered_at IS NULL",id);} catch(Exception ignored) {log.warn("数据库暂不可用，保留事件等待恢复");}
                }
            }
        } catch(Exception e) {log.warn("通知队列暂不可用，下轮继续检查");}
    }
}
