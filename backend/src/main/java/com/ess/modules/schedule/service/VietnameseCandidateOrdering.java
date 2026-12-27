package com.ess.modules.schedule.service;

import com.ess.modules.student.entity.StudentRegistration;

import java.text.Collator;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Vietnamese surname/given-name ordering, with explicit caller-specific tie policy. */
final class VietnameseCandidateOrdering {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private VietnameseCandidateOrdering() {}

    static Collator newVietnameseCollator() {
        Collator collator = Collator.getInstance(Locale.forLanguageTag("vi-VN"));
        collator.setStrength(Collator.TERTIARY);
        return collator;
    }

    static int compareNames(String first, String second, Collator collator) {
        String[] a = split(first);
        String[] b = split(second);
        int byGivenName = collator.compare(a[0], b[0]);
        return byGivenName != 0 ? byGivenName : collator.compare(a[1], b[1]);
    }

    static String[] split(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return new String[]{"", ""};
        }
        String normalized = WHITESPACE.matcher(fullName.trim()).replaceAll(" ");
        int lastSpace = normalized.lastIndexOf(' ');
        if (lastSpace < 0) {
            return new String[]{normalized, ""};
        }
        String firstName = normalized.substring(lastSpace + 1);
        String middleAndLast = normalized.substring(0, lastSpace);
        return new String[]{firstName, middleAndLast};
    }

    static List<StudentRegistration> sort(List<StudentRegistration> registrations) {
        if (registrations == null || registrations.isEmpty()) {
            return Collections.emptyList();
        }
        Collator viCollator = newVietnameseCollator();

        record CandidateKey(StudentRegistration registration, String[] nameParts) {}
        List<CandidateKey> keyed = new ArrayList<>(registrations.size());
        for (StudentRegistration registration : registrations) {
            keyed.add(new CandidateKey(registration, split(registration.getFullName())));
        }
        keyed.sort((first, second) -> {
            StudentRegistration a = first.registration();
            StudentRegistration b = second.registration();
            int given = viCollator.compare(first.nameParts()[0], second.nameParts()[0]);
            int byName = given != 0 ? given : viCollator.compare(first.nameParts()[1], second.nameParts()[1]);
            if (byName != 0) return byName;

            LocalDate dobA = a.getDateOfBirth();
            LocalDate dobB = b.getDateOfBirth();
            if (dobA != null && dobB != null) {
                int cmpDob = dobA.compareTo(dobB);
                if (cmpDob != 0) return cmpDob;
            } else if (dobA != null) {
                return -1;
            } else if (dobB != null) {
                return 1;
            }

            String mssvA = a.getMssv() != null ? a.getMssv() : "";
            String mssvB = b.getMssv() != null ? b.getMssv() : "";
            return mssvA.compareToIgnoreCase(mssvB);
        });
        List<StudentRegistration> sorted = new ArrayList<>(keyed.size());
        for (CandidateKey key : keyed) {
            sorted.add(key.registration());
        }
        return sorted;
    }

}
