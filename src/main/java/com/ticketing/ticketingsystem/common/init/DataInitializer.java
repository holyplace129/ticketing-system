package com.ticketing.ticketingsystem.common.init;

import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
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
        userRepository.save(user);
    }
}
