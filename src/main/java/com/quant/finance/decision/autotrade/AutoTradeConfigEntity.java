package com.quant.finance.decision.autotrade;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The single settings row of the auto-trading job (id is always 1). */
@Entity
@Table(name = "auto_trade_config")
@Getter
@Setter
@NoArgsConstructor
public class AutoTradeConfigEntity {
    @Id
    private Long id = 1L;

    private boolean enabled;
    private Instant enabledSince;
    private double quantity;

    @Column(name = "order_type", nullable = false, length = 8)
    private String orderType;

    @Column(nullable = false, length = 8)
    private String tif;

    @Column(columnDefinition = "text")
    private String strategyNames;

    @Column(columnDefinition = "text")
    private String symbols;

    private int maxCommandsPerRun;

    @Column(name = "session_mode", nullable = false, length = 16)
    private String sessionMode = "REGULAR";

    /** HH:mm New York time; only for the CUSTOM mode. */
    @Column(name = "session_start", length = 5)
    private String sessionStart;

    @Column(name = "session_end", length = 5)
    private String sessionEnd;

    @Column(name = "skip_after_open_minutes", nullable = false)
    private int skipAfterOpenMinutes = 5;

    @Column(name = "no_entry_before_close_minutes", nullable = false)
    private int noEntryBeforeCloseMinutes = 10;

    private Instant updatedAt;
}
