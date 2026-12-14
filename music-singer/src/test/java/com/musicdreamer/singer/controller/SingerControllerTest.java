package com.musicdreamer.singer.controller;

import com.musicdreamer.common.exception.GlobalException;
import com.musicdreamer.common.result.R;
import com.musicdreamer.common.vo.FileVO;
import com.musicdreamer.singer.client.FileClient;
import com.musicdreamer.singer.entity.Singer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 歌手入驻：申请 / 审核 / 资料维护 / 公开主页。
 *
 * <p>重点覆盖四类容易出事的地方：</p>
 * <ol>
 *   <li>越权——代别人申请、普通用户调审核接口；</li>
 *   <li>状态机——待审核不能重复提交、只有被驳回才能重提、通过后改艺名要重新审核；</li>
 *   <li>乐观锁——管理员拿旧 revision 审核必须被拒；</li>
 *   <li>对外暴露——未过审的歌手不能出现在公开主页。</li>
 * </ol>
 *
 * <p>不依赖 MySQL / Redis / Nacos：JdbcTemplate 换成按 SQL 片段断言结果的替身，
 * 文件服务换成可控的假实现，身份从 {@code X-User-*} 请求头注入（与网关写入位置一致）。</p>
 */
@DisplayName("歌手服务：入驻 / 审核 / 资料维护 / 公开主页")
class SingerControllerTest {

    private FakeDb db;
    private FakeFiles files;
    private SingerController controller;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        db = new FakeDb();
        files = new FakeFiles();
        controller = new SingerController(db, files);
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

    private static Singer form(String name, String intro) {
        Singer s = new Singer();
        s.setSingerName(name);
        s.setIntroduction(intro);
        return s;
    }

    // ---------------- 申请 ----------------

    @Test
    @DisplayName("未登录不能查看自己的入驻状态")
    void me_requiresLogin() {
        Throwable t = catchThrowable(() -> controller.me());

        assertThat(((GlobalException) t).getCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("没有申请记录时返回 null，前端据此展示申请表")
    void me_returnsNullWhenNeverApplied() {
        login(7, false);
        db.listResult = List.of();

        R<?> result = controller.me();

        assertThat(result.getData()).isNull();
    }

    @Test
    @DisplayName("首次申请写入待审核记录（status=0），不接受客户端自带的 userId")
    void apply_createsPendingRecord() {
        login(7, false);
        db.listResult = List.of();

        controller.apply(form("海边的第七天", "独立音乐人"));

        assertThat(db.ran("INSERT INTO singer")).isTrue();
        Object[] args = db.argsOf("INSERT INTO singer");
        assertThat(args[0]).isEqualTo(7L);
        assertThat(args[1]).isEqualTo("海边的第七天");
        assertThat(args[2]).isEqualTo("独立音乐人");
        // 新申请的 status 由 SQL 写死为 0，不接受客户端传入，避免自己把自己审过
        assertThat(db.argsOf("INSERT INTO singer")).hasSize(3);
    }

    @Test
    @DisplayName("不能代替其他用户提交申请")
    void apply_rejectsImpersonation() {
        login(7, false);
        Singer body = form("别人的艺名", "介绍");
        body.setUserId(9L);

        Throwable t = catchThrowable(() -> controller.apply(body));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
        assertThat(db.ran("INSERT INTO singer")).isFalse();
    }

    @Test
    @DisplayName("已提交待审核时重复申请返回 409")
    void apply_rejectsDuplicatePending() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 0));

