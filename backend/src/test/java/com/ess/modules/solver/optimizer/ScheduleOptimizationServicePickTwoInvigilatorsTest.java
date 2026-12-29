package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.solver.validator.HardConstraintValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Random;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * ESS-56/ESS-178: kiểm thử chọn đúng đội ngũ giám thị theo HC-04, HC-06 và HC-07.
 */
class ScheduleOptimizationServicePickTwoInvigilatorsTest {

    private final ScheduleOptimizationService service = new ScheduleOptimizationService(
            null, null, null, null, null, validator(), null);

    private static HardConstraintValidator validator() {
        var hc07 = new Hc07DepartmentPolicy();

        var validator = new HardConstraintValidator();
        validator.setHc07DepartmentPolicy(hc07);
        return validator;
    }

    private final LocalDate date = LocalDate.of(2026, 12, 20);

    private Invigilator invigilator(long id, Long facultyId, Long departmentId) {
        return Invigilator.builder()
                .id(id)
                .teacherCode("GV" + id)
                .fullName("GV " + id)
                .facultyId(facultyId)
                .departmentId(departmentId)
                .maxDutySlots(8)
                .isActive(true)
                .build();
    }

    private List<Invigilator> pick(Subject subject, List<Invigilator> pool) {
        return pick(service, subject, pool);
    }

    private List<Invigilator> pick(ScheduleOptimizationService solver, Subject subject, List<Invigilator> pool) {
        return solver.pickInvigilators(subject, pool, date, 1, Set.of(), List.of(), Map.of(), Set.of());
    }

