package com.quant.finance.decision.telegram;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SignalWatchRepository extends JpaRepository<SignalWatchEntity, Long> {

    List<SignalWatchEntity> findAllByOrderByStrategyAscSymbolAsc();

    Optional<SignalWatchEntity> findByStrategyAndSymbol(String strategy, String symbol);

    Optional<SignalWatchEntity> findByStrategyAndSymbolIsNull(String strategy);
}
