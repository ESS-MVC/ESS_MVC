package com.ess.modules.constraint.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Immutable teaching assignments from an explicit operator-provided UTF-8 CSV. */
@Component
@Conditional(ConfiguredHc07TeachingCatalog.CatalogFileConfigured.class)
public final class ConfiguredHc07TeachingCatalog implements Hc07DepartmentPolicy.TeachingCatalog {
    private static final String FILE_PROPERTY = "app.hc07.teaching-catalog-file";
    private static final String HEADER = "subject_code,teacher_code";
    private final Map<String, Set<String>> bySubject;

    public ConfiguredHc07TeachingCatalog(@Value("$"+"{" + FILE_PROPERTY + "}") String fileName) {
        Map<String, Set<String>> mapping = new LinkedHashMap<>();
        Hc07CatalogCsv.read(fileName, HEADER, (line, code, value) -> {
            String teacherCode = Hc07CatalogCsv.normalize(value);
            if (!Hc07CatalogCsv.isValidCode(teacherCode)) {
                throw Hc07CatalogCsv.invalid(line, "Invalid teacher code.");
            }
            Set<String> teachers = mapping.computeIfAbsent(code, ignored -> new LinkedHashSet<>());
            if (!teachers.add(teacherCode)) {
                throw Hc07CatalogCsv.invalid(line, "Duplicate subject and teacher code.");
            }
        });
        if (mapping.isEmpty()) {
            throw Hc07CatalogCsv.invalid(2, "At least one teaching assignment is required when the catalog is configured.");
        }
        mapping.replaceAll((code, teachers) -> Set.copyOf(teachers));
        bySubject = Map.copyOf(mapping);
    }

    @Override
    public Set<String> teacherCodesFor(String subjectCode) {
        return bySubject.getOrDefault(Hc07CatalogCsv.normalize(subjectCode), Set.of());
    }

    static final class CatalogFileConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return context.getEnvironment().containsProperty(FILE_PROPERTY);
        }
    }
}
