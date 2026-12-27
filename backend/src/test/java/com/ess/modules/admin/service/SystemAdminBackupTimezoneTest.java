package com.ess.modules.admin.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SystemAdminBackupTimezoneTest {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant BEFORE_VIETNAM_MIDNIGHT = Instant.parse("2026-12-22T16:59:59Z");

    @Test
    void dailyBackupUsesConfiguredVietnamMidnightByDefault() throws Exception {
        Scheduled backup = backupSchedule();
        MockEnvironment config = applicationConfig();

        assertEquals("0 0 0 * * *", backup.cron());
        assertEquals("Asia/Ho_Chi_Minh", config.getRequiredProperty("app.timezone"));
        ZoneId configuredZone = ZoneId.of(config.resolveRequiredPlaceholders(backup.zone()));
        assertEquals(VIETNAM, configuredZone);

        CronExpression cron = CronExpression.parse(backup.cron());
        ZonedDateTime midnight = cron.next(BEFORE_VIETNAM_MIDNIGHT.atZone(configuredZone));
        assertEquals(ZonedDateTime.of(LocalDateTime.of(2026, 12, 23, 0, 0), VIETNAM), midnight);
        assertEquals(Instant.parse("2026-12-22T17:00:00Z"), midnight.toInstant());
        assertEquals(Instant.parse("2026-12-23T17:00:00Z"), cron.next(midnight).toInstant());
    }

    @Test
    void appTimezoneOverrideMovesTheBackupToMidnightUtc() throws Exception {
        Scheduled backup = backupSchedule();
        MockEnvironment config = applicationConfig().withProperty("APP_TIMEZONE", "UTC");

        assertEquals("UTC", config.getRequiredProperty("app.timezone"));
        ZoneId configuredZone = ZoneId.of(config.resolveRequiredPlaceholders(backup.zone()));
        ZonedDateTime midnight = CronExpression.parse(backup.cron())
                .next(BEFORE_VIETNAM_MIDNIGHT.atZone(configuredZone));
        assertEquals(Instant.parse("2026-12-23T00:00:00Z"), midnight.toInstant());
        assertEquals(LocalDateTime.of(2026, 12, 23, 7, 0), midnight.withZoneSameInstant(VIETNAM).toLocalDateTime());
    }

    private static Scheduled backupSchedule() throws NoSuchMethodException {
        Scheduled backup = SystemAdminService.class.getMethod("runScheduledDailyBackup").getAnnotation(Scheduled.class);
        assertNotNull(backup);
        assertEquals("${app.timezone:Asia/Ho_Chi_Minh}", backup.zone(), "Bind the existing application zone, not the host zone");
        return backup;
    }

    private static MockEnvironment applicationConfig() throws IOException {
        MockEnvironment config = new MockEnvironment();
        for (var properties : new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))) {
            config.getPropertySources().addLast(properties);
        }
        return config;
    }
}
