package com.quant.finance.decision.autotrade;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AutoTradePauseRepository extends JpaRepository<AutoTradePauseEntity, Long> {

    Optional<AutoTradePauseEntity> findByKindAndName(String kind, String name);
}
