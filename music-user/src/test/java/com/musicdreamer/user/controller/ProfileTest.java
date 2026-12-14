package com.musicdreamer.user.controller;
import com.musicdreamer.user.entity.User;
import com.musicdreamer.user.service.UserService;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class ProfileTest {
    UserService users;JdbcTemplate db;UserController controller;
    @BeforeEach void setup(){
        users=mock(UserService.class);db=mock(JdbcTemplate.class);controller=new UserController(users,db);
        var request=new MockHttpServletRequest();request.addHeader("X-User-Id","7");RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
    @AfterEach void cleanup(){RequestContextHolder.resetRequestAttributes();}
    @Test void changingProfileCannotChangeRolePasswordOrArbitraryAvatar(){
        var user=form();user.setRole(1);user.setPassword("injected");user.setAvatar("/file/preview/999");controller.updateUser(user);
        var saved=ArgumentCaptor.forClass(User.class);verify(users).updateById(saved.capture());
        assertThat(saved.getValue().getRole()).isNull();assertThat(saved.getValue().getPassword()).isNull();assertThat(saved.getValue().getAvatar()).isNull();
        assertThat(saved.getValue().getNickname()).isEqualTo("测试昵称");
    }
    @Test void rejectsSomeoneElsesProfile(){var user=form();user.setId(8L);assertThatThrownBy(()->controller.updateUser(user));verifyNoInteractions(users);}
    @Test void rejectsInvalidEmailAndPhone(){
        var user=form();user.setEmail("invalid");assertThatThrownBy(()->controller.updateUser(user));
        user.setEmail("");user.setPhone("abc");assertThatThrownBy(()->controller.updateUser(user));verifyNoInteractions(users);
    }
    @Test void avatarMustBeAnOwnedImage(){
        when(db.queryForList(anyString(),eq(Long.class),eq(12L),eq(7L))).thenReturn(java.util.List.of());
        assertThatThrownBy(()->controller.avatar(new UserController.Avatar(12L)));verifyNoInteractions(users);
    }
    private User form(){var user=new User();user.setId(7L);user.setNickname("测试昵称");return user;}
}
