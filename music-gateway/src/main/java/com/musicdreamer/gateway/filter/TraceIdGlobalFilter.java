package com.musicdreamer.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * 链路追踪号入口：一次请求在网关这里拿到 ID，之后所有下游服务共用它。
 *
 * <p>顺序必须是最高优先级——排在鉴权之前，被 401 拦掉的请求也能带上追踪号，
 * 否则「用户说登录失败」时日志里反而找不到那次请求。</p>
 *
 * <p>追踪号由调用方带进来时沿用（便于前端把浏览器侧的错误和服务器日志对上），
 * 但必须校验格式，避免有人塞超长字符串或换行进来污染日志。</p>
 *
 * <p>常量在这里重复定义了一份而没有复用 music-common：网关是 WebFlux 应用，
 * 引 common 会把 servlet 栈带进来（见 pom 里的说明），为一个字符串不值得。</p>
 */
@Component
public class TraceIdGlobalFilter implements GlobalFilter, Ordered {

    private static final String HEADER = "X-Trace-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
        String traceId = valid(incoming) ? incoming : UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        ServerHttpRequest request = exchange.getRequest().mutate().header(HEADER, traceId).build();
        ServerWebExchange mutated = exchange.mutate().request(request).build();
        mutated.getResponse().getHeaders().set(HEADER, traceId);
        return chain.filter(mutated);
    }

    private boolean valid(String value) {
        return value != null && !value.isBlank() && value.length() <= 64 && value.matches("[A-Za-z0-9._-]+");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
