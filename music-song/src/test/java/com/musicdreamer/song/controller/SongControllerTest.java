package com.musicdreamer.song.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.song.cache.SongCache;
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
 * 作品接口：详情缓存、播放计数、审核与下架的权限。
 *
 * <p>重点测两件容易出事的地方：缓存命中后到底有没有绕过数据库，
 * 以及审核/下架这类管理动作有没有校验角色——后者是越权的高发区。</p>
 */
@DisplayName("作品服务：详情缓存 / 播放 / 审核权限")
class SongControllerTest {

    private FakeDb db;
    private FakeCache cache;
    private SongController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        db = new FakeDb();
        cache = new FakeCache();
        controller = new SongController(db, cache);
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void login(long userId, boolean admin) {
        request.addHeader("X-User-Id", String.valueOf(userId));
        request.addHeader("X-User-Role", admin ? "1" : "0");
    }

    // ---------- 详情与缓存 ----------

    @Test
    @DisplayName("缓存命中仍核对公开状态和版本，不读取完整详情")
    void detail_servesFromCache() {
        cache.songs.put(3L, new HashMap<>(Map.of("id", 3L, "songName", "缓存里的作品", "cacheVersion", "1:1")));

        Map<String, Object> data = data(controller.detail(3L));

        assertThat(data.get("songName")).isEqualTo("缓存里的作品");
        assertThat(db.sqls).hasSize(1);
        assertThat(db.sqls.get(0)).contains("cacheVersion");
        assertThat(data).doesNotContainKey("cacheVersion");
    }

    @Test
    @DisplayName("详情未命中时回源并写回缓存")
    void detail_loadsAndCachesOnMiss() {
        db.listResult = List.of(new HashMap<>(Map.of("id", 3L, "songName", "海边的第七天")));

        Map<String, Object> data = data(controller.detail(3L));

        assertThat(data.get("songName")).isEqualTo("海边的第七天");
        assertThat(cache.songs).containsKey(3L);
    }

