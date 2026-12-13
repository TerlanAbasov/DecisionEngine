package com.quant.finance.decision.data;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The single market-data settings row (id is always 1): which channel backtests and live trading read. */
@Entity
@Table(name = "market_data_settings")
@Getter
@Setter
@NoArgsConstructor
public class MarketDataSettingsEntity {

    @Id
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "backtest_channel", nullable = false)
    private MarketDataChannel backtestChannel;

    @Enumerated(EnumType.STRING)
    @Column(name = "live_channel", nullable = false)
    private MarketDataChannel liveChannel;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by")
    private String updatedBy;
}
