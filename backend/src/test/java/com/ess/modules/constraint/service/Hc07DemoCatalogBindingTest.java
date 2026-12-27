package com.ess.modules.constraint.service;

import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Hc07DemoCatalogBindingTest {
    private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
    private static final Room ROOM = Room.builder().id(1L).roomType("STANDARD").capacity(30).build();
    private static final Room LAB = Room.builder().id(2L).roomType("LAB").capacity(30).build();
    private static final String FIXTURE = "app.demo.hc07.department-by-subject[DEMO-HC07]=77";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties
    @Import({Hc07DepartmentPolicy.class, DemoHc07DepartmentCatalog.class, HardConstraintValidator.class})
    static class Wiring {}

    private final ApplicationContextRunner baseline = new ApplicationContextRunner()
            .withUserConfiguration(Wiring.class).withPropertyValues(FIXTURE);
    private final ApplicationContextRunner demo = baseline.withInitializer(
            context -> context.getEnvironment().setActiveProfiles("ess-hc07-demo"));

    @Test
    void normalModeIgnoresDemoConfigInsteadOfTreatingItAsOfficial() {
        baseline.run(context -> {
            assertThat(context).doesNotHaveBean(DemoHc07DepartmentCatalog.class);
            assertThat(context.getBean(Hc07DepartmentPolicy.class).resolve(subject("DEMO-HC07")).unresolved()).isTrue();
        });
    }

    @Test
    void explicitCatalogRequiresBothProctorsInTheResponsibleDepartmentAndKeepsHc06Independent() {
        demo.run(context -> {
            assertThat(context).hasSingleBean(DemoHc07DepartmentCatalog.class);
            HardConstraintValidator validator = context.getBean(HardConstraintValidator.class);
            var owner = subject("demo-hc07");
            assertThat(context.getBean(Hc07DepartmentPolicy.class).resolve(owner).unresolved()).isTrue();
            owner.setResponsibleDepartmentId(77L);
            var good = exam(owner, LAB, proctor(1L, 1L, 77L), proctor(2L, 1L, 77L));
            var wrongEvenWhenEqual = exam(owner, LAB, proctor(1L, 1L, 88L), proctor(2L, 1L, 88L));
            var missingProctor = exam(owner, LAB, proctor(1L, 1L, 77L), proctor(2L, 1L, null));
            var wrongFaculty = exam(owner, LAB, proctor(1L, 2L, 77L), proctor(2L, 1L, 77L));
            assertThat(check(validator, good)).isEmpty();
            assertThat(check(validator, wrongEvenWhenEqual)).containsExactly("HC07_DEPARTMENT_MISMATCH");
            assertThat(check(validator, missingProctor)).containsExactly("HC07_DEPARTMENT_MISMATCH");
            assertThat(check(validator, wrongFaculty)).containsExactly("HC06_FACULTY_MISMATCH");
            assertThat(validator.validateDragDrop(wrongEvenWhenEqual, DAY, 1, LAB, List.of()))
                    .extracting(Conflict::getConflictType).containsExactly("HC07_DEPARTMENT_MISMATCH");
        });
    }

    @Test
    void missingDemoMappingRemainsBlockedEvenWhenStaleConfigReportsFalse() {
        demo.run(context -> {
            var validator = context.getBean(HardConstraintValidator.class);
            var policy = context.getBean(Hc07DepartmentPolicy.class);
            var missing = exam(subject("DEMO-UNKNOWN"), LAB, proctor(1L, 1L, 77L), proctor(2L, 1L, 77L));
            assertThat(check(validator, missing)).containsExactly("HC07_DEPARTMENT_UNRESOLVED");
            var config = mock(ConstraintConfigService.class);
            when(config.getHardConstraints()).thenReturn(List.of(
                    ConstraintDTO.builder().constraintCode("HC-07").isHard(true).isEnabled(false).build()));
            validator.setConstraintConfigService(config);
            assertThat(check(validator, missing)).containsExactly("HC07_DEPARTMENT_UNRESOLVED");
            assertThat(policy.resolve(missing.getSubject()).unresolved()).isTrue();
            assertThat(validator.resolveHc07Requirements(List.of(missing.getSubject())).get(missing.getSubject()).unresolved())
                    .isTrue();
        });
    }

    @Test
    void malformedDemoInputCannotWhitelistARealCode() {
        demo.withPropertyValues("app.demo.hc07.department-by-subject[REAL-CATALOG-CODE]=77")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void draggingATheorySessionDoesNotBlockOnUnrelatedMissingPracticalCatalog() {
        demo.run(context -> {
            var validator = context.getBean(HardConstraintValidator.class);
            var missing = exam(subject("DEMO-UNKNOWN"), LAB, proctor(21L, 1L, 77L), proctor(22L, 1L, 77L));
            missing.setId(2L);
            missing.setTimeSlot(2);
            var theorySubject = Subject.builder().subjectCode("DEMO-THEORY")
                    .subjectName("Synthetic essay").faculty("CNTT").examFormat("ESSAY").build();
            var theory = exam(theorySubject, ROOM, proctor(1L, 1L, 77L), proctor(2L, 1L, 88L));
            assertThat(validator.validateDragDrop(theory, DAY, 1, ROOM, List.of(missing))).isEmpty();
            assertThat(validator.validateAll9HardConstraints(List.of(theory, missing), List.of(), true))
                    .extracting(Conflict::getConflictType).containsExactly("HC07_DEPARTMENT_UNRESOLVED");
        });
    }

    private static List<String> check(HardConstraintValidator validator, ExamSession exam) {
        return validator.validateAll9HardConstraints(List.of(exam), List.of(), true)
                .stream().map(Conflict::getConflictType).toList();
    }

    private static Subject subject(String code) {
        return Subject.builder().subjectCode(code).faculty("CNTT")
                .subjectName("Synthetic oral exam").examFormat("ORAL").build();
    }

    private static Invigilator proctor(long id, Long faculty, Long department) {
        return Invigilator.builder().id(id).facultyId(faculty).departmentId(department).build();
    }

    private static ExamSession exam(Subject subject, Room room, Invigilator first, Invigilator second) {
        return ExamSession.builder().id(1L).subject(subject).room(room).examDate(DAY).timeSlot(1)
                .invigilators(List.of(first, second)).build();
    }
}
