package com.musicdreamer.comment.controller;

import com.musicdreamer.comment.cache.CommentCountCache;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.sql.Statement;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 作品评论：发表、分页、删除、点赞。
 *
 * <p>身份一律来自网关透传的 X-User-* 头，不信任请求体里的用户信息。
 * 点赞数用 comment.like_count 冗余存储，与 comment_like 在同一事务内维护，
 * 并靠唯一索引 uk_comment_user 保证「同一用户重复点赞不重复计数」。</p>
 */
@RestController
@RequestMapping("/comment")
@RequiredArgsConstructor
public class CommentController {

    private final JdbcTemplate db;
    private final CommentCountCache countCache;
    private static final int MAX_LEN = 500;
    /** 批量查询单次最多接受的作品数，防止一次请求把整库拉出来。 */
    private static final int MAX_BATCH = 200;

    public record Form(String content) {}

    public record Ids(List<Long> songIds) {}

    private static final String BASE = """
            SELECT c.id, c.content, c.like_count AS likeCount,
                   DATE_FORMAT(c.create_time, '%Y-%m-%d %H:%i') AS createTime,
                   c.user_id AS userId, u.nickname,
                   (SELECT COUNT(*) FROM comment_like l
                     WHERE l.comment_id = c.id AND l.user_id = ?) AS likedCount
              FROM comment c
              JOIN sys_user u ON u.id = c.user_id AND u.deleted = 0
             WHERE c.song_id = ? AND c.deleted = 0
            """;

    /** 公开列表：未登录也能看，登录后额外返回本人是否点过赞。 */
    @GetMapping("/public/{songId}")
    public R<?> list(@PathVariable long songId,
                     @RequestParam(defaultValue = "1") int current,
                     @RequestParam(defaultValue = "10") int size) {
        current = Math.max(1, current);
        size = Math.min(50, Math.max(1, size));
        requireLive(songId);
        long me = RequestUser.idOrZero();
        List<Map<String, Object>> rows = db.queryForList(
                BASE + " ORDER BY c.id DESC LIMIT ? OFFSET ?",
                me, songId, size, (current - 1) * size);
        rows.forEach(row -> normalize(row, me));
        Long total = db.queryForObject(
                "SELECT COUNT(*) FROM comment WHERE song_id = ? AND deleted = 0", Long.class, songId);
        return R.ok(Map.of("records", rows, "total", total, "current", current, "size", size));
    }

    /** 只取评论数，供详情页展示，避免拉整页数据；走 Redis 缓存，60 秒过期。 */
    @GetMapping("/public/{songId}/count")
    public R<?> count(@PathVariable long songId) {
        Long cached = countCache.get(songId);
        if (cached != null) return R.ok(Map.of("count", cached));
        Long total = db.queryForObject(
                "SELECT COUNT(*) FROM comment WHERE song_id = ? AND deleted = 0", Long.class, songId);
        long value = total == null ? 0L : total;
        countCache.put(songId, value);
        return R.ok(Map.of("count", value));
    }

    /**
     * 批量取评论数：一次查询填满列表页所有卡片，避免逐首请求。
     *
     * <p>入参去重后最多取 {@link #MAX_BATCH} 个；没有评论的作品不出现在结果里，
     * 由调用方按 0 处理，因此返回的 map 可能小于入参数量。</p>
     */
    @PostMapping("/public/counts")
    public R<?> counts(@RequestBody(required = false) Ids ids) {
        List<Long> wanted = ids == null || ids.songIds() == null ? List.of()
                : ids.songIds().stream()
                        .filter(Objects::nonNull)
                        .filter(id -> id > 0)
                        .distinct()
                        .limit(MAX_BATCH)
                        .toList();
        Map<String, Long> counts = new LinkedHashMap<>();
        if (wanted.isEmpty()) return R.ok(Map.of("counts", counts));
        // 先看缓存，未命中的才合并成一次 IN 查询打库。
        List<Long> missing = new java.util.ArrayList<>();
        for (Long id : wanted) {
            Long cached = countCache.get(id);
            if (cached == null) missing.add(id);
            else if (cached > 0) counts.put(String.valueOf(id), cached);
        }
        if (!missing.isEmpty()) {
            String marks = String.join(",", Collections.nCopies(missing.size(), "?"));
            String sql = "SELECT song_id AS songId, COUNT(*) AS n FROM comment"
                    + " WHERE deleted = 0 AND song_id IN (" + marks + ") GROUP BY song_id";
            Map<Long, Long> fromDb = new LinkedHashMap<>();
            db.queryForList(sql, missing.toArray())
              .forEach(row -> fromDb.put(((Number) row.get("songId")).longValue(),
                      ((Number) row.get("n")).longValue()));
            for (Long id : missing) {
                long n = fromDb.getOrDefault(id, 0L);
                countCache.put(id, n);
                if (n > 0) counts.put(String.valueOf(id), n);
            }
        }
        return R.ok(Map.of("counts", counts));
    }

