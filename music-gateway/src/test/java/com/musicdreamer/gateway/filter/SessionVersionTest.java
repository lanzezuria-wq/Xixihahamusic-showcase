package com.musicdreamer.gateway.filter;
import com.musicdreamer.gateway.util.JwtUtil;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import java.util.concurrent.atomic.AtomicReference;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class SessionVersionTest {
    JwtAuthFilter filter; ReactiveStringRedisTemplate redis; ReactiveValueOperations<String,String> values;
    @BeforeEach @SuppressWarnings("unchecked") void setup(){
        var jwt=mock(JwtUtil.class);redis=mock(ReactiveStringRedisTemplate.class);values=mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);when(redis.hasKey(anyString())).thenReturn(Mono.just(false));
        when(values.get(anyString())).thenReturn(Mono.just("0"));
        when(jwt.parseToken("token")).thenReturn(Jwts.claims().subject("7").id("session").add("role",0).add("authVersion",0).build());
        filter=new JwtAuthFilter(jwt,new MockEnvironment().withProperty("music.gateway.auth.white-list[0]","/song/public"),redis);
        ReflectionTestUtils.setField(filter,"blacklistPrefix","test:");filter.loadWhiteList();
    }
    @Test void currentSessionPassesAndOverwritesForgedIdentity(){
        var exchange=exchange("/user/me");var identity=new AtomicReference<String>();
        filter.filter(exchange,e->{identity.set(e.getRequest().getHeaders().getFirst("X-User-Id"));return Mono.empty();}).block();
        assertThat(identity.get()).isEqualTo("7");
    }
    @Test void earlierPasswordVersionIsRejected(){
        when(values.get(anyString())).thenReturn(Mono.just("1"));var exchange=exchange("/user/me");
        filter.filter(exchange,e->{throw new AssertionError("old token passed");}).block();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
    }
    @Test void missingVersionRequiresNewLogin(){
        when(values.get(anyString())).thenReturn(Mono.empty());var exchange=exchange("/user/me");
        filter.filter(exchange,e->{throw new AssertionError("untracked token passed");}).block();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(401);
    }
    @Test void protectedRouteFailsClosedWhenRedisIsDown(){
        when(values.get(anyString())).thenReturn(Mono.error(new IllegalStateException("offline")));var exchange=exchange("/user/me");
        filter.filter(exchange,e->{throw new AssertionError("offline auth passed");}).block();
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(503);
    }
    @Test void publicRouteDropsRevokedIdentity(){
        when(values.get(anyString())).thenReturn(Mono.just("1"));var identity=new AtomicReference<String>();
        filter.filter(exchange("/song/public/1"),e->{identity.set(e.getRequest().getHeaders().getFirst("X-User-Id"));return Mono.empty();}).block();
        assertThat(identity.get()).isNull();
    }
    @Test void publicRouteDropsIdentityWhenRedisIsDown(){
        when(values.get(anyString())).thenReturn(Mono.error(new IllegalStateException("offline")));var identity=new AtomicReference<String>();
        filter.filter(exchange("/song/public/1"),e->{identity.set(e.getRequest().getHeaders().getFirst("X-User-Id"));return Mono.empty();}).block();
        assertThat(identity.get()).isNull();
    }
    private MockServerWebExchange exchange(String path){return MockServerWebExchange.from(MockServerHttpRequest.get(path).header("Authorization","Bearer token").header("X-User-Id","999"));}
}
