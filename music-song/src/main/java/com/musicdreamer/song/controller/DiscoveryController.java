package com.musicdreamer.song.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.util.RequestUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发现能力：聚合搜索 + 每日推荐。
 *
 * <p>两项能力都放在歌曲服务里，是因为它们最终的产出都是「可播放的歌曲」，
 * 而歌曲、歌手、歌单在同一个库里，直接 JOIN 比跨服务聚合更省一次网络往返。
 * 代价是服务边界被放宽了一格——二期数据量上来后应迁到独立搜索服务 + ES。</p>
 */
@RestController
@RequestMapping("/song")
@RequiredArgsConstructor
public class DiscoveryController {

    private final JdbcTemplate db;

    /** 只取「已上架且歌手正常」的作品，字段与 SongController 的 PUBLIC 保持一致。 */
    private static final String LIVE_SONG = """
            SELECT s.id, s.song_name AS songName, a.singer_name AS singerName, s.duration,
                   s.play_count AS playCount,
                   CONCAT('/file/song/', s.id, '/audio') AS audioUrl,
                   IF(s.cover_file_id IS NULL, NULL, CONCAT('/file/song/', s.id, '/cover')) AS coverUrl
              FROM song s
              JOIN singer a ON a.id = s.singer_id AND a.deleted = 0
             WHERE s.deleted = 0 AND s.status = 1 AND a.status = 1
            """;

