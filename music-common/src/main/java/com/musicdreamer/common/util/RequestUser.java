package com.musicdreamer.common.util;

import com.musicdreamer.common.exception.GlobalException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Identity is supplied by the loopback-only gateway, never by a request body. */
public final class RequestUser {
    private RequestUser() {}
    private static HttpServletRequest request() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes a)) throw new GlobalException(401, "请先登录");
        return a.getRequest();
    }
    public static long id() {
        try { long id = Long.parseLong(request().getHeader("X-User-Id")); if (id > 0) return id; }
        catch (NumberFormatException ignored) {}
        throw new GlobalException(401, "请先登录");
    }
    /** 匿名可访问的接口用它取身份：未登录返回 0，不抛异常。 */
    public static long idOrZero() {
        try {
            long id = Long.parseLong(request().getHeader("X-User-Id"));
            return id > 0 ? id : 0;
        } catch (NumberFormatException | GlobalException | IllegalStateException ignored) {
            return 0;
        }
    }
    public static boolean isAdmin() { id(); return "1".equals(request().getHeader("X-User-Role")); }
    public static void admin() { if (!isAdmin()) throw new GlobalException(403, "仅管理员可操作"); }
    public static void owner(long owner) { if (id() != owner && !isAdmin()) throw new GlobalException(403, "只能操作本人数据"); }
    public static String text(String value, int max, String label) {
        if (value == null || value.isBlank() || value.trim().length() > max) throw new GlobalException(400, label + "不能为空且不能超过" + max + "字");
        return value.trim();
    }
}
