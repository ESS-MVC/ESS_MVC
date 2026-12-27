package com.ess.modules.constraint.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only HC-07 snapshot from the operator's approved subject catalog. */
@Component
@Conditional(ConfiguredHc07DepartmentCatalog.CatalogFileConfigured.class)
public final class ConfiguredHc07DepartmentCatalog implements Hc07DepartmentPolicy.Catalog {
    private static final String FILE_PROPERTY = "app.hc07.department-catalog-file";
    private static final String HEADER = "subject_code,department_id";
    private final Map<String, Long> bySubject;

    public ConfiguredHc07DepartmentCatalog(@Value("${" + FILE_PROPERTY + "}") String fileName) {
        Map<String, Long> mapping = new LinkedHashMap<>();
        Hc07CatalogCsv.read(fileName, HEADER, (line, code, value) -> {
            long department = parseDepartment(value, line);
            if (mapping.putIfAbsent(code, department) != null) {
                throw Hc07CatalogCsv.invalid(line, "Duplicate subject code.");
            }
        });
        if (mapping.isEmpty()) {
            throw Hc07CatalogCsv.invalid(2, "At least one mapping is required when the catalog is configured.");
        }
        bySubject = Map.copyOf(mapping);
    }

    static final class CatalogFileConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            // A path property has no Boolean off value: "false" is an invalid path, not an absent property.
            return context.getEnvironment().containsProperty(FILE_PROPERTY);
        }
    }

    @Override
    public Long departmentIdFor(String subjectCode) {
        return bySubject.get(Hc07CatalogCsv.normalize(subjectCode));
    }

    private static long parseDepartment(String value, int line) {
        if (value.matches("[0-9]{1,19}")) {
            try {
                long department = Long.parseLong(value);
                if (department > 0) {
                    return department;
                }
            } catch (NumberFormatException ignored) {
                // Oversized department IDs are invalid; report the input line, not the raw data.
            }
        }
        throw Hc07CatalogCsv.invalid(line, "Department ID must be a positive BIGINT.");
    }

}
