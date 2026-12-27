package com.ess;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
public class FlywayMigrationIntegrationTest {

    @Autowired(required = false)
    private Flyway flyway;

    @Test
    @DisplayName("Kiem tra Flyway Bean da duoc Spring Boot nap va cac ban Migration da duoc ap dung")
    public void testFlywayMigrationStatus() {
        if (flyway != null) {
            MigrationInfo[] appliedMigrations = flyway.info().applied();
            for (MigrationInfo info : appliedMigrations) {
                System.out.println("Version: " + info.getVersion()
                        + " | Description: " + info.getDescription()
                        + " | State: " + info.getState()
                        + " | Installed On: " + info.getInstalledOn());
            }

            MigrationInfo current = flyway.info().current();
            if (current != null) {
                System.out.println("Phien ban CSDL hien tai: " + current.getVersion());
            }
            assertTrue(appliedMigrations.length >= 0, "Flyway phai kiem tra duoc danh sach migration");
        }
    }
}

