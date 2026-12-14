package com.musicdreamer.comment.controller;

import com.musicdreamer.comment.cache.CommentCountCache;
import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 评论服务的单元测试。
 *
 * <p>不启动 Spring 容器、不连 MySQL：把 {@link JdbcTemplate} 换成可按 SQL 片段
 * 路由预设结果的子类，因此可以在任何机器上离线跑通，也不需要 Nacos 与 Redis。</p>
 *
 * <p>身份通过 {@code X-User-*} 请求头模拟 —— 生产环境里这两个头由网关验签后写入，
 * 下游只信任它们，所以测试也从同一入口注入，不绕过鉴权语义。</p>
 */
@DisplayName("评论服务：发表 / 点赞 / 删除 / 计数")
class CommentControllerTest {

    private FakeDb db;
    private FakeCountCache cache;
    private CommentController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        db = new FakeDb();
        cache = new FakeCountCache();
        controller = new CommentController(db, cache);
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void login(long userId) {
        request.addHeader("X-User-Id", String.valueOf(userId));
        request.addHeader("X-User-Role", "0");
    }

    // ---------- 列表 ----------

    @Test
    @DisplayName("未登录也能看列表，且不会把别人点过赞当成自己点的")
    void list_isPublicForAnonymous() {
        db.stub("FROM song", 1).stub("FROM comment WHERE song_id", 1L);
        db.listResult = List.of(new HashMap<>(Map.of(
                "id", 10L, "userId", 9L, "content", "好听",
                "likeCount", 2, "likedCount", 0L)));

        Map<String, Object> data = data(controller.list(1L, 1, 10));

        assertThat(data.get("total")).isEqualTo(1L);
        Map<String, Object> row = firstRecord(data);
        assertThat(row.get("liked")).isEqualTo(false);
        assertThat(row.get("mine")).isEqualTo(false);
    }

    @Test
    @DisplayName("页码与页大小越界会被夹到合法范围")
    void list_clampsPagingParameters() {
        db.stub("FROM song", 1).stub("FROM comment WHERE song_id", 0L);

        controller.list(1L, 0, 999);

        // 参数顺序：本人 id、歌曲 id、limit、offset
        assertThat(db.argsOf("ORDER BY c.id DESC")).containsExactly(0L, 1L, 50, 0);
    }

    // ---------- 发表 ----------

    @Test
    @DisplayName("未登录不能发评论")
    void publish_rejectsAnonymous() {
        Throwable t = catchThrowable(() -> controller.publish(1L, new CommentController.Form("好听")));

        assertThat(t).isInstanceOf(GlobalException.class);
        assertThat(codeOf(t)).isEqualTo(401);
        assertThat(db.ran("INSERT INTO comment")).isFalse();
    }

    @Test
    @DisplayName("空白内容被拒，且不触碰数据库")
    void publish_rejectsBlankContent() {
        login(7);

        Throwable t = catchThrowable(() -> controller.publish(1L, new CommentController.Form("   ")));

        assertThat(codeOf(t)).isEqualTo(400);
        assertThat(db.ran("INSERT INTO comment")).isFalse();
    }

    @Test
    @DisplayName("超过 500 字被拒")
    void publish_rejectsOverlongContent() {
        login(7);

        Throwable t = catchThrowable(() -> controller.publish(1L, new CommentController.Form("歌".repeat(501))));

        assertThat(codeOf(t)).isEqualTo(400);
        assertThat(db.ran("INSERT INTO comment")).isFalse();
    }

    @Test
    @DisplayName("1 分钟内第 6 条评论被限流")
    void publish_blocksWhenRateLimited() {
        login(7);
        db.stub("FROM song", 1).stub("FROM comment", 5);

        Throwable t = catchThrowable(() -> controller.publish(1L, new CommentController.Form("好听")));

        assertThat(codeOf(t)).isEqualTo(429);
        assertThat(db.ran("INSERT INTO comment")).isFalse();
    }

    @Test
    @DisplayName("已下架作品不能评论")
    void publish_rejectsOfflineSong() {
        login(7);
        db.stub("FROM song", 0);

        Throwable t = catchThrowable(() -> controller.publish(1L, new CommentController.Form("好听")));

        assertThat(codeOf(t)).isEqualTo(404);
        assertThat(db.ran("INSERT INTO comment")).isFalse();
    }

    // ---------- 删除 ----------

