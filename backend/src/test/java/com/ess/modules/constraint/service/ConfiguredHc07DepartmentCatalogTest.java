package com.ess.modules.constraint.service;

import com.ess.modules.constraint.entity.ConstraintConfig;
import com.ess.modules.constraint.repository.ConstraintConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.lecturer.service.FacultyNameResolver;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfiguredHc07DepartmentCatalogTest {
    private static final String HEADER = "subject_code,department_id\n";
    private static final String TEACHING_FILE = "app.hc07.teaching-catalog-file=";
    private static final String FILE = "app.hc07.department-catalog-file=";
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final Room ROOM = Room.builder().id(1L).roomType("STANDARD").capacity(30).build();
    private static final Room LAB = Room.builder().id(2L).roomType("LAB").capacity(30).build();

    @TempDir
    Path temporaryDirectory;

    @Configuration(proxyBeanMethods = false)
    @Import({Hc07DepartmentPolicy.class, ConfiguredHc07DepartmentCatalog.class, ConfiguredHc07TeachingCatalog.class,
            ConstraintConfigService.class, HardConstraintValidator.class, ReplacementCandidateService.class})
    static class Wiring {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Wiring.class)
            .withBean(ConstraintConfigRepository.class, ConfiguredHc07DepartmentCatalogTest::staleHardFlagRepository)
            .withBean(InvigilatorRepository.class, () -> mock(InvigilatorRepository.class))
            .withBean(ExamSessionRepository.class, () -> mock(ExamSessionRepository.class))
            .withBean(WithdrawRequestRepository.class, () -> mock(WithdrawRequestRepository.class))
            .withBean(LecturerBusyTimeRepository.class, () -> mock(LecturerBusyTimeRepository.class))
            .withBean(FacultyNameResolver.class, () -> mock(FacultyNameResolver.class));

    @Test
    void noFileDoesNotLoadDemoOrDisableMandatoryRule() {
        runner.withPropertyValues("app.demo.hc07.department-by-subject[DEMO-HC07]=77").run(context -> {
            assertThat(context).doesNotHaveBean(Hc07DepartmentPolicy.Catalog.class);
            var validator = context.getBean(HardConstraintValidator.class);
            var missing = exam(subject("DEMO-HC07", "ORAL"), ROOM, proctor(1, 77L), proctor(2, 77L));
            assertThat(check(validator, missing)).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
        });
    }

    @Test
    void configuredCsvParsesButAllConsumersRequireV32WithoutFallback() throws IOException {
        Path path = file("\uFEFF" + HEADER + " ess-test-oral ,77\nESS-TEST-LAB,88\n");
        runner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-hc07", Map.of(
                        "APP_HC07_DEPARTMENT_CATALOG_FILE", path.toString())))).run(context -> {
            assertThat(context).hasSingleBean(Hc07DepartmentPolicy.Catalog.class);
            var policy = context.getBean(Hc07DepartmentPolicy.class);
            var validator = context.getBean(HardConstraintValidator.class);
            var candidates = context.getBean(ReplacementCandidateService.class);

            var oral = subject("ESS-TEST-ORAL", "ORAL");
            oral.setResponsibleDepartmentId(77L);
            var lab = subject("ESS-TEST-LAB", "COMPUTER_PRACTICE");
            lab.setResponsibleDepartmentId(88L);
            var missing = subject("ESS-TEST-ORAL", "ORAL"); // CSV has this subject, but its V32 field is null.
            var validOral = exam(oral, ROOM, proctor(1, 77L), proctor(2, 77L));
            var validLab = exam(lab, LAB, proctor(1, 88L), proctor(2, 88L));
            var bothWrongButEqual = exam(oral, ROOM, proctor(1, 88L), proctor(2, 88L));
            var oneWrong = exam(lab, LAB, proctor(1, 88L), proctor(2, 77L));
            var noMapping = exam(missing, ROOM, proctor(1, 77L), proctor(2, 77L));
            var noProctorDepartment = exam(oral, ROOM, proctor(1, 77L), proctor(2, null));

            assertThat(check(validator, validOral)).isEmpty();
            assertThat(check(validator, validLab)).isEmpty();
            assertThat(check(validator, bothWrongButEqual)).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(check(validator, oneWrong)).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(check(validator, noProctorDepartment)).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(check(validator, noMapping)).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
            assertThat(validator.validateDragDrop(validOral, DAY, 1, ROOM, List.of())).isEmpty();
            assertMandatoryDragParity(validator, validOral, ROOM);
            assertMandatoryDragParity(validator, validLab, LAB);
            assertMandatoryDragParity(validator, bothWrongButEqual, ROOM);
            assertMandatoryDragParity(validator, oneWrong, LAB);
            assertMandatoryDragParity(validator, noMapping, ROOM);
            assertMandatoryDragParity(validator, noProctorDepartment, ROOM);
            assertThat(validator.validateDragDrop(bothWrongButEqual, DAY, 1, ROOM, List.of()))
                    .extracting(Conflict::getConflictType).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(validator.validateDragDrop(noMapping, DAY, 1, ROOM, List.of()))
                    .extracting(Conflict::getConflictType).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);

            var batch = validator.resolveHc07Requirements(List.of(oral, lab, missing));
            assertThat(batch.get(oral).departmentId()).isEqualTo(77L);
            assertThat(batch.get(lab).departmentId()).isEqualTo(88L);
            assertThat(batch.get(missing).unresolved()).isTrue();
            assertThat(policy.resolve(oral)).isEqualTo(batch.get(oral));
            assertThat(policy.resolve(subject((char) 0 + "ESS-TEST-ORAL", "ORAL")).unresolved()).isTrue();
            assertThat(candidates.isEligibleForSession(proctor(3, 77L), validOral, proctor(1, 77L))).isTrue();
            assertThat(candidates.isEligibleForSession(proctor(3, 88L), validOral, proctor(1, 77L))).isFalse();
            assertThat(candidates.isEligibleForSession(proctor(3, 77L), noMapping, proctor(1, 77L))).isFalse();
        });
    }

    @Test
    void legacySameDepartmentModeDoesNotBypassV32OrInventAnOwner() {
        runner.withPropertyValues("app.hc07.mode=SAME_DEPARTMENT").run(context -> {
            var subject = subject("NO-CATALOG", "ORAL");
            var first = proctor(1, 77L);
            var second = proctor(2, 77L);
            var sameDepartment = exam(subject, ROOM, first, second);
            var validator = context.getBean(HardConstraintValidator.class);
            var candidates = context.getBean(ReplacementCandidateService.class);
            assertThat(context).doesNotHaveBean(Hc07DepartmentPolicy.Catalog.class);
            assertThat(context.getBean(ConstraintConfigService.class).getHardConstraints().getFirst().getHc07Mode())
                    .isEqualTo("RESPONSIBLE_DEPARTMENT");
            assertThat(check(validator, sameDepartment)).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
            assertMandatoryDragParity(validator, sameDepartment, ROOM);
            assertThat(candidates.isEligibleForSession(proctor(4, 77L), sameDepartment, first)).isFalse();
            subject.setResponsibleDepartmentId(77L);
            assertThat(check(validator, sameDepartment)).isEmpty();
            assertThat(candidates.isEligibleForSession(proctor(4, 77L), sameDepartment, first)).isTrue();
            for (Long departmentId : java.util.Arrays.asList(88L, 0L, -1L, null)) {
                var invalid = exam(subject, ROOM, first, proctor(3, departmentId));
                assertMandatoryDragParity(validator, invalid, ROOM);
                assertThat(check(validator, invalid)).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            }
        });
    }

    @Test
    void legacyTeachingModeAndCsvCannotBypassTheV32Owner() throws IOException {
        Path teaching = Files.writeString(temporaryDirectory.resolve("teaching.csv"),
                "\uFEFFsubject_code,teacher_code\n synth-oral , gv1 \nSYNTH-ORAL,GV2\n");
        Path department = file(HEADER + "SYNTH-ORAL,77\nMISSING-TEACHING,77\n");
        runner.withPropertyValues("app.hc07.mode=TEACHING_LECTURERS", TEACHING_FILE + teaching, FILE + department)
                .run(context -> {
            var oral = subject("SYNTH-ORAL", "ORAL");
            oral.setResponsibleDepartmentId(77L);
            var missing = subject("MISSING-TEACHING", "ORAL");
            var first = proctor(1, 77L);
            var listedTeacherFromWrongDepartment = proctor(2, 88L);
            var unlistedTeacherFromCorrectDepartment = proctor(3, 77L);
            var validator = context.getBean(HardConstraintValidator.class);
            assertThat(context.getBean(ConstraintConfigService.class).getHardConstraints().getFirst().getHc07Mode())
                    .isEqualTo("RESPONSIBLE_DEPARTMENT");
            var invalid = exam(oral, ROOM, first, listedTeacherFromWrongDepartment);
            var valid = exam(oral, ROOM, first, unlistedTeacherFromCorrectDepartment);
            var noMapping = exam(missing, ROOM, first, unlistedTeacherFromCorrectDepartment);
            assertThat(check(validator, invalid)).containsExactly(Hc07DepartmentPolicy.MISMATCH);
            assertThat(check(validator, valid)).isEmpty();
            assertThat(check(validator, noMapping)).containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
            assertMandatoryDragParity(validator, invalid, ROOM);
            assertMandatoryDragParity(validator, valid, ROOM);
            assertMandatoryDragParity(validator, noMapping, ROOM);
        });
    }

    @Test
    void teachingModeWithNoFileFailsClosedForTheSubject() {
        runner.withPropertyValues("app.hc07.mode=TEACHING_LECTURERS").run(context -> {
            assertThat(context).doesNotHaveBean(Hc07DepartmentPolicy.TeachingCatalog.class);
            var subject = subject("SYNTH-MISSING", "ORAL");
            var validator = context.getBean(HardConstraintValidator.class);
            assertThat(check(validator, exam(subject, ROOM, proctor(1, 10L), proctor(2, 10L))))
                    .containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "S,GV1\ns,gv1\n", "S,\n", "S,GV1,GV2\n", "S,GV1\t\n"})
    void malformedTeachingCatalogDoesNotPartiallyLoad(String rows) throws IOException {
        Path path = file("subject_code,teacher_code\n" + rows);
        runner.withPropertyValues(TEACHING_FILE + path, "app.hc07.mode=TEACHING_LECTURERS").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void invalidModeCannotDisableHc07OrSilentlyChangeThePolicy() {
        runner.withPropertyValues("app.hc07.mode=OFF").run(context -> {
            var validator = context.getBean(HardConstraintValidator.class);
            assertThat(check(validator, exam(subject("UNMAPPED", "ORAL"), ROOM, proctor(1, 77L), proctor(2, 77L))))
                    .containsExactly(Hc07DepartmentPolicy.UNRESOLVED);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "S,0\n", "S,-1\n", "S,9223372036854775808\n", "S,1,2\n",
            "S,77\n s ,77\n", ",77\n"})
    void malformedFileStopsStartupInsteadOfPartiallyApplyingMapping(String rows) throws IOException {
        runner.withPropertyValues(FILE + file(HEADER + rows)).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void rejectsRawControlCharactersEvenAtTrimmedSubjectOrDepartmentEdges() throws IOException {
        String nul = String.valueOf((char) 0);
        for (String row : List.of(nul + "S,77", "S" + nul + ",77", "S," + nul + "77", "S,77" + nul, "S,\t77")) {
            runner.withPropertyValues(FILE + file(HEADER + row + "\n")).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseMessage(
                        "HC-07 department catalog, line 2: Control characters are not allowed.");
            });
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", ""})
    void explicitInvalidPropertyIsNotTreatedAsAnAbsentCatalog(String value) {
        runner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("test-hc07", Map.of(
                        "APP_HC07_DEPARTMENT_CATALOG_FILE", value)))).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage(
                    "HC-07 department catalog must be an absolute path to a regular file.");
        });
    }

    @Test
    void rejectsWrongHeaderAndMissingFileAtStartup() throws IOException {
        runner.withPropertyValues(FILE + file("code,department\nS,77\n")).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage(
                    "HC-07 department catalog, line 1: Expected header subject_code,department_id");
        });
        runner.withPropertyValues(FILE + temporaryDirectory.resolve("missing.csv"))
                .run(context -> assertThat(context).hasFailed());
    }

    private static ConstraintConfigRepository staleHardFlagRepository() {
        var repository = mock(ConstraintConfigRepository.class);
        when(repository.findByIsHardTrueOrderByConstraintCodeAsc()).thenReturn(List.of(
                ConstraintConfig.builder().constraintCode("HC-07").isHard(true).isEnabled(false).build()));
        return repository;
    }

    private Path file(String content) throws IOException {
        return Files.writeString(temporaryDirectory.resolve("hc07.csv"), content);
    }

    private static List<String> check(HardConstraintValidator validator, ExamSession exam) {
        return validator.validateAll9HardConstraints(List.of(exam), List.of(), true)
                .stream().map(Conflict::getConflictType).toList();
    }

    private static Subject subject(String code, String format) {
        return Subject.builder().subjectCode(code).faculty("CNTT").subjectName("Synthetic").examFormat(format).build();
    }

    private static Invigilator proctor(long id, Long department) {
        return Invigilator.builder().id(id).teacherCode("GV" + id).isActive(true).facultyId(1L).departmentId(department)
                .maxDutySlots(8).build();
    }

    private static ExamSession exam(Subject subject, Room room, Invigilator first, Invigilator second) {
        return ExamSession.builder().id(1L).subject(subject).room(room).examDate(DAY).timeSlot(1)
                .invigilators(List.of(first, second)).build();
    }
    private static void assertMandatoryDragParity(HardConstraintValidator validator, ExamSession exam, Room room) {
        var expected = validator.validateDragDrop(exam, DAY, 1, room, List.of());
        var actual = validator.validateMandatoryDragDrop(exam, DAY, 1, room, List.of(), List.of(), ids -> {
            throw new AssertionError("HC07-only fixtures must not request student names");
        });
        assertThat(actual).containsExactlyElementsOf(expected);
    }

}
