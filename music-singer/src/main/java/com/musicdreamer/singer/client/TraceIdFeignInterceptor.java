package com.musicdreamer.singer.client;

import com.musicdreamer.common.trace.TraceId;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.stereotype.Component;

/**
 * Feign 调用时把追踪号带给下一跳。
 *
 * <p>没有这个拦截器，网关→歌手服务是一条链路（同一个 traceId），
 * 歌手服务→文件服务/用户服务就又变成一条新链路，跨服务的调用在日志里就断了。
 * 这里从 MDC 取（由 {@code TraceIdFilter} 写入），只加一个有值的头，
 * 不覆盖调用方已有的追踪号。</p>
 */
@Component
public class TraceIdFeignInterceptor implements RequestInterceptor {

    @Override
    public void apply(RequestTemplate template) {
        if (template.headers().containsKey(TraceId.HEADER)) return;
        String traceId = TraceId.current();
        if (!"-".equals(traceId)) template.header(TraceId.HEADER, traceId);
    }
}
