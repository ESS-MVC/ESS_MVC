package com.ess.modules.student.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.*;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.impl.StudentServiceImpl;
import com.ess.mvc.catalog.WorkbookDraftStore;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class StudentStagedImportServiceTest {
    private final StudentRepository students=mock(StudentRepository.class);
    private final StudentEnrollmentRepository enrollments=mock(StudentEnrollmentRepository.class);
    private final StudentRegistrationRepository registrations=mock(StudentRegistrationRepository.class);
    private final SubjectRepository subjects=mock(SubjectRepository.class);
    private final ExamScheduleRepository schedules=mock(ExamScheduleRepository.class);
    private final ExamSessionRepository sessions=mock(ExamSessionRepository.class);
    private final StudentAccountProvisioningService accounts=mock(StudentAccountProvisioningService.class);
    private final ScheduleTimeBlockService gate=mock(ScheduleTimeBlockService.class);
    private final StudentServiceImpl service=new StudentServiceImpl(students,enrollments,registrations,subjects,
            schedules,sessions,new StudentImportHelper(),new StudentFlagClassifier(),new StudentMapper(),accounts);
    private final WorkbookDraftStore store=new WorkbookDraftStore(mock(RoomService.class),mock(SubjectService.class),
            service,mock(LecturerExcelImportService.class),mock(BusyTimeExcelImportService.class));
    private static final WorkbookDraftStore.Module FULL=WorkbookDraftStore.Module.STUDENTS_FULL;
    private static final WorkbookDraftStore.Module QUICK=WorkbookDraftStore.Module.STUDENTS_QUICK;

    @BeforeEach void setup() {
        ReflectionTestUtils.setField(service,"sectionMutationGate",gate);
        when(accounts.conflictingStudentCodes(anyCollection())).thenReturn(Set.of());
    }

    private MockMultipartFile full(boolean split,String code,String name,String dob) throws Exception {
        try(var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()) {
            var sheet=book.createSheet("Students");
            List<String> headers=split ? List.of("STT","Mã sinh viên","Họ đệm","Tên","Ngày sinh","Giới tính","Lớp",
                    "Khoa","Mã môn học","Tên môn học","Mã lớp học phần")
                    : List.of("STT","Mã sinh viên","Họ và tên","Ngày sinh","Giới tính","Lớp",
                    "Khoa","Mã môn học","Tên môn học","Mã lớp học phần");
            List<String> cells=split ? List.of("1",code,"",name,dob,"Nam","K46A","CNTT","MH01","Môn mẫu","LHP01")
                    : List.of("1",code,name,dob,"Nam","K46A","CNTT","MH01","Môn mẫu","LHP01");
            var header=sheet.createRow(0); var row=sheet.createRow(1);
            for(int i=0;i<headers.size();i++) {header.createCell(i).setCellValue(headers.get(i)); row.createCell(i).setCellValue(cells.get(i));}
            book.write(out);
            return new MockMultipartFile("file","students.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",out.toByteArray());
        }
    }

    private void assertNoWrites() {
        verify(students,never()).saveAll(any());
        verify(enrollments,never()).saveAll(any());
        verify(registrations,never()).saveAll(any());
        verify(accounts,never()).provision(anyCollection());
    }

    @Test void fullSplitNameAndDateCellsAreCorrectableWithoutPreviewWrites() throws Exception {
        String token=store.start("session","officer",FULL,full(true,"4651050001","","bad-date"),"2024.1").getToken();
        var page=store.page("session","officer",FULL,token,0);
        assertThat(page.failedRows()).isEqualTo(1);
        assertThat(page.rows().getFirst().cells()).filteredOn(WorkbookDraftStore.CellView::invalid)
                .extracting(WorkbookDraftStore.CellView::field).containsExactlyInAnyOrder("fullName","dateOfBirth");
        assertThat(page.columns()).filteredOn(column -> "fullName".equals(column.field()))
                .extracting(WorkbookDraftStore.Column::index).containsExactly(3);
        assertNoWrites(); verifyNoInteractions(gate);
        assertThatThrownBy(() -> store.apply("session","officer",FULL,token,1)).isInstanceOf(BusinessException.class);
        store.edit("session","officer",FULL,token,1,2,"fullName","An");
        var nameFixed=store.page("session","officer",FULL,token,0);
        assertThat(nameFixed.clean()).isFalse();
        assertThat(nameFixed.issueCount()).isEqualTo(1);
        store.edit("session","officer",FULL,token,2,2,"dateOfBirth","01/01/2004");
        var clean=store.page("session","officer",FULL,token,0);
        assertThat(clean.clean()).isTrue();
        assertNoWrites();verifyNoInteractions(gate);
        assertThat(store.apply("session","officer",FULL,token,3).applied()).isTrue();
        verify(gate).lockForMutation();
        verify(students).saveAll(any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<StudentEnrollment>> captor=ArgumentCaptor.forClass((Class)Iterable.class);
        verify(enrollments).saveAll(captor.capture());
        var enrollment=captor.getValue().iterator().next();
        assertThat(enrollment.getStudent().getFullName()).isEqualTo("An");
        assertThat(enrollment.getSemesterId()).isEqualTo("2024.1");
        verify(accounts).provision(anyCollection());
    }

    @Test void fullPreviewDoesNotPermitLaterDatabaseDuplicate() throws Exception {
        var duplicate=StudentEnrollment.builder().studentCode("4651050001").subjectCode("MH01").semesterId("2024.1").build();
        when(enrollments.findBySemesterId("2024.1")).thenReturn(List.of(),List.of(duplicate));
        String token=store.start("session","officer",FULL,full(false,"4651050001","Nguyễn An","01/01/2004"),"2024.1").getToken();
        assertThat(store.page("session","officer",FULL,token,0).clean()).isTrue();
        verifyNoInteractions(gate);assertNoWrites();
        assertThat(store.apply("session","officer",FULL,token,1).applied()).isFalse();
        var changed=store.page("session","officer",FULL,token,0);
        assertThat(changed.clean()).isFalse();
        assertThat(changed.rows().getFirst().cells()).filteredOn(WorkbookDraftStore.CellView::invalid)
                .extracting(WorkbookDraftStore.CellView::field).contains("studentCode");
        verify(gate).lockForMutation();assertNoWrites();
    }

    @Test void accountRoleCollisionIsRowErrorInBothPreviewsNotProvisioning() throws Exception {
        when(accounts.conflictingStudentCodes(anyCollection())).thenReturn(Set.of("4651050001"));
        var file=full(false,"4651050001","Sv An","01/01/2004");
        var fullPlan=service.previewFullStudentExcel(file,"2024.1");
        var quickPlan=service.previewQuickStudentExcel(file).validation();
        for(var plan:List.of(fullPlan,quickPlan)) {
            assertThat(plan.clean()).isFalse();
            assertThat(plan.issues()).extracting(issue -> issue.field()).contains("studentCode");
        }
        assertNoWrites();verifyNoInteractions(gate);
        verify(accounts,never()).lockIdentifierNamespaceForImport();
    }

    @Test void quickScopeChangeCannotImportIntoDifferentScheduleOrTerm() throws Exception {
        var before=ExamSchedule.builder().id(42L).academicTerm("2024.1").policyVersion(1).build();
        var after=ExamSchedule.builder().id(43L).academicTerm("2024.2").policyVersion(1).build();
        when(schedules.findAll()).thenReturn(List.of(before),List.of(after));
        var file=full(false,"4651050001","Nguyễn An","01/01/2004");
        var draft=service.previewQuickStudentExcel(file);
        assertThat(draft.validation().clean()).isTrue();
        assertThat(draft.scheduleId()).isEqualTo(42L);
        assertThat(draft.semesterId()).isEqualTo("2024.1");
        verifyNoInteractions(gate);assertNoWrites();
        verify(accounts,never()).lockIdentifierNamespaceForImport();
        assertThatThrownBy(() -> service.importQuickStudentExcel(file,42L,"2024.1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("đã thay đổi");
        var ordered=org.mockito.Mockito.inOrder(gate,accounts);
        ordered.verify(gate).lockForMutation();
        ordered.verify(accounts).lockIdentifierNamespaceForImport();
        assertNoWrites();
    }

    @Test void quickEditableNameAndCodeStayBoundToPreviewedTerm() throws Exception {
        var file=full(false,"bad","","01/01/2004");
        String token=store.start("session","officer",QUICK,file).getToken();
        var page=store.page("session","officer",QUICK,token,0);
        assertThat(page.clean()).isFalse();
        assertThat(page.rows().getFirst().cells()).filteredOn(WorkbookDraftStore.CellView::invalid)
                .extracting(WorkbookDraftStore.CellView::field).containsExactlyInAnyOrder("studentCode","fullName");
        store.edit("session","officer",QUICK,token,1,2,"studentCode","4651050001");
        store.edit("session","officer",QUICK,token,2,2,"fullName","Nguyễn An");
        var clean=store.page("session","officer",QUICK,token,0);
        assertThat(clean.clean()).isTrue();
        assertThat(clean.semesterId()).isEqualTo("HK1-2026-2027");
        assertNoWrites();verifyNoInteractions(gate);
        assertThat(store.apply("session","officer",QUICK,token,3).applied()).isTrue();
        verify(gate).lockForMutation();verify(students).saveAll(any());verify(enrollments).saveAll(any());
        verify(accounts).provision(anyCollection());
        verify(registrations,never()).saveAll(any()); // no selected schedule, no roster writes
    }

    @Test void designCQuickImportRejectedDuringPreviewAndApply() throws Exception {
        when(schedules.findAll()).thenReturn(List.of(ExamSchedule.builder().id(42L).academicTerm("2024.1").policyVersion(2).build()));
        var file=full(false,"4651050001","Nguyễn An","01/01/2004");
        assertThatThrownBy(() -> service.previewQuickStudentExcel(file)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(gate);assertNoWrites();
        assertThatThrownBy(() -> service.importQuickStudentExcel(file,42L,"2024.1")).isInstanceOf(BusinessException.class);
        verify(gate).lockForMutation();assertNoWrites();
    }

    @Test void previewEntryPointsAreReadOnlyAndBothApplyEntryPointsTransactional() throws Exception {
        assertThat(StudentServiceImpl.class.getMethod("previewFullStudentExcel",org.springframework.web.multipart.MultipartFile.class,String.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(StudentServiceImpl.class.getMethod("previewQuickStudentExcel",org.springframework.web.multipart.MultipartFile.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(StudentServiceImpl.class.getMethod("previewQuickStudentExcel",org.springframework.web.multipart.MultipartFile.class,Long.class,String.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
        assertThat(StudentServiceImpl.class.getMethod("importStudentsFromExcel",org.springframework.web.multipart.MultipartFile.class,String.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(StudentServiceImpl.class.getMethod("importQuickStudentExcel",org.springframework.web.multipart.MultipartFile.class,Long.class,String.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
    }
}
