package com.musicdreamer.song.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 发现能力：聚合搜索、每日推荐、排行榜。
 *
 * <p>这三个接口都在 {@link DiscoveryController} 里，逻辑集中在「怎么排序」和「怎么去重」，
 * 没有跨服务调用，正好用可控的 JdbcTemplate 替身直接测行为，不需要起 MySQL。</p>
 */
@DisplayName("发现服务：搜索 / 推荐 / 排行榜")
class DiscoveryControllerTest {

    private FakeDb db;
    private DiscoveryController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        db = new FakeDb();
        controller = new DiscoveryController(db);
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ---------- 搜索 ----------

    @Test
    @DisplayName("空关键词直接返回三组空结果，不查库")
    void search_emptyKeywordShortCircuits() {
        Map<String, Object> data = data(controller.search("   ", 6));

        assertThat(data.get("songs")).isEqualTo(List.of());
        assertThat(data.get("singers")).isEqualTo(List.of());
        assertThat(data.get("playlists")).isEqualTo(List.of());
        assertThat(db.sqls).isEmpty();
    }

    @Test
    @DisplayName("关键词超过 50 字直接拒绝")
    void search_rejectsOverlongKeyword() {
        Throwable t = catchThrowable(() -> controller.search("歌".repeat(51), 6));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(db.sqls).isEmpty();
    }

    @Test
    @DisplayName("三组结果都查，且歌曲按「名称完全匹配优先」排序")
    void search_queriesThreeGroupsWithExactMatchFirst() {
        controller.search("海", 6);

        assertThat(db.sqls).hasSize(3);
        assertThat(db.sqls.get(0)).contains("ORDER BY (s.song_name = ?) DESC");
        // 参数顺序：两个 LIKE、一个完全匹配、一个 limit
        assertThat(db.argsOf("ORDER BY (s.song_name = ?) DESC")).containsExactly("%海%", "%海%", "海", 6);
    }

    @Test
    @DisplayName("limit 超过 20 会被夹到 20，小于 1 会被抬到 1")
    void search_clampsLimit() {
        controller.search("海", 500);
        assertThat(db.argsOf("ORDER BY (s.song_name = ?) DESC")[3]).isEqualTo(20);

        db.reset();
        controller.search("海", 0);
        assertThat(db.argsOf("ORDER BY (s.song_name = ?) DESC")[3]).isEqualTo(1);
    }

    // ---------- 每日推荐 ----------

    @Test
    @DisplayName("未登录时走热门策略，并标注 strategy=hot")
    void daily_anonymousFallsBackToHot() {
        db.listResult = List.of(row(1L));

        Map<String, Object> data = data(controller.daily(5));

        assertThat(data.get("strategy")).isEqualTo("hot");
        assertThat(records(data)).hasSize(1);
        assertThat(records(data).get(0).get("reason")).isEqualTo("今日热门");
    }

    @Test
    @DisplayName("有播放记录时按常听歌手推荐，理由带上歌手名")
    void daily_personalizedFromHistory() {
        request.addHeader("X-User-Id", "7");
        request.addHeader("X-User-Role", "0");
        db.stub("FROM play_history h", List.of(Map.of("singerId", 3L, "singerName", "林夏", "hits", 9L)));
        db.listResult = List.of(row(11L));

        Map<String, Object> data = data(controller.daily(5));

        assertThat(data.get("strategy")).isEqualTo("personalized");
        assertThat(records(data).get(0).get("reason")).isEqualTo("因为你常听 林夏");
    }

    @Test
    @DisplayName("推荐结果按 id 去重，同一个作品只会出现一次")
    void daily_dedupesById() {
        db.listResult = List.of(row(1L), row(1L), row(2L));

        Map<String, Object> data = data(controller.daily(10));

        assertThat(records(data)).hasSize(2);
    }

    // ---------- 排行榜 ----------

    @Test
    @DisplayName("不支持的榜单类型返回 400")
    void ranking_rejectsUnknownType() {
        Throwable t = catchThrowable(() -> controller.ranking("month", 10));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(db.sqls).isEmpty();
    }

    @Test
    @DisplayName("周榜按近 7 天播放次数排序，并给每行补上名次")
    void ranking_weekAddsRank() {
        db.listResult = List.of(row(1L), row(2L), row(3L));

        Map<String, Object> data = data(controller.ranking("week", 10));

        assertThat(data.get("type")).isEqualTo("week");
        assertThat(records(data).get(0).get("rank")).isEqualTo(1);
        assertThat(records(data).get(2).get("rank")).isEqualTo(3);
        assertThat(db.sqls.get(0)).contains("INTERVAL 6 DAY").contains("song_play_daily").doesNotContain("play_history").contains("ORDER BY weekPlays DESC").contains("SUM(h.plays)");
    }

    @Test
    @DisplayName("飙升榜比较近 7 天与上一个 7 天，窗口是 14 天")
    void ranking_risingComparesTwoWindows() {
        db.listResult = List.of(row(1L));

        controller.ranking("rising", 10);

        assertThat(db.sqls.get(0))
                .contains("INTERVAL 13 DAY").contains("song_play_daily")
                .contains("prevPlays")
                .contains("HAVING weekPlays > 0")
                .contains("ORDER BY (weekPlays - prevPlays) DESC");
    }

    @Test
    @DisplayName("榜单 size 超过 50 会被夹到 50")
    void ranking_clampsSize() {
        controller.ranking("new", 999);

        assertThat(db.argsOf("ORDER BY s.create_time DESC")[0]).isEqualTo(50);
    }

    @Test
    @DisplayName("新歌榜与热榜都只统计已上架且歌手正常的作品")
    void ranking_onlyCountsLiveSongs() {
        controller.ranking("new", 5);
        controller.ranking("hot", 5);

        assertThat(db.sqls).hasSize(2);
        db.sqls.forEach(sql -> assertThat(sql)
                .contains("s.deleted = 0 AND s.status = 1 AND a.status = 1"));
    }

    // ---------- 测试辅助 ----------

    private static Map<String, Object> row(long id) {
        Map<String, Object> r = new HashMap<>();
        r.put("id", id);
        r.put("songName", "作品" + id);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(R<?> result) {
        return (Map<String, Object>) result.getData();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> records(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("records");
    }

    /** 按 SQL 片段路由预设结果的可控 JdbcTemplate。 */
    static class FakeDb extends JdbcTemplate {
        final List<String> sqls = new ArrayList<>();
        final List<Object[]> args = new ArrayList<>();
        final Map<String, Object> stubs = new LinkedHashMap<>();
        List<Map<String, Object>> listResult = new ArrayList<>();

        FakeDb stub(String fragment, Object value) {
            stubs.put(fragment, value);
            return this;
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... a) {
            sqls.add(sql);
            args.add(a == null ? new Object[0] : a);
            for (var e : stubs.entrySet()) {
                if (sql.contains(e.getKey())) return (List<Map<String, Object>>) e.getValue();
            }
            return listResult;
        }

        /** 单参数重载：推荐接口的热门/新歌兜底就是这种调用，不覆盖会走到 JdbcTemplate 实现里去要 DataSource。 */
        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            return queryForList(sql, new Object[0]);
        }

        void reset() {
            sqls.clear();
            args.clear();
        }

        Object[] argsOf(String fragment) {
            for (int i = 0; i < sqls.size(); i++) {
                if (sqls.get(i).contains(fragment)) return args.get(i);
            }
            throw new AssertionError("没有执行包含「" + fragment + "」的 SQL；实际：" + sqls);
        }
    }
}
