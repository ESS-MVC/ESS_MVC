package com.ess;

import com.ess.modules.admin.service.RestoreRecoveryMarker;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class EssBackendApplication {

    public static void main(String[] args) {
        RestoreRecoveryMarker.requireSafeStartup(System.getProperty("user.dir"));
        SpringApplication.run(EssBackendApplication.class, args);
    }
}
