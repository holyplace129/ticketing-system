package com.ticketing.ticketingsystem.common.init;

import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@Profile({"dev", "docker"})
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        createUser("user@test.com", "password123", "테스터", false);
        createUser("admin@test.com", "admin1234", "관리자", true);
        log.info("=== 테스트 계정 초기화 완료 ===");
        log.info("USER  : user@test.com  / password123");
        log.info("ADMIN : admin@test.com / admin1234");
        log.info("================================");
    }

    private void createUser(String email, String password, String nickname, boolean isAdmin) {
        if (userRepository.existsByEmail(email)) {
            return;
        }
        User user = User.create(email, passwordEncoder.encode(password), nickname);
        if (isAdmin) {
            user.promoteToAdmin();
        }
        // existsByEmail() 체크와 save() 사이에 다른 인스턴스가 동시에 같은 시드 계정을
        // 만들려고 하면(스케일아웃 시 여러 인스턴스가 거의 동시에 기동하는 경우) DB가 막아주는데,
        // 실제로 14단계 스케일아웃 테스트에서 재현해보니 MySQL/InnoDB는 단순
        // DataIntegrityViolationException(UNIQUE 제약 위반)이 아니라 두 트랜잭션이 같은
        // unique index를 동시에 잡으려다 "데드락"(ConcurrencyFailureException 계열,
        // 예: CannotAcquireLockException)을 던지는 경우도 있었다 — 둘 다 잡아야 한다.
        try {
            userRepository.save(user);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException e) {
            log.info("Seed user already created/being created by another instance, skipping. email={}", email);
        }
    }
}