    @Test
    @DisplayName("下架或未上架的作品返回 404，且不会被写进缓存")
    void detail_missingSongThrows404() {
        db.listResult = List.of();

        Throwable t = catchThrowable(() -> controller.detail(9L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(404);
        assertThat(cache.songs).doesNotContainKey(9L);
    }

    // ---------- 播放 ----------

    @Test
    @DisplayName("播放计数：作品不可播时返回 404")
    void play_rejectsUnplayable() {
        db.affected = 0;

        Throwable t = catchThrowable(() -> controller.play(9L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(404);
    }

    // ---------- 审核权限 ----------

    @Test
    @DisplayName("普通用户不能审核作品")
    void audit_requiresAdmin() {
        login(7, false);

        Throwable t = catchThrowable(() -> controller.audit(1L, 1, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
        assertThat(db.ran("UPDATE song SET status")).isFalse();
    }

    @Test
    @DisplayName("未登录不能审核作品")
    void audit_requiresLogin() {
        Throwable t = catchThrowable(() -> controller.audit(1L, 1, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("管理员审核通过后清掉该作品缓存")
    void audit_evictsCache() {
        login(1, true);
        cache.songs.put(1L, new HashMap<>(Map.of("id", 1L)));
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 7L, "song_name", "作品")));

        controller.audit(1L, 1, 1, "");

        assertThat(cache.songs).doesNotContainKey(1L);
        assertThat(db.ran("INSERT INTO review_event")).isTrue();
    }

    @Test
    @DisplayName("审核状态只接受 1（通过）和 3（驳回）")
    void audit_rejectsIllegalStatus() {
        login(1, true);

        Throwable t = catchThrowable(() -> controller.audit(1L, 2, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(db.ran("UPDATE song SET status")).isFalse();
    }

    // ---------- 撤回 ----------

    @Test
    @DisplayName("不能撤回别人的作品")
    void withdraw_deniesOtherUsersSong() {
        login(7, false);
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 9L)));

        Throwable t = catchThrowable(() -> controller.withdraw(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
        assertThat(db.ran("UPDATE song SET status=2")).isFalse();
    }

    // ---------- 缓存统计 ----------

    @Test
    @DisplayName("缓存统计接口也要管理员才能调")
    void cacheStats_requiresAdmin() {
        login(7, false);

        Throwable t = catchThrowable(() -> controller.cacheStats());

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
    }

    // ---------------- 作品列表 ----------------

    @Test
    @DisplayName("作品列表带 singerId 时按歌手过滤，不带则全站")
    void page_filtersBySingerId() {
        controller.page("", "latest", 1, 12, 7L);

        assertThat(db.lastListSql()).contains("s.singer_id=7");
        assertThat(db.lastListSql()).doesNotContain("s.singer_id=null");
    }

    @Test
    @DisplayName("不传 singerId 时不拼歌手条件，保持原有全站列表语义")
    void page_withoutSingerIdListsEverything() {
        controller.page("海", "popular", 1, 12, null);

        assertThat(db.lastListSql()).doesNotContain(" AND s.singer_id=");
        assertThat(db.lastListSql()).contains("s.play_count DESC");
    }

    @Test
    @DisplayName("创作者统计按状态分组，未入驻时返回 0 而不是报错")
    void myStats_returnsCountsByStatus() {
        login(7, false);
        db.listResult = List.of(new HashMap<>(Map.of(
                "total", 5, "pending", 1, "published", 3, "offline", 1, "rejected", 0, "playCount", 240)));

        Map<String, Object> data = data(controller.myStats());

        assertThat(data.get("published")).isEqualTo(3);
        assertThat(data.get("playCount")).isEqualTo(240);
        assertThat(db.ran("a.user_id=?")).isTrue();
    }

    // ---------------- 删除作品 ----------------

    @Test
    @DisplayName("不能删除别人的作品")
    void delete_deniesOtherUsersSong() {
        login(7, false);
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 9L, "status", 0)));

        Throwable t = catchThrowable(() -> controller.delete(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
        assertThat(db.ran("UPDATE song SET deleted=1")).isFalse();
    }

    @Test
    @DisplayName("已上架作品要先下架才能删除")
    void delete_publishedSongNeedsOfflineFirst() {
        login(7, false);
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 7L, "status", 1)));

        Throwable t = catchThrowable(() -> controller.delete(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(db.ran("UPDATE song SET deleted=1")).isFalse();
    }

    @Test
    @DisplayName("删除待审核作品：逻辑删除并清掉详情缓存")
    void delete_pendingSongEvictsCache() {
        login(7, false);
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 7L, "status", 0)));
        cache.songs.put(1L, new HashMap<>(Map.of("id", 1L)));

        controller.delete(1L);

        assertThat(db.ran("UPDATE song SET deleted=1")).isTrue();
        assertThat(cache.songs).doesNotContainKey(1L);
    }

    @Test
    @DisplayName("管理员可以直接删除已上架作品")
    void delete_adminCanRemovePublishedSong() {
        login(1, true);
        db.listResult = List.of(new HashMap<>(Map.of("user_id", 9L, "status", 1)));

        controller.delete(1L);

        assertThat(db.ran("UPDATE song SET deleted=1")).isTrue();
    }

    @Test
    void detail_rejectsCachedSongWhenSingerPending() {
        cache.songs.put(3L,new HashMap<>(Map.of("songName","旧公开内容","cacheVersion","1:1")));
        db.versions=List.of();
        assertThat(catchThrowable(()->controller.detail(3L))).isInstanceOf(GlobalException.class);
    }

    @Test
    void detail_doesNotReuseEarlierSubmission() {
        cache.songs.put(3L,new HashMap<>(Map.of("songName","旧版","cacheVersion","1:1")));
        db.versions=List.of(Map.of("cacheVersion","2:2"));
        db.listResult=List.of(new HashMap<>(Map.of("songName","新版","cacheVersion","2:2")));
        assertThat(data(controller.detail(3L)).get("songName")).isEqualTo("新版");
        assertThat(data(controller.detail(3L))).doesNotContainKey("cacheVersion");
    }

    @Test
    void play_recordsDailyCountButNotPersonalHistory() {
        controller.play(3L);
        assertThat(db.ran("INSERT INTO song_play_daily")).isTrue();
        assertThat(db.ran("play_history")).isFalse();
    }

    // ---------- 测试辅助 ----------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(R<?> result) {
        return (Map<String, Object>) result.getData();
    }

    /** 用 Map 顶替 Redis 的作品缓存，能断言「有没有写过 / 清过」。 */
    static class FakeCache extends SongCache {
        final Map<Long, Map<String, Object>> songs = new LinkedHashMap<>();

        FakeCache() {
            super(null, null);
        }

        @Override
        public Map<String, Object> get(long songId) {
            return songs.get(songId);
        }

        @Override
        public void put(long songId, Map<String, Object> song) {
            songs.put(songId, new HashMap<>(song));
        }

        @Override
        public void evict(long songId) {
            songs.remove(songId);
        }
    }

    /** 可控的 JdbcTemplate 替身。 */
    static class FakeDb extends JdbcTemplate {
        final List<String> sqls = new ArrayList<>();
        final List<String> listSqls = new ArrayList<>();
        final List<Object[]> args = new ArrayList<>();
        List<Map<String, Object>> listResult = new ArrayList<>();
        List<Map<String,Object>> versions=List.of(Map.of("cacheVersion","1:1"));
        long countResult = 0;
        int affected = 1;

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... a) {
            sqls.add(sql);
            listSqls.add(sql);
            args.add(a == null ? new Object[0] : a);
            return sql.startsWith("SELECT CONCAT")?versions:listResult;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T queryForObject(String sql, Class<T> type, Object... a) {
            sqls.add(sql);
            args.add(a == null ? new Object[0] : a);
            if (type == Long.class) return (T) Long.valueOf(countResult);
            if (type == Integer.class) return (T) Integer.valueOf((int) countResult);
            return null;
        }

        @Override
        public int update(String sql, Object... a) {
            sqls.add(sql);
            args.add(a == null ? new Object[0] : a);
            return affected;
        }

        boolean ran(String fragment) {
            return sqls.stream().anyMatch(sql -> sql.contains(fragment));
        }

        String lastListSql() {
            return listSqls.get(listSqls.size() - 1);
        }
    }
}