    /**
     * 聚合搜索：一次请求返回歌曲、音乐人、歌单三组结果。
     * 命中「完全相等」的排在前面，其余按热度与新旧排列。
     */
    @GetMapping("/search")
    public R<?> search(@RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "6") int limit) {
        String key = q == null ? "" : q.trim();
        if (key.length() > 50) throw new GlobalException(400, "关键词过长");
        int n = Math.min(20, Math.max(1, limit));
        if (key.isEmpty()) {
            return R.ok(Map.of("keyword", "", "songs", List.of(), "singers", List.of(), "playlists", List.of()));
        }
        String like = "%" + key + "%";

        List<Map<String, Object>> songs = db.queryForList(
                LIVE_SONG + " AND (s.song_name LIKE ? OR a.singer_name LIKE ?)"
                        + " ORDER BY (s.song_name = ?) DESC, s.play_count DESC, s.id DESC LIMIT ?",
                like, like, key, n);

        List<Map<String, Object>> singers = db.queryForList("""
                SELECT a.id, a.singer_name AS singerName, a.introduction,
                       (SELECT COUNT(*) FROM song s
                         WHERE s.singer_id = a.id AND s.deleted = 0 AND s.status = 1) AS songCount
                  FROM singer a
                 WHERE a.deleted = 0 AND a.status = 1 AND a.singer_name LIKE ?
                 ORDER BY (a.singer_name = ?) DESC, songCount DESC, a.id ASC LIMIT ?
                """, like, key, n);

        List<Map<String, Object>> playlists = db.queryForList("""
                SELECT p.id, p.playlist_name AS playlistName, p.description,
                       p.play_count AS playCount, u.nickname AS ownerName,
                       (SELECT COUNT(*) FROM playlist_song ps
                         WHERE ps.playlist_id = p.id AND ps.deleted = 0) AS songCount
                  FROM playlist p
                  LEFT JOIN sys_user u ON u.id = p.user_id AND u.deleted = 0
                 WHERE p.deleted = 0 AND p.visibility = 1 AND p.playlist_name LIKE ?
                 ORDER BY (p.playlist_name = ?) DESC, p.play_count DESC, p.id DESC LIMIT ?
                """, like, key, n);

        return R.ok(Map.of("keyword", key, "songs", songs, "singers", singers, "playlists", playlists));
    }

    /**
     * 每日推荐。
     *
     * <p>策略是三段式，越靠前越个性化：</p>
     * <ol>
     *   <li>近 30 天常听歌手的「没听过的作品」——解释为「因为你常听 X」；</li>
     *   <li>全站热门补齐——解释为「今日热门」；</li>
     *   <li>仍未满额时补最新作品——解释为「新歌速递」。</li>
     * </ol>
     * 未登录或没有播放记录时直接走热门，返回 strategy=hot，前端据此换副标题。
     */
    @GetMapping("/recommend/daily")
    public R<?> daily(@RequestParam(defaultValue = "10") int size) {
        int n = Math.min(24, Math.max(1, size));
        long me = RequestUser.idOrZero();
        Map<Long, Map<String, Object>> picked = new LinkedHashMap<>();

        if (me > 0) {
            List<Map<String, Object>> topSingers = db.queryForList("""
                    SELECT s.singer_id AS singerId, a.singer_name AS singerName, COUNT(*) AS hits
                      FROM play_history h
                      JOIN song s ON s.id = h.song_id
                      JOIN singer a ON a.id = s.singer_id
                     WHERE h.user_id = ? AND h.deleted = 0
                       AND h.play_time > DATE_SUB(NOW(), INTERVAL 30 DAY)
                     GROUP BY s.singer_id, a.singer_name
                     ORDER BY hits DESC, s.singer_id ASC LIMIT 3
                    """, me);
            for (Map<String, Object> row : topSingers) {
                long singerId = ((Number) row.get("singerId")).longValue();
                String name = String.valueOf(row.get("singerName"));
                collect(picked, db.queryForList(
                        LIVE_SONG + " AND s.singer_id = ?"
                                + " AND s.id NOT IN (SELECT song_id FROM play_history WHERE user_id = ? AND deleted = 0)"
                                + " ORDER BY s.play_count DESC, s.id DESC LIMIT ?",
                        singerId, me, 3), "因为你常听 " + name, n);
            }
        }

        String strategy = picked.isEmpty() ? "hot" : "personalized";
        if (picked.size() < n) {
            collect(picked, db.queryForList(
                    LIVE_SONG + " ORDER BY s.play_count DESC, s.id DESC LIMIT 60"), "今日热门", n);
        }
        if (picked.size() < n) {
            collect(picked, db.queryForList(
                    LIVE_SONG + " ORDER BY s.id DESC LIMIT 60"), "新歌速递", n);
        }

        return R.ok(Map.of("records", new ArrayList<>(picked.values()), "strategy", strategy));
    }

    /**
     * 排行榜：周榜 / 飙升榜 / 新歌榜 / 热榜。
     *
     * <p>四类榜单共用同一套返回结构，只是排序依据不同：</p>
     * <ul>
     *   <li><b>week</b> 含当天的近 7 个自然日播放次数；</li>
     *   <li><b>rising</b> 近 7 天比上一个 7 天多出来的播放量——真正的「飙升」，
     *       新歌因为上一周数据为 0 天然占优，正好补上周榜里「老歌霸榜」的问题；</li>
     *   <li><b>new</b> 按上架时间倒序；</li>
     *   <li><b>hot</b> 按累计播放量，冷启动期没有播放记录时的兜底。</li>
     * </ul>
     *
     * <p>都只统计「已上架且歌手正常」的作品，与详情页口径保持一致，
     * 否则榜单里点进去会出现 404。</p>
     */
    @GetMapping("/public/ranking")
    public R<?> ranking(@RequestParam(defaultValue = "week") String type,
                        @RequestParam(defaultValue = "10") int size) {
        int n = Math.min(50, Math.max(1, size));
        String kind = type == null || type.isBlank() ? "week" : type.trim().toLowerCase();
        List<Map<String, Object>> rows = switch (kind) {
            case "week" -> db.queryForList(WEEK_RANK_SQL, n);
            case "rising" -> db.queryForList(RISING_RANK_SQL, n);
            case "new" -> db.queryForList(LIVE_SONG + " ORDER BY s.create_time DESC, s.id DESC LIMIT ?", n);
            case "hot" -> db.queryForList(LIVE_SONG + " ORDER BY s.play_count DESC, s.id DESC LIMIT ?", n);
            default -> throw new GlobalException(400, "榜单类型仅支持 week / rising / new / hot");
        };
        List<Map<String, Object>> records = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = new LinkedHashMap<>(rows.get(i));
            row.put("rank", i + 1);
            records.add(row);
        }
        return R.ok(Map.of("type", kind, "records", records, "size", records.size()));
    }

    /** 周榜：近 7 天被播放的次数，同分时按累计播放量、新的作品优先。 */
    private static final String WEEK_RANK_SQL = """
            SELECT s.id, s.song_name AS songName, a.singer_name AS singerName, s.duration,
                   s.play_count AS playCount, SUM(h.plays) AS weekPlays,
                   CONCAT('/file/song/', s.id, '/audio') AS audioUrl,
                   IF(s.cover_file_id IS NULL, NULL, CONCAT('/file/song/', s.id, '/cover')) AS coverUrl
              FROM song_play_daily h
              JOIN song s ON s.id = h.song_id AND s.deleted = 0 AND s.status = 1
              JOIN singer a ON a.id = s.singer_id AND a.deleted = 0 AND a.status = 1
             WHERE h.play_date >= DATE_SUB(CURRENT_DATE(), INTERVAL 6 DAY)
             GROUP BY s.id, s.song_name, a.singer_name, s.duration, s.play_count, s.cover_file_id
             ORDER BY weekPlays DESC, s.play_count DESC, s.id DESC
             LIMIT ?
            """;

    /** 飙升榜：近 7 个自然日播放量减去前 7 个自然日的播放量，取增量最大的。 */
    private static final String RISING_RANK_SQL = """
            SELECT s.id, s.song_name AS songName, a.singer_name AS singerName, s.duration,
                   s.play_count AS playCount,
                   SUM(CASE WHEN h.play_date >= DATE_SUB(CURRENT_DATE(), INTERVAL 6 DAY) THEN h.plays ELSE 0 END) AS weekPlays,
                   SUM(CASE WHEN h.play_date < DATE_SUB(CURRENT_DATE(), INTERVAL 6 DAY) THEN h.plays ELSE 0 END) AS prevPlays,
                   CONCAT('/file/song/', s.id, '/audio') AS audioUrl,
                   IF(s.cover_file_id IS NULL, NULL, CONCAT('/file/song/', s.id, '/cover')) AS coverUrl
              FROM song_play_daily h
              JOIN song s ON s.id = h.song_id AND s.deleted = 0 AND s.status = 1
              JOIN singer a ON a.id = s.singer_id AND a.deleted = 0 AND a.status = 1
             WHERE h.play_date >= DATE_SUB(CURRENT_DATE(), INTERVAL 13 DAY)
             GROUP BY s.id, s.song_name, a.singer_name, s.duration, s.play_count, s.cover_file_id
            HAVING weekPlays > 0
             ORDER BY (weekPlays - prevPlays) DESC, weekPlays DESC, s.id DESC
             LIMIT ?
            """;

    /** 按 id 去重后追加，并给每条打上「为什么推它」的理由。 */
    private void collect(Map<Long, Map<String, Object>> picked,
                         List<Map<String, Object>> rows, String reason, int limit) {
        for (Map<String, Object> row : rows) {
            if (picked.size() >= limit) return;
            long id = ((Number) row.get("id")).longValue();
            if (picked.containsKey(id)) continue;
            Map<String, Object> item = new LinkedHashMap<>(row);
            item.put("reason", reason);
            picked.put(id, item);
        }
    }
}
