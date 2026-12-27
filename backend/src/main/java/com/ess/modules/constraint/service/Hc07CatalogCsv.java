package com.ess.modules.constraint.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Small strict two-column UTF-8 reader for the deployment HC-07 catalogs. */
final class Hc07CatalogCsv {
    private Hc07CatalogCsv() {}

    @FunctionalInterface
    interface Row {
        void accept(int lineNumber, String subjectCode, String value);
    }

    static void read(String fileName, String header, Row consumer) {
        Path file = Path.of(fileName);
        if (!file.isAbsolute() || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("HC-07 department catalog must be an absolute path to a regular file.");
        }
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String first = input.readLine();
            if (first != null && first.startsWith("\uFEFF")) {
                first = first.substring(1);
            }
            if (!header.equals(first)) {
                throw invalid(1, "Expected header " + header);
            }
            int lineNumber = 1;
            String line;
            while ((line = input.readLine()) != null) {
                lineNumber++;
                // Check before trim so control characters at the edges cannot disappear.
                if (containsControl(line)) {
                    throw invalid(lineNumber, "Control characters are not allowed.");
                }
                if (line.isBlank()) continue;
                String[] fields = line.split(",", -1);
                if (fields.length != 2) {
                    throw invalid(lineNumber, "Expected two unquoted columns.");
                }
                String subjectCode = normalize(fields[0]);
                if (!isValidCode(subjectCode)) {
                    throw invalid(lineNumber, "Invalid subject code.");
                }
                consumer.accept(lineNumber, subjectCode, fields[1].trim());
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot read HC-07 department catalog as UTF-8.", failure);
        }
    }

    static boolean isValidCode(String normalized) {
        return !normalized.isEmpty() && normalized.length() <= 50 && normalized.indexOf('"') < 0;
    }

    static IllegalArgumentException invalid(int line, String message) {
        return new IllegalArgumentException("HC-07 department catalog, line " + line + ": " + message);
    }

    private static boolean containsControl(String value) {
        return value.codePoints().anyMatch(Character::isISOControl);
    }

    static String normalize(String code) {
        return code == null || containsControl(code) ? "" : code.trim().toUpperCase(Locale.ROOT);
    }
}