    @PostMapping("/{songId}")
    @Transactional
    public R<?> publish(@PathVariable long songId, @RequestBody Form form) {
        long me = RequestUser.id();
        String content = RequestUser.text(form == null ? null : form.content(), MAX_LEN, "评论内容");
        requireLive(songId);
        // 简易防刷：同一用户 1 分钟内最多 5 条，避免演示环境被脚本刷屏
        Integer recent = db.queryForObject("""
                SELECT COUNT(*) FROM comment
                 WHERE user_id = ? AND create_time > DATE_SUB(NOW(), INTERVAL 1 MINUTE)
                """, Integer.class, me);
        if (recent != null && recent >= 5) throw new GlobalException(429, "发言过于频繁，请稍后再试");
        var key = new GeneratedKeyHolder();
        db.update(conn -> {
            var ps = conn.prepareStatement(
                    "INSERT INTO comment(song_id, user_id, content) VALUES(?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, songId);
            ps.setLong(2, me);
            ps.setString(3, content);
            return ps;
        }, key);
        countCache.evict(songId);
        return R.ok(Map.of("id", Objects.requireNonNull(key.getKey()).longValue()));
    }

    /** 本人或管理员可删；逻辑删除，保留审计痕迹。 */
    @DeleteMapping("/{id}")
    @Transactional
    public R<?> remove(@PathVariable long id) {
        var rows = db.queryForList(
                "SELECT user_id, song_id FROM comment WHERE id = ? AND deleted = 0 FOR UPDATE", id);
        if (rows.isEmpty()) throw new GlobalException(404, "评论不存在或已删除");
        RequestUser.owner(((Number) rows.get(0).get("user_id")).longValue());
        db.update("UPDATE comment SET deleted = 1 WHERE id = ?", id);
        Object songId = rows.get(0).get("song_id");
        if (songId instanceof Number n) countCache.evict(n.longValue());
        return R.ok();
    }

    /** 点赞：先锁评论行，再插入点赞记录；只有真正插入成功才加计数。 */
    @PutMapping("/{id}/like")
    @Transactional
    public R<?> like(@PathVariable long id) {
        long me = RequestUser.id();
        lock(id);
        int inserted = db.update(
                "INSERT IGNORE INTO comment_like(comment_id, user_id) VALUES(?, ?)", id, me);
        if (inserted == 1) {
            db.update("UPDATE comment SET like_count = like_count + 1 WHERE id = ?", id);
        }
        return R.ok(state(id, me));
    }

    @DeleteMapping("/{id}/like")
    @Transactional
    public R<?> unlike(@PathVariable long id) {
        long me = RequestUser.id();
        lock(id);
        int removed = db.update(
                "DELETE FROM comment_like WHERE comment_id = ? AND user_id = ?", id, me);
        if (removed == 1) {
            db.update("UPDATE comment SET like_count = GREATEST(like_count - 1, 0) WHERE id = ?", id);
        }
        return R.ok(state(id, me));
    }

    /** 我发表的评论，带作品名，供「消息中心 / 我的足迹」使用。 */
    @GetMapping("/mine")
    public R<?> mine(@RequestParam(defaultValue = "1") int current,
                     @RequestParam(defaultValue = "20") int size) {
        long me = RequestUser.id();
        current = Math.max(1, current);
        size = Math.min(50, Math.max(1, size));
        List<Map<String, Object>> rows = db.queryForList("""
                SELECT c.id, c.song_id AS songId, s.song_name AS songName,
                       a.singer_name AS singerName, c.content, c.like_count AS likeCount,
                       DATE_FORMAT(c.create_time, '%Y-%m-%d %H:%i') AS createTime
                  FROM comment c
                  JOIN song s ON s.id = c.song_id
                  JOIN singer a ON a.id = s.singer_id
                 WHERE c.user_id = ? AND c.deleted = 0
                 ORDER BY c.id DESC LIMIT ? OFFSET ?
                """, me, size, (current - 1) * size);
        Long total = db.queryForObject(
                "SELECT COUNT(*) FROM comment WHERE user_id = ? AND deleted = 0", Long.class, me);
        return R.ok(Map.of("records", rows, "total", total, "current", current, "size", size));
    }

    // ---------- 内部工具 ----------

    /** 评论只能挂在「已上架」的作品上，避免给下架作品继续灌评论。 */
    private void requireLive(long songId) {
        Integer n = db.queryForObject("""
                SELECT COUNT(*) FROM song s
                  JOIN singer a ON a.id = s.singer_id AND a.deleted = 0
                 WHERE s.id = ? AND s.deleted = 0 AND s.status = 1 AND a.status = 1
                """, Integer.class, songId);
        if (n == null || n == 0) throw new GlobalException(404, "作品已下架或尚未发布");
    }

    private void lock(long id) {
        var rows = db.queryForList(
                "SELECT id FROM comment WHERE id = ? AND deleted = 0 FOR UPDATE", id);
        if (rows.isEmpty()) throw new GlobalException(404, "评论不存在或已删除");
    }

    private Map<String, Object> state(long id, long me) {
        Map<String, Object> row = db.queryForMap("""
                SELECT like_count AS likeCount,
                       (SELECT COUNT(*) FROM comment_like
                         WHERE comment_id = ? AND user_id = ?) AS likedCount
                  FROM comment WHERE id = ?
                """, id, me, id);
        row.put("liked", ((Number) row.get("likedCount")).intValue() > 0);
        return row;
    }

    private void normalize(Map<String, Object> row, long me) {
        row.put("liked", ((Number) row.get("likedCount")).intValue() > 0);
        row.put("mine", me > 0 && ((Number) row.get("userId")).longValue() == me);
    }
}
