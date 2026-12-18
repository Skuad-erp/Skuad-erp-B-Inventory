package com.skuad.inventory.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** @Scheduled 작업을 켠다: 현장 사용 뒤 보류된 자동 발주 재시도(AutoReplenisher.retryDue) */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
