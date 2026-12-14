package com.musicdreamer.common.trace;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * 全链路追踪号。
 *
 * <p>一次请求从浏览器到网关再到若干下游服务，中间会跨线程、跨进程、跨日志文件。
 * 这里用一个极轻的做法把这一串日志穿起来：网关生成（或沿用调用方带来的）
 * {@code X-Trace-Id}，每个服务用过滤器把它写进 MDC，日志 pattern 里带出来，
 * Feign 调用时再原样透传给下一跳。</p>
 *
 * <p>没有引入 micrometer / sleuth：本项目的规模用不上采样与 span 树，
 * 一个能 grep 的追踪号就足够定位「这次请求到底经过了哪几个服务」。</p>
 */
public final class TraceId {

    /** 跨进程传递用的请求头。 */
    public static final String HEADER = "X-Trace-Id";

    /** 日志 pattern 里引用的 key：%X{traceId}。 */
    public static final String MDC_KEY = "traceId";

    private TraceId() {}

    /** 当前线程的追踪号；不在请求上下文里时返回 "-"，不会让日志出现 null。 */
    public static String current() {
        String value = MDC.get(MDC_KEY);
        return value == null || value.isBlank() ? "-" : value;
    }

    /** 16 位十六进制，够区分一次会话，又不至于把日志撑宽。 */
    public static String generate() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /** 外部传进来的值必须校验：太长或带控制字符都可能污染日志。 */
    public static boolean valid(String value) {
        return value != null && !value.isBlank() && value.length() <= 64 && value.matches("[A-Za-z0-9._-]+");
    }
}
