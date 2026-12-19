package com.nwpu.taobay.platform.cleanup;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@Profile("platform-db")
@EnableScheduling
@ConditionalOnProperty(
        name = "platform.staff-cleanup-scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class PlatformStaffCleanupScheduling {}
