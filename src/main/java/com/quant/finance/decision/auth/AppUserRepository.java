package com.quant.finance.decision.auth;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUserEntity, Long> {

    Optional<AppUserEntity> findByUsername(String username);

    boolean existsByUsername(String username);

    List<AppUserEntity> findAllByOrderByUsernameAsc();

    Optional<AppUserEntity> findByTelegramUserId(Long telegramUserId);
}