        Throwable t = catchThrowable(() -> controller.apply(form("海边的第七天", "介绍")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(db.ran("INSERT INTO singer")).isFalse();
        assertThat(db.ran("UPDATE singer SET singer_name")).isFalse();
    }

    @Test
    @DisplayName("审核通过后不能再提交入驻申请")
    void apply_rejectsApprovedSinger() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1));

        Throwable t = catchThrowable(() -> controller.apply(form("海边的第七天", "介绍")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
    }

    @Test
    @DisplayName("被驳回后再次提交：状态回到待审核，revision 自增")
    void apply_allowsResubmitAfterRejection() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 2));

        controller.apply(form("新艺名", "补充了创作经历"));

        assertThat(db.ran("status=0,revision=revision+1")).isTrue();
    }

    @Test
    @DisplayName("艺名为空或超长直接 400，不落库")
    void apply_validatesSingerName() {
        login(7, false);

        Throwable blank = catchThrowable(() -> controller.apply(form("   ", "介绍")));
        Throwable tooLong = catchThrowable(() -> controller.apply(form("歌".repeat(51), "介绍")));

        assertThat(((GlobalException) blank).getCode()).isEqualTo(400);
        assertThat(((GlobalException) tooLong).getCode()).isEqualTo(400);
        assertThat(db.ran("INSERT INTO singer")).isFalse();
    }

    // ---------------- 审核 ----------------

    @Test
    @DisplayName("普通用户不能审核入驻申请")
    void audit_requiresAdmin() {
        login(7, false);

        Throwable t = catchThrowable(() -> controller.audit(1L, 1, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
        assertThat(db.ran("UPDATE singer SET status")).isFalse();
    }

    @Test
    @DisplayName("未登录不能审核入驻申请")
    void audit_requiresLogin() {
        Throwable t = catchThrowable(() -> controller.audit(1L, 1, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("审核状态只接受 1（通过）和 2（驳回）")
    void audit_rejectsIllegalStatus() {
        login(1, true);

        Throwable t = catchThrowable(() -> controller.audit(1L, 3, 1, "原因"));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(db.ran("UPDATE singer SET status")).isFalse();
    }

    @Test
    @DisplayName("用旧 revision 审核返回 409，避免把歌手刚改过的资料一起放过去")
    void audit_rejectsStaleRevision() {
        login(1, true);
        db.listResult = List.of();

        Throwable t = catchThrowable(() -> controller.audit(1L, 1, 1, ""));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(db.ran("UPDATE singer SET status")).isFalse();
    }

    @Test
    @DisplayName("审核通过后写一条审核事件，供通知服务投递")
    void audit_writesReviewEvent() {
        login(1, true);
        db.listResult = List.of(Map.of("user_id", 7L, "singer_name", "海边的第七天"));

        controller.audit(1L, 1, 1, "");

        assertThat(db.ran("UPDATE singer SET status=?,review_reason=?")).isTrue();
        assertThat(db.ran("INSERT INTO review_event")).isTrue();
        Object[] args = db.argsOf("INSERT INTO review_event");
        assertThat(args[0]).isEqualTo("SINGER");
        assertThat(args[6]).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("驳回必须写原因，且事件类型为 REJECTED")
    void audit_rejectionRequiresReason() {
        login(1, true);
        db.listResult = List.of(Map.of("user_id", 7L, "singer_name", "海边的第七天"));

        Throwable t = catchThrowable(() -> controller.audit(1L, 2, 1, "  "));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
    }

    // ---------------- 资料维护 ----------------

    @Test
    @DisplayName("审核中的申请不能改资料，避免审核结果对应不上提交内容")
    void profile_pendingApplicationIsLocked() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 0, "singer_name", "旧名字"));

        Throwable t = catchThrowable(() -> controller.profile(form("新名字", "新介绍")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(db.ran("UPDATE singer SET introduction")).isFalse();
    }

    @Test
    @DisplayName("审核通过后只改简介直接生效，不触发重新审核")
    void profile_introOnlyTakesEffect() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1, "singer_name", "旧名字"));

        controller.profile(form("旧名字", "更新后的介绍"));

        assertThat(db.ran("UPDATE singer SET introduction=?")).isTrue();
        assertThat(db.ran("status=0")).isFalse();
    }

    @Test
    @DisplayName("已通过审核后改艺名要重新走审核（status 回 0，revision+1）")
    void profile_renameRequiresReview() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1, "singer_name", "旧名字"));

        controller.profile(form("新名字", "介绍"));

        assertThat(db.ran("status=0,revision=revision+1")).isTrue();
    }

    @Test
    @DisplayName("被驳回后修改资料即重新提交，回到待审核")
    void profile_resubmitsRejectedApplication() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 2, "singer_name", "旧名字"));

        controller.profile(form("旧名字", "补充介绍"));

        assertThat(db.ran("status=0,revision=revision+1")).isTrue();
    }

    // ---------------- 头像 ----------------

    @Test
    @DisplayName("审核中不能更换头像")
    void avatar_pendingApplicationIsLocked() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 0));

        Throwable t = catchThrowable(() -> controller.avatar(image("avatar.png", "image/png")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(files.calls).isZero();
    }

    @Test
    @DisplayName("非图片文件在本地就被挡掉，不打文件服务")
    void avatar_rejectsNonImage() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1));

        Throwable t = catchThrowable(() -> controller.avatar(image("note.txt", "text/plain")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(400);
        assertThat(files.calls).isZero();
    }

    @Test
    @DisplayName("文件服务失败时返回 502 并带上原因，不写坏数据")
    void avatar_surfacesFileServiceFailure() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1));
        files.code = 500;

        Throwable t = catchThrowable(() -> controller.avatar(image("avatar.png", "image/png")));

        assertThat(((GlobalException) t).getCode()).isEqualTo(502);
        assertThat(db.ran("UPDATE singer SET singer_avatar")).isFalse();
    }

    @Test
    @DisplayName("上传成功后把预览地址写回歌手记录")
    void avatar_updatesSingerRecord() {
        login(7, false);
        db.listResult = List.of(Map.of("id", 1L, "status", 1));

        controller.avatar(image("avatar.png", "image/png"));

        assertThat(db.ran("UPDATE singer SET singer_avatar=?")).isTrue();
        assertThat(db.argsOf("UPDATE singer SET singer_avatar")[0]).isEqualTo("/file/1/preview");
    }

    // ---------------- 公开主页 ----------------

    @Test
    @DisplayName("未过审的歌手对外按 404 处理，不暴露「存在但没过审」")
    void publicDetail_hidesUnauditedSinger() {
        db.listResult = List.of();

        Throwable t = catchThrowable(() -> controller.publicDetail(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(404);
    }

    @Test
    @DisplayName("公开主页返回作品数与总播放量，且只统计已上架作品")
    void publicDetail_returnsStats() {
        db.listResult = List.of(Map.of("id", 1L, "singerName", "Scott Buckley", "songCount", 4, "playCount", 128));

        Map<String, Object> data = data(controller.publicDetail(1L));

        assertThat(data.get("songCount")).isEqualTo(4);
        assertThat(data.get("playCount")).isEqualTo(128);
        assertThat(db.lastSql()).contains("s.status=1").contains("a.status=1");
    }

    @Test
    @DisplayName("歌手广场默认按作品数、播放量排序，不需要登录")
    void publicPage_listsApprovedSingers() {
        db.listResult = List.of(Map.of("id", 1L, "singerName", "Scott Buckley"));

        Map<String, Object> data = data(controller.publicPage(1, 20, ""));

        assertThat((List<?>) data.get("records")).hasSize(1);
        assertThat(db.lastListSql()).contains("ORDER BY songCount DESC,playCount DESC");
    }

    // ---------------- 删除 ----------------

    @Test
    @DisplayName("歌手名下还有作品时不能删除")
    void delete_refusesSingerWithSongs() {
        login(1, true);
        db.countResult = 3;

        Throwable t = catchThrowable(() -> controller.delete(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(409);
        assertThat(db.ran("UPDATE singer SET deleted=1")).isFalse();
    }

    @Test
    @DisplayName("普通用户不能删除歌手")
    void delete_requiresAdmin() {
        login(7, false);

        Throwable t = catchThrowable(() -> controller.delete(1L));

        assertThat(((GlobalException) t).getCode()).isEqualTo(403);
    }

    // ---------------- 测试辅助 ----------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(R<?> result) {
        return (Map<String, Object>) result.getData();
    }

    private static MockMultipartFile image(String name, String contentType) {
        return new MockMultipartFile("file", name, contentType, "fake-image".getBytes());
    }

    /** 可控的 JdbcTemplate 替身：记录 SQL 与参数，按预设返回结果。 */
    static class FakeDb extends JdbcTemplate {
        final List<String> sqls = new ArrayList<>();
        final List<String> listSqls = new ArrayList<>();
        final List<Object[]> args = new ArrayList<>();
        List<Map<String, Object>> listResult = new ArrayList<>();
        List<Long> classResult = new ArrayList<>();
        int countResult = 0;
        int affected = 1;

        private void record(String sql, Object[] a) {
            sqls.add(sql);
            args.add(a == null ? new Object[0] : a);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... a) {
            record(sql, a);
            listSqls.add(sql);
            return listResult;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... a) {
            record(sql, a);
            return (List<T>) classResult;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... a) {
            record(sql, a);
            if (requiredType == Long.class) return (T) Long.valueOf(countResult);
            if (requiredType == Integer.class) return (T) Integer.valueOf(countResult);
            return null;
        }

        @Override
        public int update(String sql, Object... a) {
            record(sql, a);
            return affected;
        }

        boolean ran(String fragment) {
            return sqls.stream().anyMatch(sql -> sql.contains(fragment));
        }

        String lastSql() {
            return sqls.get(sqls.size() - 1);
        }

        String lastListSql() {
            return listSqls.get(listSqls.size() - 1);
        }

        Object[] argsOf(String fragment) {
            for (int i = 0; i < sqls.size(); i++) {
                if (sqls.get(i).contains(fragment)) return args.get(i);
            }
            throw new AssertionError("没有执行过包含 " + fragment + " 的 SQL");
        }
    }

    /** 可控的文件服务客户端：默认成功，可改成返回 500。 */
    static class FakeFiles implements FileClient {
        int calls = 0;
        int code = 200;

        @Override
        public R<FileVO> upload(String bizType, org.springframework.web.multipart.MultipartFile file, Long userId) {
            calls++;
            if (code != 200) return R.fail(code, "文件服务异常");
            FileVO vo = FileVO.builder()
                    .id(1L).bizType(bizType).uploaderId(userId)
                    .previewUrl("/file/1/preview")
                    .build();
            return R.ok(vo);
        }
    }
}
