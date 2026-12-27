package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.student.entity.StudentRegistration;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SeatingDomainSeparationTest {
    @Test
    void seatOrderingKeepsTheBirthdateTieRuleAndSharedVietnameseNameParsing() {
        var younger = StudentRegistration.builder().mssv("001").fullName("Nguyễn Văn An")
                .dateOfBirth(LocalDate.of(2004, 2, 1)).build();
        var older = StudentRegistration.builder().mssv("002").fullName("Nguyễn Văn An")
                .dateOfBirth(LocalDate.of(2003, 2, 1)).build();
        var last = StudentRegistration.builder().mssv("003").fullName("Phạm Văn Bình").build();
        assertArrayEquals(new String[]{"An", "Nguyễn Văn"},
                VietnameseCandidateOrdering.split("  Nguyễn  Văn   An "));
        assertEquals(List.of(older, younger, last), VietnameseCandidateOrdering.sort(List.of(last, younger, older)));
    }

    @Test
    void candidateNumberAllocatorPreservesExistingClaimsAndRange() {
        var known = Set.of("HK126_P101_001", "HK126_P101_003");
        assertEquals(List.of("HK126_P101_002", "HK126_P101_004"),
                StandardCandidateNumbers.allocate("HK1 2026-2027", "P101", 2, known));
        assertEquals(2, known.size());
        assertTrue(StandardCandidateNumbers.format("HK1 2026-2027", "P".repeat(50), 999).length()
                <= StandardCandidateNumbers.MAX_SBD_LENGTH);
        assertThrows(BusinessException.class, () -> StandardCandidateNumbers.format(null, "P101", 1000));
    }

    @Test
    void approvalStopsDragButDoesNotStopPrePublicationSeating() {
        assertTrue(ScheduleMutationPolicy.blocksDrag("APPROVED", false));
        assertFalse(ScheduleMutationPolicy.blocksSeating("APPROVED", false));
        assertTrue(ScheduleMutationPolicy.blocksSeating("PENDING", false));
        assertTrue(ScheduleMutationPolicy.blocksSeating("PUBLISHED", false));
        assertTrue(ScheduleMutationPolicy.blocksDrag("DRAFT", true));
        assertFalse(ScheduleMutationPolicy.blocksDrag("DRAFT", false));
    }
    @Test
    void cachedPrefixMatchesOriginalFormatterForEachSequenceAndRoomShape() {
        for (String term : new String[]{"", "HK1 2026-2027", "2026.1", "Synthetic term 2026"}) {
            for (String room : new String[]{null, "A1.101", "PHONG-" + "X".repeat(70), "??"}) {
                String first = StandardCandidateNumbers.format(term, room, 1);
                String third = StandardCandidateNumbers.format(term, room, 3);
                var expected = java.util.List.of(StandardCandidateNumbers.format(term, room, 2),
                        StandardCandidateNumbers.format(term, room, 4),
                        StandardCandidateNumbers.format(term, room, 5));
                assertEquals(expected, StandardCandidateNumbers.allocate(term,room,3,
                        java.util.Set.of(first.toUpperCase(java.util.Locale.ROOT), third.toUpperCase(java.util.Locale.ROOT))));
            }
        }
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.LOCALE)
    void localizedThreeDigitCandidateNumbersExactlyMatchFormatter() {
        var original = java.util.Locale.getDefault(java.util.Locale.Category.FORMAT);
        try {
            for (String tag : List.of("vi-VN", "en-US", "ar-EG", "fa-IR")) {
                java.util.Locale.setDefault(java.util.Locale.Category.FORMAT, java.util.Locale.forLanguageTag(tag));
                var actual = StandardCandidateNumbers.allocate("HK1 2026-2027", "P101", 999, Set.of());
                assertEquals(999, actual.size());
                for (int n = 1; n <= 999; n++) {
                    assertEquals(StandardCandidateNumbers.format("HK1 2026-2027", "P101", n), actual.get(n-1));
                }
            }
        } finally {
            java.util.Locale.setDefault(java.util.Locale.Category.FORMAT, original);
        }
    }

    @Test
    void precomputedNamePartsPreserveStableVietnameseOrderingAndTieRules() {
        var names = java.util.List.of("  Nguyen   Van An  ", "Nguyễn Văn An", "Trần Thị Ánh",
                "Nguyen Van An", "An", "Đặng Văn Bình", "", "Lê Thị An", "Nguyen Van An");
        java.util.List<StudentRegistration> registrations = new java.util.ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            registrations.add(StudentRegistration.builder().id((long) i + 1).mssv(i % 2 == 0 ? "svA" : "SVA")
                    .fullName(names.get(i)).dateOfBirth(i % 3 == 0 ? java.time.LocalDate.of(2002, 1, 1) : null).build());
        }
        var reference = new java.util.ArrayList<>(registrations);
        var collator = VietnameseCandidateOrdering.newVietnameseCollator();
        reference.sort((a,b) -> {
            int comparison = VietnameseCandidateOrdering.compareNames(a.getFullName(), b.getFullName(), collator);
            if (comparison != 0) return comparison;
            var dobA = a.getDateOfBirth(); var dobB = b.getDateOfBirth();
            if (dobA != null && dobB == null) return -1;
            if (dobA == null && dobB != null) return 1;
            if (dobA != null) {
                comparison = dobA.compareTo(dobB);
                if (comparison != 0) return comparison;
            }
            return a.getMssv().compareToIgnoreCase(b.getMssv());
        });
        assertEquals(reference,VietnameseCandidateOrdering.sort(registrations));
    }

}
