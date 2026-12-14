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

/** A strategy or symbol auto-trading skips while it stays on; (kind, name) is unique. */
@Entity
@Table(name = "auto_trade_pause")
@Getter
@Setter
@NoArgsConstructor
public class AutoTradePauseEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 16)
    private String kind;

    @Column(nullable = false)
    private String name;

    private String pausedBy;

    @Column(nullable = false)
    private Instant pausedAt;
}