    @Test
    @DisplayName("不能删别人的评论")
    void remove_deniesOtherUsersComment() {
        login(7);
        db.listResult = List.of(Map.of("user_id", 9L));

        Throwable t = catchThrowable(() -> controller.remove(10L));

        assertThat(codeOf(t)).isEqualTo(403);
        assertThat(db.ran("SET deleted = 1")).isFalse();
    }

    @Test
    @DisplayName("本人可以删自己的评论，走逻辑删除")
    void remove_allowsOwner() {
        login(7);
        db.listResult = List.of(Map.of("user_id", 7L));

        controller.remove(10L);

        assertThat(db.ran("SET deleted = 1")).isTrue();
    }

    // ---------- 点赞 ----------

    @Test
    @DisplayName("首次点赞才累加计数")
    void like_incrementsOnlyOnFirstInsert() {
        login(7);
        db.listResult = List.of(Map.of("id", 10L));
        db.affected = 1;
        db.mapResult = new HashMap<>(Map.of("likeCount", 1, "likedCount", 1L));

        controller.like(10L);

        assertThat(db.ran("like_count = like_count + 1")).isTrue();
    }

    @Test
    @DisplayName("重复点赞不会重复加计数")
    void like_ignoresDuplicateInsert() {
        login(7);
        db.listResult = List.of(Map.of("id", 10L));
        db.affected = 0;
        db.mapResult = new HashMap<>(Map.of("likeCount", 1, "likedCount", 1L));

        controller.like(10L);

        assertThat(db.ran("like_count = like_count + 1")).isFalse();
    }

    @Test
    @DisplayName("取消点赞不会把计数减成负数")
    void unlike_neverGoesNegative() {
        login(7);
        db.listResult = List.of(Map.of("id", 10L));
        db.affected = 0;
        db.mapResult = new HashMap<>(Map.of("likeCount", 0, "likedCount", 0L));

        controller.unlike(10L);

        assertThat(db.ran("GREATEST")).isFalse();
    }

    // ---------- 批量计数 ----------