    @Test
    @DisplayName("Auto HC-07: COMPUTER_PRACTICE Kinh tế & Kế toán chọn 2 GV cùng khoa/bộ môn, không chọn cùng khoa khác bộ môn hay khoa CNTT")
    void pickTwoInvigilators_ComputerPracticeKinhTeUsesSameDepartmentAndFaculty() {
        Subject subject = Subject.builder()
                .id(1L).subjectCode("SYN-ECO-LAB").responsibleDepartmentId(20L)
                .subjectName("Thực hành máy tính")
                .faculty("Kinh tế & Kế toán")
                .examFormat("COMPUTER_PRACTICE")
                .isGeneral(false)
                .build();

        Invigilator ktSameDept = invigilator(1L, 3L, 20L);
        Invigilator ktSameDept2 = invigilator(2L, 3L, 20L);
        Invigilator itWrongFaculty = invigilator(3L, 1L, 10L);
        Invigilator ktOtherDept = invigilator(4L, 3L, 30L);

        List<Invigilator> picked = pick(subject, List.of(ktOtherDept, invigilator(5L, 3L, 30L), ktSameDept, ktSameDept2, itWrongFaculty));

        assertThat(picked).extracting(Invigilator::getId).containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("Môn đại cương trắc nghiệm chọn 1 GV thuộc đúng khoa phụ trách")
    void pickTwoInvigilators_GeneralSubjectRequiresOwner() {
        Subject subject = Subject.builder()
                .id(2L)
                .subjectName("Pháp luật đại cương")
                .faculty("Kinh tế & Kế toán")
                .examFormat("MULTIPLE_CHOICE")
                .isGeneral(true)
                .build();

        List<Invigilator> picked = pick(subject,
                List.of(invigilator(1L, 1L, 10L), invigilator(2L, 3L, 20L),
                        invigilator(3L, 1L, 10L), invigilator(4L, 3L, 20L)));

        assertThat(picked).extracting(Invigilator::getId).containsExactly(2L);
        subject.setFaculty("Chung");
        assertThat(pick(subject, List.of(invigilator(1L, 1L, 10L)))).isEmpty();
    }

    @Test
    @DisplayName("Auto HC-06: Toán Cao Cấp chọn đúng 1 GV khoa Toán, không chọn Kinh tế")
    void pickTwoInvigilators_ToanCaoCapRequiresMathFaculty() {
        Subject subject = Subject.builder()
                .id(3L)
                .subjectName("Toán Cao Cấp")
                .faculty("Toán & Thống kê")
                .examFormat("MULTIPLE_CHOICE")
                .isGeneral(true)
                .build();

        List<Invigilator> picked = pick(subject,
                List.of(invigilator(2L, 3L, 20L), invigilator(1L, 2L, 10L)));

        assertThat(picked).extracting(Invigilator::getId).containsExactly(1L);
    }

    @Test
    @DisplayName("Auto HC-07: môn ORAL đại cương vẫn giữ ràng buộc bộ môn, không lấy 2 người đầu")
    void pickTwoInvigilators_GeneralOralRequiresSameDepartment() {
        Subject subject = Subject.builder()
                .id(5L).subjectCode("SYN-GEN-ORAL").responsibleDepartmentId(10L)
                .subjectName("Đại cương thực hành")
                .faculty("CNTT")
                .examFormat("ORAL")
                .isGeneral(true)
                .build();

        List<Invigilator> picked = pick(subject,
                List.of(invigilator(1L, 1L, 10L), invigilator(2L, 1L, 20L)));

        assertThat(picked).isEmpty();
        assertThat(pick(subject, List.of(invigilator(1L, 1L, 10L), invigilator(3L, 1L, 10L))))
                .extracting(Invigilator::getId).containsExactly(1L, 3L);
    }

    @Test
    @DisplayName("Auto HC-06: môn chuyên ngành CNTT chọn 2 GV khoa CNTT, không chọn Kinh tế")
    void pickTwoInvigilators_NonPracticalRequiresSubjectFaculty() {
        Subject subject = Subject.builder()
                .id(4L)
                .subjectName("Cơ sở dữ liệu")
                .faculty("Công nghệ Thông tin")
                .examFormat("ESSAY")
                .isGeneral(false)
                .build();

        List<Invigilator> picked = pick(subject,
                List.of(invigilator(1L, 3L, 20L), invigilator(2L, 3L, 20L),
                        invigilator(3L, 1L, 10L), invigilator(4L, 1L, 50L)));

        assertThat(picked).extracting(Invigilator::getId).containsExactly(3L, 4L);
    }
    @Test
    void v32OracleSearchesForTwoDistinctEligibleProctorsFromTheOwnerDepartment() {
        var solver = solver(new Hc07DepartmentPolicy());
        var subject = Subject.builder().id(1L).subjectCode("SYN-ORAL").examFormat("ORAL").faculty("CNTT")
                .responsibleDepartmentId(22L).build();
        var first = invigilator(1, 1L, 11L);
        var second = invigilator(2, 1L, 22L);
        var matching = invigilator(3, 1L, 22L);
        var missingDepartment = invigilator(4, 1L, 0L);
        assertThat(pick(solver, subject, List.of(first, second, matching, missingDepartment)))
                .extracting(Invigilator::getId).containsExactly(2L, 3L);
        assertThat(pick(solver, subject, List.of(first, second, missingDepartment))).isEmpty();
        subject.setResponsibleDepartmentId(null);
        assertThat(pick(solver, subject, List.of(second, matching))).isEmpty();
    }

    @Test
    void essayChoosesDifferentDepartmentsAndStillEnforcesTheFacultyRule() {
        var solver = solver(new Hc07DepartmentPolicy());
        var subject = Subject.builder().id(1L).subjectCode("SYN-ESSAY").examFormat("ESSAY").faculty("CNTT").build();
        var first = invigilator(1, 1L, 21L);
        var sameDepartment = invigilator(2, 1L, 21L);
        var wrongFaculty = invigilator(3, 3L, 24L);
        var differentDepartment = invigilator(4, 1L, 24L);
        assertThat(pick(solver, subject, List.of(first, sameDepartment, wrongFaculty, differentDepartment)))
                .extracting(Invigilator::getId).containsExactly(1L, 4L);
        assertThat(pick(solver, subject, List.of(first, sameDepartment, wrongFaculty))).isEmpty();
    }

    @Test
    void twoEssayRoomsDoNotGreedilyStrandTwoProctorsFromTheSameDepartment() {
        var essay = Subject.builder().examFormat("ESSAY").faculty("CNTT").build();
        var requirement = new Hc07DepartmentPolicy().resolve(essay);
        var a = invigilator(1, 1L, 10L);
        var b = invigilator(2, 1L, 20L);
        var c1 = invigilator(3, 1L, 30L);
        var c2 = invigilator(4, 1L, 30L);
        var wrongFaculty = invigilator(5, 3L, 20L);
        var noDepartment = invigilator(6, 1L, null);

        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                List.of(a, b, c1, c2), 2, () -> {}))
                .satisfies(teams -> {
                    assertThat(teams).hasSize(2).allSatisfy(team ->
                            assertThat(team).hasSize(2).allSatisfy(proctor -> assertThat(proctor).isIn(a, b, c1, c2)));
                    assertThat(teams.stream().flatMap(List::stream)).containsExactlyInAnyOrder(a, b, c1, c2);
                    assertThat(teams).allSatisfy(team ->
                            assertThat(team.get(0).getDepartmentId()).isNotEqualTo(team.get(1).getDepartmentId()));
                });
        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                List.of(a, c1, c2, c1, wrongFaculty, noDepartment), 2, () -> {}))
                .isEmpty();
    }

    @Test
    void essayTeamsNeverInferOwnerFromPairFacultyAndStillSupportKnownOwners() {
        var essay = Subject.builder().examFormat("ESSAY").faculty("Synthetic unmapped").build();
        var requirement = new Hc07DepartmentPolicy().resolve(essay);
        var itA = invigilator(1, 1L, 10L);
        var econB = invigilator(2, 3L, 20L);
        var itC = invigilator(3, 1L, 30L);
        var econC = invigilator(4, 3L, 30L);
        var roster = List.of(itA, econB, itC, econC);
        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                roster, 2, () -> {})).isEmpty();
        essay.setFaculty("CNTT");
        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                roster, 1, () -> {})).containsExactly(List.of(itA, itC));
        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                roster, 2, () -> {})).isEmpty();
        essay.setFaculty("Kinh tế & Kế toán");
        assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement,
                roster, 1, () -> {})).containsExactly(List.of(econB, econC));
    }

    @Test
    void fourteenEssayRoomsProveInfeasibleQuicklyWhenFacultySplitsTheLastPair() {
        var essay = Subject.builder().examFormat("ESSAY").isGeneral(false).faculty("CNTT").build();
        var requirement = new Hc07DepartmentPolicy().resolve(essay);
        var roster = new ArrayList<Invigilator>();
        for (long i = 1; i <= 26; i++) roster.add(invigilator(i, 1L, i <= 13 ? 10L : 20L));
        roster.add(invigilator(27, 1L, 30L));
        roster.add(invigilator(28, 3L, 40L));
        assertThat(requirement.availableProctors(roster)).isEqualTo(28);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement, roster, 14, () -> {})).isEmpty());
        // Replacing the 28th candidate with one in the subject's faculty
        // creates a feasible later slot; no pairing may be lost because the prior slot is impossible.
        roster.set(27, invigilator(29, 1L, 40L));
        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertThat(ScheduleOptimizationService.pickEssayRoomTeams(essay, requirement, roster, 14, () -> {})).hasSize(14));
    }

    @Test
    void polynomialFallbackMatchesSmallGraphOracleIncludingOddCycles() {
        Random random = new Random(5707L);
        for (int example = 0; example < 480; example++) {
            int size = 3 + random.nextInt(6);
            boolean[][] edges = new boolean[size][size];
            for (int i = 0; i < size; i++) {
                for (int j = i + 1; j < size; j++) edges[j][i] = edges[i][j] = random.nextBoolean();
            }
            int expected = brutePairCount(edges, (1 << size) - 1);
            for (int rooms = 1; rooms <= size / 2; rooms++) {
                int[] matching = ProctorPairMatching.complete(size, rooms, (a, b) -> edges[a][b], () -> {});
                assertEquals(rooms <= expected, matching.length != 0, "graph " + example + ", rooms " + rooms);
                if (matching.length == 0) continue;
                int pairs = 0;
                for (int i = 0; i < size; i++) {
                    int other = matching[i];
                    if (other < 0) continue;
                    assertEquals(i, matching[other]);
                    assertThat(edges[i][other]).isTrue();
                    if (other > i) pairs++;
                }
                assertEquals(rooms, pairs);
            }
        }
    }

    private static int brutePairCount(boolean[][] edges, int free) {
        if (free == 0) return 0;
        int first = Integer.numberOfTrailingZeros(free);
        int rest = free & ~(1 << first);
        int best = brutePairCount(edges, rest);
        for (int j = first + 1; j < edges.length; j++) {
            if (edges[first][j] && (rest & (1 << j)) != 0) {
                best = Math.max(best, 1 + brutePairCount(edges, rest & ~(1 << j)));
            }
        }
        return best;
    }

    private static ScheduleOptimizationService solver(Hc07DepartmentPolicy policy) {
        var validator = new HardConstraintValidator();
        validator.setHc07DepartmentPolicy(policy);
        return new ScheduleOptimizationService(null, null, null, null, null, validator, null);
    }

}