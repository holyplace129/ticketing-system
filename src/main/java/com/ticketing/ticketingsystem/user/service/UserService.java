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
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final RefreshTokenRepository refreshTokenRepository;

    @Transactional
    public UserResponse signUp(SignUpRequest request) {
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new CustomException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        User user = User.create(
                request.getEmail(),
                passwordEncoder.encode(request.getPassword()),
                request.getNickname()
        );
        // existsByEmail() 체크와 save() 사이에 동시에 같은 이메일로 가입하는 race가 있으면
        // DB가 막아주는데, 14단계 스케일아웃 테스트에서 실제로 재현해보니 MySQL/InnoDB가
        // 단순 UNIQUE 제약 위반(DataIntegrityViolationException)이 아니라 두 트랜잭션이
        // 같은 unique index를 동시에 잡으려다 데드락(ConcurrencyFailureException 계열,
        // 예: CannotAcquireLockException)을 던지는 경우도 있었다 — 둘 다 깔끔한 409로 변환한다.
        try {
            return UserResponse.from(userRepository.save(user));
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            throw new CustomException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {
        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(() -> new CustomException(ErrorCode.LOGIN_FAILED));

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new CustomException(ErrorCode.LOGIN_FAILED);
        }

        String accessToken = jwtProvider.createAccessToken(
                user.getId(), user.getEmail(), user.getRole().name());
        String refreshToken = jwtProvider.createRefreshToken(user.getId());

        refreshTokenRepository.save(user.getId(), refreshToken);

        return LoginResponse.of(user, accessToken, refreshToken);
    }

    @Transactional(readOnly = true)
    public TokenResponse refresh(String refreshToken) {
        Claims claims;
        try {
            claims = jwtProvider.parseClaims(refreshToken);
        } catch (JwtException e) {
            throw new CustomException(ErrorCode.TOKEN_INVALID);
        }

        if (!jwtProvider.isRefreshToken(refreshToken)) {
            throw new CustomException(ErrorCode.TOKEN_INVALID);
        }

        Long userId = Long.parseLong(claims.getSubject());

        String storedToken = refreshTokenRepository.find(userId)
                .orElseThrow(() -> new CustomException(ErrorCode.REFRESH_TOKEN_NOT_FOUND));

        if (!storedToken.equals(refreshToken)) {
            throw new CustomException(ErrorCode.REFRESH_TOKEN_MISMATCH);
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        String newAccessToken = jwtProvider.createAccessToken(
                user.getId(), user.getEmail(), user.getRole().name());
        String newRefreshToken = jwtProvider.createRefreshToken(user.getId());

        refreshTokenRepository.save(user.getId(), newRefreshToken);

        return new TokenResponse(newAccessToken, newRefreshToken);
    }

    public void logout(Long userId) {
        refreshTokenRepository.delete(userId);
    }
}
