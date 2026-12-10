package com.quant.finance.decision.telegram;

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

/** A strategy (on one symbol, or the whole universe when symbol is null) whose new signals go to Telegram. */
@Entity
@Table(name = "telegram_signal_watch")
@Getter
@Setter
@NoArgsConstructor
public class SignalWatchEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String strategy;

    @Column(length = 16)
    private String symbol;

    @Column(name = "created_by", nullable = false, length = 64)
    private String createdBy;

    @Column(nullable = false)
    private Instant createdAt;
}
