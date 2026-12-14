package com.musicdreamer.common.trace;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 把 {@code X-Trace-Id} 收进 MDC，让本服务的每一行日志都带上同一个追踪号。
 *
 * <p>放在 common 里靠各服务启动类的 {@code @ComponentScan("com.musicdreamer")} 生效，
 * 不需要每个服务各写一份。{@code OncePerRequestFilter} 保证异步转发时不会重复设置，
 * finally 里清 MDC 避免线程池复用时把上一个请求的追踪号带过来——这是这类过滤器最常见的坑。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Slf4j
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(TraceId.HEADER);
        String traceId = TraceId.valid(incoming) ? incoming : TraceId.generate();
        MDC.put(TraceId.MDC_KEY, traceId);
        // 回写响应头：前端报错时能直接拿着这个号去日志里搜。
        response.setHeader(TraceId.HEADER, traceId);
        long start = System.currentTimeMillis();
        try {
            chain.doFilter(request, response);
        } finally {
            // 访问日志：一行就能看出「谁、什么时候、走了哪个接口、多久、结果如何」。
            // 追踪号由日志 pattern 统一带上，这里不重复打印。
            log.info("{} {} -> {} {}ms", request.getMethod(), request.getRequestURI(),
                    response.getStatus(), System.currentTimeMillis() - start);
            MDC.remove(TraceId.MDC_KEY);
        }
    }
}