    @Test
    @DisplayName("批量取数会去重、丢掉非法 id，并限制单次上限")
    void counts_dedupesAndCapsBatch() {
        List<Long> ids = new ArrayList<>(List.of(3L, 1L, 3L, 0L));
        ids.add(null);
        LongStream.rangeClosed(1, 300).forEach(ids::add);

        controller.counts(new CommentController.Ids(ids));

        Object[] sent = db.argsOf("GROUP BY song_id");
        assertThat(sent).hasSize(200);
        assertThat(sent).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("空入参直接返回，不查库")
    void counts_shortCircuitsOnEmptyInput() {
        Map<String, Object> data = data(controller.counts(null));

        assertThat(data.get("counts")).isEqualTo(Map.of());
        assertThat(db.ran("GROUP BY song_id")).isFalse();
    }

    @Test
    @DisplayName("批量取数把歌曲 id 映射成评论数，没评论的不出现在结果里")
    void counts_mapsSongIdToTotal() {
        db.listResult = List.of(
                Map.of("songId", 12L, "n", 3L),
                Map.of("songId", 15L, "n", 1L));

        Map<String, Object> data = data(controller.counts(new CommentController.Ids(List.of(12L, 15L, 20L))));

        assertThat(asCounts(data)).containsEntry("12", 3L).containsEntry("15", 1L).doesNotContainKey("20");
    }

    // ---------- 评论数缓存 ----------

    @Test
    @DisplayName("评论数命中缓存时不再查库")
    void count_usesCacheOnHit() {
        cache.counts.put(1L, 7L);

        Map<String, Object> data = data(controller.count(1L));

        assertThat(data.get("count")).isEqualTo(7L);
        assertThat(db.ran("COUNT(*) FROM comment WHERE song_id")).isFalse();
    }

    @Test
    @DisplayName("评论数未命中时回源并写回缓存")
    void count_writesBackOnMiss() {
        db.stub("COUNT(*) FROM comment", 4L);

        Map<String, Object> data = data(controller.count(1L));

        assertThat(data.get("count")).isEqualTo(4L);
        assertThat(cache.counts).containsEntry(1L, 4L);
    }

    @Test
    @DisplayName("发评论后立刻清掉该作品的评论数缓存")
    void publish_evictsCountCache() {
        login(7);
        cache.counts.put(1L, 0L);
        db.stub("FROM song", 1).stub("FROM comment", 0);

        controller.publish(1L, new CommentController.Form("好听"));

        assertThat(cache.counts).doesNotContainKey(1L);
    }

    @Test
    @DisplayName("批量取数只对未命中的打库，「0 条」也走缓存")
    void counts_onlyQueriesMissing() {
        cache.counts.put(12L, 3L);
        cache.counts.put(15L, 0L);
        db.listResult = List.of();

        Map<String, Object> data = data(controller.counts(new CommentController.Ids(List.of(12L, 15L, 20L))));

        assertThat(asCounts(data)).containsEntry("12", 3L).doesNotContainKey("15");
        assertThat(db.argsOf("GROUP BY song_id")).containsExactly(20L);
    }

    // ---------- 测试辅助 ----------

    private static int codeOf(Throwable t) {
        assertThat(t).isInstanceOf(GlobalException.class);
        return ((GlobalException) t).getCode();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(R<?> result) {
        return (Map<String, Object>) result.getData();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstRecord(Map<String, Object> data) {
        return ((List<Map<String, Object>>) data.get("records")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> asCounts(Map<String, Object> data) {
        return (Map<String, Long>) data.get("counts");
    }

    /**
     * 可控的评论数缓存：用一个 Map 顶替 Redis。
     *
     * <p>传 null 给父类构造器是安全的——这里把所有访问 Redis 的方法都覆盖掉了，
     * 测试因此不依赖真实 Redis，也能断言「有没有清缓存」。</p>
     */
    static class FakeCountCache extends CommentCountCache {
        final Map<Long, Long> counts = new LinkedHashMap<>();

        FakeCountCache() {
            super(null);
        }

        @Override
        public Long get(long songId) {
            return counts.get(songId);
        }

        @Override
        public void put(long songId, long count) {
            counts.put(songId, count);
        }

        @Override
        public void evict(long songId) {
            counts.remove(songId);
        }
    }

    /**
     * 可控的 JdbcTemplate 替身。
     *
     * <p>按 SQL 片段返回预设值，并记录每次调用的 SQL 与参数，便于断言「有没有执行某条 SQL」
     * 和「传进去的参数是什么」—— 这正是评论服务最要紧的两件事：不能重复计数、
     * 不能把越界的分页参数带进数据库。</p>
     */
    static class FakeDb extends JdbcTemplate {

        private final Map<String, Object> scalars = new LinkedHashMap<>();
        private final List<String> sqls = new ArrayList<>();
        private final List<Object[]> argsSeen = new ArrayList<>();

        List<Map<String, Object>> listResult = new ArrayList<>();
        Map<String, Object> mapResult = new HashMap<>();
        int affected = 1;

        /** 当 SQL 里包含 fragment 时，queryForObject 返回 value。按注册顺序匹配。 */
        FakeDb stub(String fragment, Object value) {
            scalars.put(fragment, value);
            return this;
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            capture(sql, args);
            return listResult;
        }

        @SuppressWarnings("unchecked")
        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            capture(sql, args);
            for (var e : scalars.entrySet()) {
                if (sql.contains(e.getKey())) return (T) e.getValue();
            }
            return null;
        }

        @Override
        public Map<String, Object> queryForMap(String sql, Object... args) {
            capture(sql, args);
            return mapResult;
        }

        @Override
        public int update(String sql, Object... args) {
            capture(sql, args);
            return affected;
        }

        @Override
        public int update(PreparedStatementCreator psc, KeyHolder keyHolder) {
            capture("INSERT INTO comment", new Object[0]);
            // 真实驱动会把自增主键回填到 keyHolder，这里补上一个，否则控制器取 id 会 NPE。
            if (keyHolder instanceof org.springframework.jdbc.support.GeneratedKeyHolder generated) {
                generated.getKeyList().add(new HashMap<>(Map.of("GENERATED_KEY", 1L)));
            }
            return affected;
        }

        private void capture(String sql, Object[] args) {
            sqls.add(sql);
            argsSeen.add(args == null ? new Object[0] : args);
        }

        /** 是否执行过包含该片段的 SQL。 */
        boolean ran(String fragment) {
            return sqls.stream().anyMatch(sql -> sql.contains(fragment));
        }

        /** 取出包含该片段的第一条 SQL 的入参，找不到就报错并列出实际执行过的 SQL。 */
        Object[] argsOf(String fragment) {
            for (int i = 0; i < sqls.size(); i++) {
                if (sqls.get(i).contains(fragment)) return argsSeen.get(i);
            }
            throw new AssertionError("没有执行包含「" + fragment + "」的 SQL；实际执行过：" + sqls);
        }
    }
}
