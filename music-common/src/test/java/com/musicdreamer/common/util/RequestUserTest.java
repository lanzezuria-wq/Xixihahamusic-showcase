package com.musicdreamer.common.util;

import com.musicdreamer.common.exception.GlobalException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * 身份与权限工具。
 *
 * <p>所有下游服务判断「我是谁、我能不能改这条数据」都走这个类，
 * 它错一次就是全站越权或全站误拒，所以单独测。</p>
 */
@DisplayName("RequestUser：身份解析与权限判定")
class RequestUserTest {

    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static int codeOf(Throwable t) {
        assertThat(t).isInstanceOf(GlobalException.class);
        return ((GlobalException) t).getCode();
    }

    // ---------- 身份 ----------

    @Test
    @DisplayName("没有网关注入的头时视为未登录")
    void id_requiresHeader() {
        assertThat(codeOf(catchThrowable(RequestUser::id))).isEqualTo(401);
    }

    @Test
    @DisplayName("头里的用户 id 不是数字时也按未登录处理")
    void id_rejectsNonNumeric() {
        request.addHeader("X-User-Id", "abc");

        assertThat(codeOf(catchThrowable(RequestUser::id))).isEqualTo(401);
    }

    @Test
    @DisplayName("匿名接口用 idOrZero，拿不到身份返回 0 而不是抛异常")
    void idOrZero_returnsZeroForAnonymous() {
        assertThat(RequestUser.idOrZero()).isZero();

        request.addHeader("X-User-Id", "42");
        assertThat(RequestUser.idOrZero()).isEqualTo(42);
    }

    // ---------- 角色 ----------

    @Test
    @DisplayName("只有角色为 1 才算管理员")
    void isAdmin_onlyForRoleOne() {
        request.addHeader("X-User-Id", "1");
        request.addHeader("X-User-Role", "0");
        assertThat(RequestUser.isAdmin()).isFalse();

        MockHttpServletRequest admin = new MockHttpServletRequest();
        admin.addHeader("X-User-Id", "1");
        admin.addHeader("X-User-Role", "1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(admin));
        assertThat(RequestUser.isAdmin()).isTrue();
    }

    @Test
    @DisplayName("普通用户调管理接口得到 403，而不是 401")
    void admin_rejectsNonAdminWith403() {
        request.addHeader("X-User-Id", "7");
        request.addHeader("X-User-Role", "0");

        assertThat(codeOf(catchThrowable(RequestUser::admin))).isEqualTo(403);
    }

    // ---------- 归属 ----------

    @Test
    @DisplayName("本人可以操作自己的数据")
    void owner_allowsSelf() {
        request.addHeader("X-User-Id", "7");

        RequestUser.owner(7L);   // 不应抛异常
    }

    @Test
    @DisplayName("不能操作别人的数据")
    void owner_deniesOthers() {
        request.addHeader("X-User-Id", "7");

        assertThat(codeOf(catchThrowable(() -> RequestUser.owner(9L)))).isEqualTo(403);
    }

    @Test
    @DisplayName("管理员可以操作别人的数据（后台处置用）")
    void owner_allowsAdmin() {
        request.addHeader("X-User-Id", "1");
        request.addHeader("X-User-Role", "1");

        RequestUser.owner(9L);   // 不应抛异常
    }

    // ---------- 文本校验 ----------

    @Test
    @DisplayName("文本会去掉首尾空白")
    void text_trims() {
        assertThat(RequestUser.text("  好听  ", 10, "评论")).isEqualTo("好听");
    }

    @Test
    @DisplayName("空白与超长文本都被拒")
    void text_rejectsBlankAndOverlong() {
        assertThat(codeOf(catchThrowable(() -> RequestUser.text("   ", 10, "评论")))).isEqualTo(400);
        assertThat(codeOf(catchThrowable(() -> RequestUser.text("歌".repeat(11), 10, "评论")))).isEqualTo(400);
        assertThat(codeOf(catchThrowable(() -> RequestUser.text(null, 10, "评论")))).isEqualTo(400);
    }
}
