package com.musicdreamer.auth.service;

import com.musicdreamer.auth.dto.PasswordDTO;
import com.musicdreamer.auth.entity.User;
import com.musicdreamer.auth.mapper.UserMapper;
import com.musicdreamer.auth.service.impl.AuthServiceImpl;
import com.musicdreamer.common.util.BCryptUtil;
import com.musicdreamer.common.util.JwtUtil;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PasswordTest {
    UserMapper users; StringRedisTemplate redis; ValueOperations<String,String> values; AuthServiceImpl service;
    @BeforeEach @SuppressWarnings("unchecked") void setup(){
        users=mock(UserMapper.class);redis=mock(StringRedisTemplate.class);values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        service=new AuthServiceImpl(users,mock(JwtUtil.class),redis);
        ReflectionTestUtils.setField(service,"blacklistPrefix","test:");
        var request=new MockHttpServletRequest();request.addHeader("X-User-Id","7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        User user=new User();user.setId(7L);user.setPassword(BCryptUtil.encode("Original123!"));user.setAuthVersion(2L);
        when(users.selectOne(any())).thenReturn(user);when(users.updateById(any(User.class))).thenReturn(1);
    }
    @AfterEach void cleanup(){RequestContextHolder.resetRequestAttributes();}
    @Test void requiresOldPassword(){
        assertThatThrownBy(()->service.changePassword(new PasswordDTO("wrong","NewPassword123!"))).hasMessageContaining("原密码");
        verify(users,never()).updateById(any(User.class));verifyNoInteractions(values);
    }
    @Test void storesHashAndRevokesAllEarlierVersions(){
        service.changePassword(new PasswordDTO("Original123!","NewPassword123!"));
        var captured=ArgumentCaptor.forClass(User.class);verify(users).updateById(captured.capture());
        assertThat(captured.getValue().getId()).isEqualTo(7L);
        assertThat(BCryptUtil.matches("NewPassword123!",captured.getValue().getPassword())).isTrue();
        assertThat(captured.getValue().getAuthVersion()).isEqualTo(3L);
        verify(values).set("test:version:7","3");
    }
    @Test void rejectsShortAndIdenticalPasswords(){
        assertThatThrownBy(()->service.changePassword(new PasswordDTO("Original123!","short")));
        assertThatThrownBy(()->service.changePassword(new PasswordDTO("Original123!","Original123!")));
        verify(users,never()).updateById(any(User.class));
    }
    @Test void redisFailureIsNotReportedAsPasswordSuccess(){
        doThrow(new IllegalStateException("offline")).when(values).set(anyString(),anyString());
        assertThatThrownBy(()->service.changePassword(new PasswordDTO("Original123!","NewPassword123!"))).isInstanceOf(IllegalStateException.class);
    }
}
