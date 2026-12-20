package com.quant.finance.decision.autotrade;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One row of the strategy plan: a strategy and the tickers it runs on (comma-separated); strategy_name is unique. */
@Entity
@Table(name = "strategy_assignment")
@Getter
@Setter
@NoArgsConstructor
public class StrategyAssignmentEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "strategy_name", nullable = false)
    private String strategyName;

    @Column(nullable = false, columnDefinition = "text")
    private String symbols;

    private boolean enabled;

    @Column(nullable = false)
    private int position;

    private String updatedBy;

    @Column(nullable = false)
    private Instant updatedAt;
}
