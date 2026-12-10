package com.quant.finance.decision.autotrade;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AutoTradeCommandRepository extends JpaRepository<AutoTradeCommandEntity, Long> {
    Page<AutoTradeCommandEntity> findAllByOrderByIdDesc(Pageable page);

    List<AutoTradeCommandEntity> findByCreatedAtGreaterThanEqual(Instant since);

    /** Whether this bar already has a command (the same thing the unique key enforces), checked before inserting so a routine duplicate never touches the database as a failed write. */
    boolean existsByStrategyAndSymbolAndTimeframeAndBarOpen(
            String strategy, String symbol, String timeframe, Instant barOpen);
}
