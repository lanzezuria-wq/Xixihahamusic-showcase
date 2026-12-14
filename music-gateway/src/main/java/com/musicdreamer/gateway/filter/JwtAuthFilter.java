package com.musicdreamer.gateway.filter;

import com.musicdreamer.gateway.util.JwtUtil;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 网关全局 JWT 鉴权过滤器
 *
 * <p>职责：
 * <ol>
 *   <li>白名单路径直接放行（如 /auth/login、/auth/register）</li>
 *   <li>其他路径必须携带 Authorization: Bearer xxx</li>
 *   <li>验签 + 校验是否过期</li>
 *   <li>查 Redis 黑名单（登出的 token 会被 auth 写入），命中则 401</li>
 *   <li>校验通过后，把 userId/role 写入请求头 X-User-* 传给下游</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter implements GlobalFilter, Ordered {

    private final JwtUtil jwtUtil;
    private final org.springframework.core.env.Environment environment;
    private final ReactiveStringRedisTemplate redisTemplate;

    /**
     * 白名单：从 application.yml 的 music.gateway.auth.white-list 读取
     */
    private List<String> whiteList;
    @jakarta.annotation.PostConstruct
    void loadWhiteList() {
        whiteList=org.springframework.boot.context.properties.bind.Binder.get(environment)
            .bind("music.gateway.auth.white-list",org.springframework.boot.context.properties.bind.Bindable.listOf(String.class))
            .orElse(List.of("/auth/login","/auth/register"));
    }

    /**
     * 黑名单 key 前缀，必须与 music-auth 的 music.jwt.blacklist-prefix 保持一致
     */
    @Value("${music.jwt.blacklist-prefix:music:black:jti:}")
    private String blacklistPrefix;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getURI().getPath();

        // 1) 白名单：不强制登录；但带了有效 token 时仍注入身份
        if (isWhiteList(path)) {
            log.debug("[Gateway] 白名单放行: {}", path);
            return optionalIdentity(exchange, chain, request, path);
        }

        // 2) 取 Authorization 头
        String authHeader = request.getHeaders().getFirst("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("[Gateway] 缺少 Authorization 头: {}", path);
            return unauthorized(exchange, "请先登录");
        }

        String token = authHeader.substring(7).trim();
        if (token.isEmpty()) {
            return unauthorized(exchange, "token 不能为空");
        }

        // 3) 解析 token（验签 + 过期）
        Claims claims;
        try {
            claims = jwtUtil.parseToken(token);
        } catch (Exception e) {
            log.warn("[Gateway] token 解析失败: path={}, err={}", path, e.getMessage());
            return unauthorized(exchange, "token 无效或已过期");
        }

        String jti = claims.getId();
        if (jti == null || jti.isBlank()) {
            return unauthorized(exchange, "token 缺少 jti");
        }

        // 4) 查黑名单：登出的 token 会被 auth 写入 Redis
        return active(claims)
                // Redis 异常时「失败关闭」：宁可拒绝也不放行，保证安全
                .onErrorResume(e -> {
                    log.error("[Gateway] 查询 Redis 黑名单异常，拒绝访问: {}", e.getMessage());
                    ServerHttpResponse response=exchange.getResponse();
                    response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
                    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    byte[] body="{\"code\":503,\"msg\":\"鉴权服务暂时不可用\",\"data\":null}".getBytes(StandardCharsets.UTF_8);
                    return response.writeWith(Mono.just(response.bufferFactory().wrap(body))).then(Mono.<Boolean>empty());
                })
                .flatMap(valid -> {
                    if (!valid) {
                        log.warn("[Gateway] token 已登出（命中黑名单）: jti={}", jti);
                        return unauthorized(exchange, "登录已失效，请重新登录");
                    }
                    return passThrough(exchange, chain, request, claims, path);
                });
    }

    /**
     * 校验通过：把用户信息写入请求头传给下游
     */
    private Mono<Void> passThrough(ServerWebExchange exchange,
                                   GatewayFilterChain chain,
                                   ServerHttpRequest request,
                                   Claims claims,
                                   String path) {
        Object userId = claims.getSubject();
        ServerHttpRequest mutated = withIdentity(request, claims);

        log.debug("[Gateway] 鉴权通过: userId={}, path={}", userId, path);
        return chain.filter(exchange.mutate().request(mutated).build());
    }

    /**
     * 白名单路径的可选鉴权。
     *
     * <p>评论列表、聚合搜索这类公开接口，未登录要能看，登录后还要带上「我点过赞吗」
     * 「哪条是我发的」。白名单如果一律剥掉身份头，这个差异就丢了，所以这里做两件事：
     * 带了合法 token 就照常注入身份，token 无效或已登出则按匿名放行，绝不拦截。</p>
     */
    private Mono<Void> optionalIdentity(ServerWebExchange exchange,
                                        GatewayFilterChain chain,
                                        ServerHttpRequest request,
                                        String path) {
        String authHeader = request.getHeaders().getFirst("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return chain.filter(exchange.mutate().request(stripIdentity(request)).build());
        }
        Claims claims;
        try {
            claims = jwtUtil.parseToken(authHeader.substring(7).trim());
        } catch (Exception e) {
            log.debug("[Gateway] 白名单路径 token 无效，按匿名处理: path={}", path);
            return chain.filter(exchange.mutate().request(stripIdentity(request)).build());
        }
        return active(claims)
                .onErrorReturn(false)
                .flatMap(valid -> chain.filter(exchange.mutate()
                        .request(valid ? withIdentity(request, claims) : stripIdentity(request)).build()));
    }

    private Mono<Boolean> active(Claims claims) {
        if (claims.getId() == null || claims.getId().isBlank() || claims.getSubject() == null)
            return Mono.just(false);
        Object version = claims.get("authVersion");
        String expected = version == null ? "0" : version.toString();
        return Mono.zip(redisTemplate.hasKey(blacklistPrefix + claims.getId()).defaultIfEmpty(false),
                redisTemplate.opsForValue().get(blacklistPrefix + "version:" + claims.getSubject()).defaultIfEmpty(""))
                .map(values -> !values.getT1() && expected.equals(values.getT2()));
    }

    private ServerHttpRequest stripIdentity(ServerHttpRequest request) {
        return request.mutate()
                .headers(h -> { h.remove("X-User-Id"); h.remove("X-User-Role"); h.remove("X-User-Name"); })
                .build();
    }

    private ServerHttpRequest withIdentity(ServerHttpRequest request, Claims claims) {
        Object userId = claims.getSubject();
        Object username = claims.get("username");
        Object role = claims.get("role");
        return request.mutate()
                .headers(h -> { h.remove("X-User-Id"); h.remove("X-User-Role"); h.remove("X-User-Name"); })
                .header("X-User-Id", userId == null ? "" : String.valueOf(userId))
                .header("X-User-Name", username == null ? "" : String.valueOf(username))
                .header("X-User-Role", role == null ? "0" : String.valueOf(role))
                .build();
    }

    /**
     * 判断 path 是否命中白名单
     * 支持 /auth/login 精确匹配 和 /auth/login/xxx 前缀匹配
     */
    private boolean isWhiteList(String path) {
        if (whiteList == null || whiteList.isEmpty()) {
            return false;
        }
        for (String w : whiteList) {
            if (path.equals(w) || path.startsWith(w + "/")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 返回 401 JSON 响应
     */
    private Mono<Void> unauthorized(ServerWebExchange exchange, String msg) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"code\":401,\"msg\":\"" + escape(msg) + "\",\"data\":null}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    /**
     * 简单 JSON 转义，防 XSS
     */
    private String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * 数字越小优先级越高，让这个过滤器在最前面跑
     */
    @Override
    public int getOrder() {
        return -100;
    }
}
