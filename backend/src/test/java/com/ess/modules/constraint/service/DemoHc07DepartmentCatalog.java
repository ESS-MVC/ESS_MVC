package com.ess.modules.constraint.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Explicit, externally supplied synthetic data. No catalog exists in normal mode. */
@Component
@Profile("ess-hc07-demo")
@ConfigurationProperties(prefix = "app.demo.hc07")
public class DemoHc07DepartmentCatalog implements Hc07DepartmentPolicy.Catalog {
    private Map<String, Long> departmentBySubject = Map.of();

    public Map<String, Long> getDepartmentBySubject() {
        return departmentBySubject;
    }

    public void setDepartmentBySubject(Map<String, Long> configured) {
        Map<String, Long> mapping = new LinkedHashMap<>();
        configured.forEach((rawCode, department) -> {
            String code = normalize(rawCode);
            if (!code.matches("DEMO-[A-Z0-9][A-Z0-9_-]{0,44}") || department == null || department <= 0
                    || mapping.putIfAbsent(code, department) != null) {
                throw new IllegalArgumentException("HC-07 demo requires distinct DEMO-* codes and positive department IDs.");
            }
        });
        departmentBySubject = Map.copyOf(mapping);
    }

    @Override
    public Long departmentIdFor(String subjectCode) {
        return departmentBySubject.get(normalize(subjectCode));
    }

    private static String normalize(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }
}
