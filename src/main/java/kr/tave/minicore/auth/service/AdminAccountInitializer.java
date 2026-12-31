package kr.tave.minicore.auth.service;

// 변경 (#84): 직원 계정 1개 → admin·reviewer 2개 생성. 판정 직원 ≠ 승인 직원 시연용.

import kr.tave.minicore.auth.domain.User;
import kr.tave.minicore.auth.repository.UserRepository;
import kr.tave.minicore.auth.security.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Objects;

/**
 * 앱 기동 시 직원(ADMIN) 계정이 없으면 만든다 (admin + 시연용 reviewer, #84) (V4 주석: 직원 계정은 회원가입 없이 생성).
 * SQL seed 대신 코드로 만드는 이유: 비밀번호를 BCrypt로 바꿔 넣어야 하고, 비밀번호를 .env로 바꿀 수 있게 하려고.
 * 이미 같은 이메일이 있으면 아무것도 하지 않는다 (비밀번호도 덮어쓰지 않음).
 */
@Component
public class AdminAccountInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminAccountInitializer.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties properties;

    public AdminAccountInitializer(UserRepository users, PasswordEncoder passwordEncoder, AuthProperties properties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Arrays.asList(properties.admin(), properties.reviewer()).stream() // 설정마다 같은 규칙으로 생성 (#84)
                .filter(Objects::nonNull) // 설정 자체가 없으면 건너뜀
                .forEach(this::createIfAbsent);
    }

    /** 직원 계정 1개: 꺼져 있거나 같은 이메일이 이미 있으면 아무것도 안 함 (#84에서 run 안의 코드를 그대로 옮김) */
    private void createIfAbsent(AuthProperties.Admin admin) {
        if (!admin.enabled()) {
            return;
        }
        String email = User.normalizeEmail(admin.email());
        if (users.existsByEmail(email)) {
            return;
        }
        users.save(User.admin(email, passwordEncoder.encode(admin.password()), admin.name()));
        log.info("직원 계정 생성: {}", email);
    }
}
