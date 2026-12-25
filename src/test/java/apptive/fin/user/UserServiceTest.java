package apptive.fin.user;

import apptive.fin.global.error.BusinessException;
import apptive.fin.user.dto.UserResponseDto;
import apptive.fin.user.dto.UserUpdateRequestDto;
import apptive.fin.user.entity.User;
import apptive.fin.user.service.UserService;
import apptive.fin.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserService userService;

    private User user;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);

        user = Mockito.mock(User.class);

        when(user.getId()).thenReturn(1L);
        when(user.getEmail()).thenReturn("test@email.com");
        when(user.getName()).thenReturn("testUser");
        when(user.getUserRole()).thenReturn(UserRole.BEFORE_AGREED);
    }

    @Test
    void 내정보조회_성공() {

        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        UserResponseDto response = userService.getMyInfo(1L);

        assertEquals(1L, response.id());
        assertEquals("test@email.com", response.email());
        assertEquals("testUser", response.name());
    }

    @Test
    void 내정보조회_실패_USER_NOT_FOUND() {

        when(userRepository.findById(1L))
                .thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> {
            userService.getMyInfo(1L);
        });
    }

    @Test
    void 유저정보수정은_이름만_바꾼다() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        userService.updateUser(1L, new UserUpdateRequestDto("newName"));

        verify(user).updateName("newName");
        verify(user, never()).updateEmail(any());
    }

    @Test
    void 이름을_보내지_않으면_바꾸지_않는다() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));

        userService.updateUser(1L, new UserUpdateRequestDto(null));

        verify(user, never()).updateName(any());
    }

    @Test
    void 회원탈퇴_성공() {
        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        userService.deleteUser(1L);

        verify(userRepository).delete(user);
    }

    @Test
    void 회원탈퇴_실패_USER_NOT_FOUND() {
        when(userRepository.findById(1L))
                .thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> userService.deleteUser(1L));
        verify(userRepository, never()).delete(any());
    }

    @Test
    void 유저권한_기본값_BEFORE_AGREED() {
        User newUser = User.builder()
                .name("newUser")
                .email("new@email.com")
                .provider("kakao")
                .providerId("12345")
                .build();

        assertEquals(UserRole.BEFORE_AGREED, newUser.getUserRole());
    }

    @Test
    void 유저권한_업데이트_RECOMMENDATION() {
        User newUser = User.builder()
                .name("newUser")
                .email("new@email.com")
                .provider("kakao")
                .providerId("12345")
                .build();

        newUser.updateUserRole(UserRole.RECOMMENDATION);

        assertEquals(UserRole.RECOMMENDATION, newUser.getUserRole());
    }

    @Test
    void 유저권한_업데이트_ADMIN() {
        User newUser = User.builder()
                .name("newUser")
                .email("new@email.com")
                .provider("kakao")
                .providerId("12345")
                .build();

        newUser.updateUserRole(UserRole.ADMIN);

        assertEquals(UserRole.ADMIN, newUser.getUserRole());
    }

    @Test
    void 내정보조회_권한포함() {
        when(userRepository.findById(1L))
                .thenReturn(Optional.of(user));

        UserResponseDto response = userService.getMyInfo(1L);

        assertEquals("BEFORE_AGREED", response.userRole());
    }
}
