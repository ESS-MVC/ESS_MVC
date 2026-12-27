package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.StudentEnrollment;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Checks the seat and enrollment invariants of the persisted placement before publication. */
final class PublicationEnrollmentCoverage {
    private PublicationEnrollmentCoverage() {}

    static VerifiedAssignments verifyPlacement(List<ExamSession> sessions) {
        VerifiedAssignments assignments = collectUniqueAssignments(sessions);
        requirePhysicalSeats(sessions);
        return assignments;
    }

    static void requireComplete(String term, Set<String> effectiveScope, List<ExamSession> sessions,
            List<StudentEnrollment> enrollments) {
        collectUniqueAssignments(sessions).requireComplete(term, effectiveScope, enrollments);
    }

    static final class VerifiedAssignments {
        private final Set<Assignment> assigned;

        private VerifiedAssignments(Set<Assignment> assigned) {
            this.assigned = assigned;
        }

        void requireComplete(String term, Set<String> effectiveScope, List<StudentEnrollment> enrollments) {
            Set<Assignment> missing = new LinkedHashSet<>();
            Set<String> missingSubjects = new LinkedHashSet<>();
            Set<String> enrolledSubjects = new HashSet<>();
            Set<Assignment> eligible = new HashSet<>();
            for (StudentEnrollment enrollment : enrollments) {
                if (enrollment.getSemesterId() == null || !enrollment.getSemesterId().trim().equalsIgnoreCase(term)
                        || enrollment.getSubjectCode() == null || enrollment.getSubjectCode().isBlank()
                        || enrollment.getStudentCode() == null || enrollment.getStudentCode().isBlank()) {
                    continue;
                }
                String subject = normalize(enrollment.getSubjectCode());
                if (!effectiveScope.isEmpty() && !effectiveScope.contains(subject)) {
                    continue;
                }
                enrolledSubjects.add(subject);
                if (!Boolean.TRUE.equals(enrollment.getIsEligible())) {
                    continue;
                }
                var required = new Assignment(subject, normalize(enrollment.getStudentCode()));
                eligible.add(required);
                if (!assigned.contains(required)) {
                    missing.add(required);
                    missingSubjects.add(subject);
                }
            }
            if (!missing.isEmpty()) {
                throw conflict("Không thể công bố lịch thi do thiếu " + missingSubjects.size()
                        + " môn (" + missingSubjects + ") với " + missing.size()
                        + " lượt sinh viên đủ điều kiện chưa được xếp trong học kỳ " + term + ".");
            }

            // Registration-only legacy subjects have no enrollment authority for this term.
            // With an enrollment roster, including an all-ineligible one, check both directions.
            Set<String> unexpectedSubjects = new TreeSet<>();
            int unexpectedCount = 0;
            for (Assignment assignment : assigned) {
                if (enrolledSubjects.contains(assignment.subject()) && !eligible.contains(assignment)) {
                    unexpectedSubjects.add(assignment.subject());
                    unexpectedCount++;
                }
            }
            if (unexpectedCount > 0) {
                throw conflict("Không thể công bố lịch thi do có " + unexpectedCount
                        + " lượt sinh viên đã xếp nhưng không có đăng ký đủ điều kiện trong học kỳ "
                        + term + " cho các môn " + unexpectedSubjects + ".");
            }
        }
    }

    private static VerifiedAssignments collectUniqueAssignments(List<ExamSession> sessions) {
        Set<Assignment> assigned = new HashSet<>();
        for (ExamSession session : sessions) {
            if (session.getRegistrations() == null || session.getRegistrations().isEmpty()) {
                continue;
            }
            String code = session.getSubject() == null ? null : session.getSubject().getSubjectCode();
            if (code == null || code.isBlank()) {
                throw conflict("Ca thi có thí sinh nhưng thiếu mã môn.");
            }
            String subject = normalize(code);
            for (var registration : session.getRegistrations()) {
                if (registration == null || registration.getMssv() == null || registration.getMssv().isBlank()) {
                    throw conflict("Ca thi có thí sinh thiếu MSSV.");
                }
                String student = normalize(registration.getMssv());
                if (!assigned.add(new Assignment(subject, student))) {
                    throw conflict("Trùng phân công thí sinh: " + subject + " / " + student);
                }
            }
        }
        return new VerifiedAssignments(assigned);
    }

    private static void requirePhysicalSeats(List<ExamSession> sessions) {
        Map<RoomSlot, Long> occupancy = new HashMap<>();
        for (ExamSession session : sessions) {
            int registered = session.getRegistrations() == null ? 0 : session.getRegistrations().size();
            if (registered == 0) {
                continue;
            }
            var room = session.getRoom();
            int capacity = room == null ? 0 : room.getCapacity();
            if (registered > capacity) {
                String code = room == null ? "chưa xác định" : room.getRoomCode();
                throw conflict("[HC-03] Phòng " + code + " vượt sức chứa (" + registered + "/" + capacity + " thí sinh).");
            }
            if (room.getId() != null && session.getExamDate() != null) {
                var key = new RoomSlot(room.getId(), session.getExamDate(), session.getTimeSlot());
                long total = occupancy.merge(key, (long) registered, Long::sum);
                if (total > capacity) {
                    throw conflict("[HC-03] Tổng thí sinh cùng ngày và ca tại phòng " + room.getRoomCode()
                            + " vượt sức chứa (" + total + "/" + capacity + " thí sinh).");
                }
            }
        }
    }

    private static String normalize(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(HttpStatus.CONFLICT.value(), message);
    }

    private record Assignment(String subject, String student) {}
    private record RoomSlot(Long roomId, LocalDate date, int timeSlot) {}
}
