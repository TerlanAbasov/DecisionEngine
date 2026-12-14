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

/** One {@link LiveIncident}, kept for the alert history. */
@Entity
@Table(name = "live_event")
@Getter
@Setter
@NoArgsConstructor
public class LiveEventEntity {
    public static final int DETAIL_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Instant at;

    @Column(nullable = false, length = 32)
    private String kind;

    @Column(length = 16)
    private String symbol;

    @Column(length = DETAIL_LENGTH)
    private String detail;
}
