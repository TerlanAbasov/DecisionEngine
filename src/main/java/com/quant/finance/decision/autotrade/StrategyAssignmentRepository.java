package com.quant.finance.decision.autotrade;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StrategyAssignmentRepository extends JpaRepository<StrategyAssignmentEntity, Long> {

    List<StrategyAssignmentEntity> findAllByOrderByPositionAsc();
}
