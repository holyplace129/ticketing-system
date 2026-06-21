package com.ticketing.ticketingsystem.user.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.common.security.JwtProvider;
import com.ticketing.ticketingsystem.common.security.RefreshTokenRepository;
import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.dto.request.LoginRequest;
import com.ticketing.ticketingsystem.user.dto.request.SignUpRequest;
import com.ticketing.ticketingsystem.user.dto.response.LoginResponse;
import com.ticketing.ticketingsystem.user.dto.response.TokenResponse;
import com.ticketing.ticketingsystem.user.dto.response.UserResponse;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @InjectMocks
    private UserService userService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtProvider jwtProvider;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    private User user;

    @BeforeEach
    void setUp() {
        user = User.create("test@test.com", "encoded_pw", "테스터");
        ReflectionTestUtils.setField(user, "id", 1L);
    }

    private SignUpRequest buildSignUpRequest(String email) {
        SignUpRequest req = new SignUpRequest();
        ReflectionTestUtils.setField(req, "email", email);
        ReflectionTestUtils.setField(req, "password", "password123");
        ReflectionTestUtils.setField(req, "nickname", "테스터");
        return req;
    }

    private LoginRequest buildLoginRequest(String email, String password) {
        LoginRequest req = new LoginRequest();
        ReflectionTestUtils.setField(req, "email", email);
        ReflectionTestUtils.setField(req, "password", password);
        return req;
    }

    // ─── signUp ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("회원가입 성공 시 사용자 정보가 반환된다")
    void signUp_success_returnsUserResponse() {
        given(userRepository.existsByEmail("test@test.com")).willReturn(false);
        given(passwordEncoder.encode(anyString())).willReturn("encoded_pw");
        given(userRepository.save(any(User.class))).willReturn(user);

        UserResponse result = userService.signUp(buildSignUpRequest("test@test.com"));

        assertThat(result).isNotNull();
        verify(userRepository).save(any(User.class));
    }

    @Test
    @DisplayName("이미 사용 중인 이메일로 회원가입 시 EMAIL_ALREADY_EXISTS 예외가 발생한다")
    void signUp_duplicateEmail_throwsException() {
        given(userRepository.existsByEmail("test@test.com")).willReturn(true);

        assertThatThrownBy(() -> userService.signUp(buildSignUpRequest("test@test.com")))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS));
    }

    // ─── login ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("로그인 성공 시 액세스 토큰과 리프레시 토큰이 반환된다")
    void login_success_returnsTokens() {
        given(userRepository.findByEmail("test@test.com")).willReturn(Optional.of(user));
        given(passwordEncoder.matches("password123", "encoded_pw")).willReturn(true);
        given(jwtProvider.createAccessToken(any(), anyString(), anyString())).willReturn("access.token");
        given(jwtProvider.createRefreshToken(any())).willReturn("refresh.token");

        LoginResponse result = userService.login(buildLoginRequest("test@test.com", "password123"));

        assertThat(result).isNotNull();
        verify(refreshTokenRepository).save(1L, "refresh.token");
    }

    @Test
    @DisplayName("존재하지 않는 이메일로 로그인 시 LOGIN_FAILED 예외가 발생한다")
    void login_emailNotFound_throwsException() {
        given(userRepository.findByEmail("none@test.com")).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.login(buildLoginRequest("none@test.com", "pw")))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.LOGIN_FAILED));
    }

    @Test
    @DisplayName("비밀번호가 일치하지 않으면 LOGIN_FAILED 예외가 발생한다")
    void login_wrongPassword_throwsException() {
        given(userRepository.findByEmail("test@test.com")).willReturn(Optional.of(user));
        given(passwordEncoder.matches("wrong_pw", "encoded_pw")).willReturn(false);

        assertThatThrownBy(() -> userService.login(buildLoginRequest("test@test.com", "wrong_pw")))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.LOGIN_FAILED));
    }

    // ─── refresh ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("리프레시 토큰이 유효하면 새 토큰 쌍을 반환한다")
    void refresh_validToken_returnsNewTokens() {
        String refreshToken = "valid.refresh.token";
        Claims claims = mock(Claims.class);
        given(claims.getSubject()).willReturn("1");
        given(jwtProvider.parseClaims(refreshToken)).willReturn(claims);
        given(jwtProvider.isRefreshToken(refreshToken)).willReturn(true);
        given(refreshTokenRepository.find(1L)).willReturn(Optional.of(refreshToken));
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(jwtProvider.createAccessToken(any(), anyString(), anyString())).willReturn("new.access.token");
        given(jwtProvider.createRefreshToken(any())).willReturn("new.refresh.token");

        TokenResponse result = userService.refresh(refreshToken);

        assertThat(result).isNotNull();
        verify(refreshTokenRepository).save(1L, "new.refresh.token");
    }

    @Test
    @DisplayName("리프레시 토큰이 아닌 토큰으로 갱신 시 TOKEN_INVALID 예외가 발생한다")
    void refresh_notRefreshToken_throwsException() {
        String accessToken = "some.access.token";
        Claims claims = mock(Claims.class);
        given(jwtProvider.parseClaims(accessToken)).willReturn(claims);
        given(jwtProvider.isRefreshToken(accessToken)).willReturn(false);

        assertThatThrownBy(() -> userService.refresh(accessToken))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOKEN_INVALID));
    }

    @Test
    @DisplayName("저장된 리프레시 토큰이 없으면 REFRESH_TOKEN_NOT_FOUND 예외가 발생한다")
    void refresh_tokenNotFound_throwsException() {
        String refreshToken = "valid.refresh.token";
        Claims claims = mock(Claims.class);
        given(claims.getSubject()).willReturn("1");
        given(jwtProvider.parseClaims(refreshToken)).willReturn(claims);
        given(jwtProvider.isRefreshToken(refreshToken)).willReturn(true);
        given(refreshTokenRepository.find(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.refresh(refreshToken))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND));
    }

    @Test
    @DisplayName("저장된 토큰과 요청 토큰이 다르면 REFRESH_TOKEN_MISMATCH 예외가 발생한다")
    void refresh_tokenMismatch_throwsException() {
        String refreshToken = "incoming.refresh.token";
        Claims claims = mock(Claims.class);
        given(claims.getSubject()).willReturn("1");
        given(jwtProvider.parseClaims(refreshToken)).willReturn(claims);
        given(jwtProvider.isRefreshToken(refreshToken)).willReturn(true);
        given(refreshTokenRepository.find(1L)).willReturn(Optional.of("stored.different.token"));

        assertThatThrownBy(() -> userService.refresh(refreshToken))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.REFRESH_TOKEN_MISMATCH));
    }

    // ─── logout ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("로그아웃 시 저장된 리프레시 토큰이 삭제된다")
    void logout_deletesRefreshToken() {
        userService.logout(1L);

        verify(refreshTokenRepository).delete(1L);
    }
}
