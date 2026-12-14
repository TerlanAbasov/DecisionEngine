package com.quant.finance.decision.autotrade;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface LiveEventRepository extends JpaRepository<LiveEventEntity, Long> {

    Page<LiveEventEntity> findByKindIn(List<String> kinds, Pageable pageable);

    List<LiveEventEntity> findByAtGreaterThanEqual(Instant since);

    @Modifying
    @Transactional
    @Query("delete from LiveEventEntity e where e.at < :before")
    int deleteOlderThan(Instant before);
}
