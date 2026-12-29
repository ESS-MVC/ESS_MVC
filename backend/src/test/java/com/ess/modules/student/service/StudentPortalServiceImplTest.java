package com.ess.modules.student.service;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.service.impl.StudentExamExcelExporter;
import com.ess.modules.student.service.impl.StudentExamFilter;
import com.ess.modules.student.service.impl.StudentExamFormatPresenter;
import com.ess.modules.student.service.impl.StudentExamLookupService;
import com.ess.modules.student.service.impl.StudentExamMapper;
import com.ess.modules.student.service.impl.StudentExamPdfExporter;
import com.ess.modules.student.service.impl.StudentExamScheduleQueryService;
import com.ess.modules.student.service.impl.StudentExamSemesterResolver;
import com.ess.modules.student.service.impl.StudentPortalServiceImpl;
import com.ess.modules.student.service.impl.StudentProfileQueryService;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.lecturer.entity.Invigilator;
import java.nio.charset.StandardCharsets;

@ExtendWith(MockitoExtension.class)
class StudentPortalServiceImplTest {

    @Mock
    private StudentRegistrationRepository registrationRepository;

    @Mock
    private StudentEnrollmentRepository enrollmentRepository;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private StudentService studentService;

    @Mock
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Spy
    private StudentMapper studentMapper = new StudentMapper();

    private StudentScheduleCache scheduleCache;
    private StudentPortalServiceImpl studentPortalService;

    @BeforeEach
    void setUpDependencies() {
        scheduleCache = new StudentScheduleCache();
        StudentExamFilter examFilter = new StudentExamFilter();
        StudentExamMapper examMapper = new StudentExamMapper();
        StudentExamSemesterResolver semesterResolver =
                new StudentExamSemesterResolver(examScheduleRepository, examFilter);
        StudentExamScheduleQueryService queryService = new StudentExamScheduleQueryService(
                registrationRepository,
                enrollmentRepository,
                examScheduleRepository,
                examTimeframeConfigRepository,
                scheduleCache,
                examMapper,
                examFilter,
                semesterResolver);
        StudentExamLookupService lookupService = new StudentExamLookupService(
                studentRepository, registrationRepository, userRepository, queryService);
        StudentProfileQueryService profileQueryService = new StudentProfileQueryService(
                registrationRepository, studentRepository, userRepository, studentService, studentMapper);
        studentPortalService = new StudentPortalServiceImpl(
                lookupService,
                queryService,
                profileQueryService,
                new StudentExamExcelExporter(),
                new StudentExamPdfExporter());
    }

    private StudentRegistration buildReg(
            Long sessionId,
            String subjectCode,
            String subjectName,
            LocalDate examDate,
            int timeSlot,
            String roomCode,
            String building,
            String sbd,
            int seat
    ) {
        Subject subject = Subject.builder().subjectCode(subjectCode).subjectName(subjectName).build();
        Room room = Room.builder().roomCode(roomCode).building(building).build();
        ExamSchedule schedule = ExamSchedule.builder().status("PUBLISHED").build();
        ExamSession session = ExamSession.builder()
                .id(sessionId)
                .examDate(examDate)
                .timeSlot(timeSlot)
                .room(room)
                .subject(subject)
                .examSchedule(schedule)
                .build();
        return StudentRegistration.builder()
                .id(sessionId)
                .mssv("22110001")
                .fullName("Võ Thành Đạt")
                .classGroup("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .major("Công nghệ Thông tin")
                .sbd(sbd)
                .seatNumber(seat)
                .examSession(session)
                .build();
    }

    @Test
    @DisplayName("[ESS-53] getMyExamSchedule trả về lịch thi cá nhân sắp xếp tăng dần theo ngày và ca thi")
    void getMyExamSchedule_ShouldReturnSortedPersonalExamsWithEnrollmentType() {
        StudentRegistration later = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 22), 2, "B103", "Tòa B", "SBD02", 5);
        StudentRegistration earlier = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);

        StudentEnrollment retake = StudentEnrollment.builder()
                .studentCode("22110001")
                .subjectCode("IT202")
                .enrollmentType(EnrollmentType.RETAKE)
                .build();

        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(later, earlier));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of(retake));

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getSubjectCode()).isEqualTo("IT101");
        assertThat(result.get(0).getTimeRange()).isEqualTo("07:00 – 08:30");
        assertThat(result.get(0).getEnrollmentType()).isEqualTo(EnrollmentType.REGULAR);
        assertThat(result.get(1).getSubjectCode()).isEqualTo("IT202");
        assertThat(result.get(1).getEnrollmentType()).isEqualTo(EnrollmentType.RETAKE);
        assertThat(result.get(1).getSeatNumber()).isEqualTo(5);
    }

    @Test
    @DisplayName("[ESS-53] exportMyExamScheduleExcel sinh file .xlsx hợp lệ có tiêu đề và dữ liệu lịch thi")
    void exportMyExamScheduleExcel_ShouldGenerateValidWorkbook() throws IOException {
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);

        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        byte[] bytes = studentPortalService.exportMyExamScheduleExcel("22110001");

        assertThat(bytes).isNotEmpty();
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getSheetName(0)).isEqualTo("LichThiCaNhan");
            assertThat(wb.getSheetAt(0).getRow(0).getCell(1).getStringCellValue()).isEqualTo("SBD");
            assertThat(wb.getSheetAt(0).getRow(1).getCell(2).getStringCellValue()).isEqualTo("IT101");
            assertThat(wb.getSheetAt(0).getRow(1).getCell(4).getStringCellValue()).isEqualTo("20/12/2026");
        }
    }

    @Test
    @DisplayName("[ESS-53] exportMyExamScheduleExcel không xuất lịch APPROVED")
    void exportMyExamScheduleExcel_WhenStatusApproved_ShouldNotIncludeSchedule() throws IOException {
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        reg.getExamSession().getExamSchedule().setStatus("APPROVED");

        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        byte[] bytes = studentPortalService.exportMyExamScheduleExcel("22110001");

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(wb.getSheetAt(0).getPhysicalNumberOfRows()).isEqualTo(2);
            assertThat(wb.getSheetAt(0).getRow(0).getCell(2).getStringCellValue()).isEqualTo("Mã HP");
            assertThat(wb.getSheetAt(0).getRow(1).getCell(0).getStringCellValue())
                    .isEqualTo(StudentPortalServiceImpl.EXAM_NOTE);
        }
    }

    @Test
    @DisplayName("[ESS-53] formatStatusLabel hiển thị APPROVED là Đã xác nhận")
    void formatStatusLabel_WhenStatusApproved_ShouldShowConfirmedLabel() {
        String label = StudentExamFormatPresenter.formatStatusLabel("APPROVED");
        assertThat(label).isEqualTo("Đã xác nhận");
    }

    @Test
    @DisplayName("[ESS-53] getMyProfile trả về đầy đủ thông tin cá nhân và danh sách môn đăng ký")
    void getMyProfile_ShouldReturnStudentInfoAndRegistrations() {
        Student student = Student.builder()
                .studentCode("22110001")
                .fullName("Võ Thành Đạt")
                .className("K46A CNTT")
                .faculty("Khoa Công nghệ Thông tin")
                .cohortYear(46)
                .build();
        User user = User.builder()
                .username("22110001")
                .fullName("Võ Thành Đạt")
                .email("22110001@st.qnu.edu.vn")
                .build();
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentDTO regDto = StudentDTO.builder().id(1L).mssv("22110001").subjectCode("IT101").build();

        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.of(student));
        when(registrationRepository.findByMssv("22110001")).thenReturn(List.of(reg));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.of(user));
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of(regDto));

        StudentProfileDTO profile = studentPortalService.getMyProfile("22110001");

        assertThat(profile.getMssv()).isEqualTo("22110001");
        assertThat(profile.getFullName()).isEqualTo("Võ Thành Đạt");
        assertThat(profile.getCohort()).isEqualTo("K46");
        assertThat(profile.getEmail()).isEqualTo("22110001@st.qnu.edu.vn");
        assertThat(profile.getTotalSubjects()).isEqualTo(1);
        assertThat(profile.getScheduledSubjects()).isEqualTo(1);
        assertThat(profile.getRegistrations()).hasSize(1);
    }

    @Test
    @DisplayName("[ESS-53] getMyProfile không tính lịch thuộc phương án ARCHIVED")
    void getMyProfile_ShouldExcludeArchivedSessionsFromScheduledSubjects() {
        StudentRegistration official = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration archived = buildReg(
                2L, "IT999", "Môn đã lưu trữ", LocalDate.of(2026, 12, 21), 2, "B202", "Tòa B", "SBD02", 2);
        archived.getExamSession().getExamSchedule().setStatus("ARCHIVED");

        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.empty());
        when(registrationRepository.findByMssv("22110001")).thenReturn(List.of(official, archived));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of());

        StudentProfileDTO profile = studentPortalService.getMyProfile("22110001");

        assertThat(profile.getScheduledSubjects()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-53] getMyProfile chỉ tính lịch PUBLISHED là đã xếp lịch")
    void getMyProfile_ShouldCountOnlyPublishedSchedules() {
        StudentRegistration published = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration draft = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 21), 2, "B202", "Tòa B", "SBD02", 2);
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");

        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.empty());
        when(registrationRepository.findByMssv("22110001")).thenReturn(List.of(published, draft));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of());

        StudentProfileDTO profile = studentPortalService.getMyProfile("22110001");

        assertThat(profile.getScheduledSubjects()).isEqualTo(1);
    }

    @Test
    @DisplayName("[ESS-53][NFR-S04] getMyProfile ẩn SBD và số ghế đối với lịch DRAFT/PENDING_APPROVAL/APPROVED/ARCHIVED")
    void getMyProfile_ShouldMaskSbdAndSeatNumberForUnpublishedSchedules() {
        StudentRegistration published = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration draft = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 21), 2, "B202", "Tòa B", "SBD02", 5);
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");
        StudentRegistration approved = buildReg(
                3L, "IT303", "Mạng máy tính", LocalDate.of(2026, 12, 22), 1, "C101", "Tòa C", "SBD03", 9);
        approved.getExamSession().getExamSchedule().setStatus("APPROVED");

        StudentDTO publishedDto = StudentDTO.builder()
                .id(1L).source("REGISTRATION").registrationId(1L).scheduleStatus("PUBLISHED").mssv("22110001").subjectCode("IT101").sbd("SBD01").seatNumber(1).build();
        StudentDTO draftDto = StudentDTO.builder()
                .id(2L).source("REGISTRATION").registrationId(2L).scheduleStatus("DRAFT").mssv("22110001").subjectCode("IT202").sbd("SBD02").seatNumber(5).build();
        StudentDTO approvedDto = StudentDTO.builder()
                .id(3L).source("REGISTRATION").registrationId(3L).scheduleStatus("APPROVED").mssv("22110001").subjectCode("IT303").sbd("SBD03").seatNumber(9).build();

        StudentDTO directEnrollmentWithSameId = StudentDTO.builder().id(1L).source("ENROLLMENT").enrollmentId(1L)
                .mssv("22110001").subjectCode("IT101").semesterId("2027.1")
                .scheduleStatus("PUBLISHED").sbd("MUST-NOT-SHOW").seatNumber(99).build();

        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.empty());
        when(registrationRepository.findByMssv("22110001")).thenReturn(List.of(published, draft, approved));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of(publishedDto, draftDto, approvedDto, directEnrollmentWithSameId));

        StudentProfileDTO profile = studentPortalService.getMyProfile("22110001");

        assertThat(profile.getScheduledSubjects()).isEqualTo(1);
        assertThat(profile.getRegistrations()).hasSize(4);
        assertThat(profile.getRegistrations().get(0).getSbd()).isEqualTo("SBD01");
        assertThat(profile.getRegistrations().get(0).getSeatNumber()).isEqualTo(1);
        assertThat(profile.getRegistrations().get(1).getSbd()).isNull();
        assertThat(profile.getRegistrations().get(1).getSeatNumber()).isZero();
        assertThat(profile.getRegistrations().get(2).getSbd()).isNull();
        assertThat(profile.getRegistrations().get(2).getSeatNumber()).isZero();
        assertThat(profile.getRegistrations().get(3).getSbd()).isNull();
        assertThat(profile.getRegistrations().get(3).getSeatNumber()).isZero();
        assertThat(profile.getRegistrations().get(3).getEnrollmentId()).isEqualTo(1L);
        assertThat(profile.getRegistrations().get(3).getSemesterId()).isEqualTo("2027.1");
    }

    @Test
    @DisplayName("[ESS-53] getMyExamSchedule khi mssv null/blank -> Tra ve danh sach rong an toan khong goi DB")
    void getMyExamSchedule_WhenMssvNullOrBlank_ShouldReturnEmptyList() {
        assertThat(studentPortalService.getMyExamSchedule(null)).isEmpty();
        assertThat(studentPortalService.getMyExamSchedule("   ")).isEmpty();
    }

    @Test
    @DisplayName("[ESS-53] getMyExamSchedule anh xa du 4 khung gio ca thi (Ca 1-4) va bo qua ban ghi chua co ExamSession")
    void getMyExamSchedule_WhenAllFourSlotsAndNullSession_ShouldMapTimeRangesAndSkipUnscheduled() {
        StudentRegistration slot1 = buildReg(1L, "M1", "Môn 1", LocalDate.of(2026, 12, 20), 1, "A1", "A", "S1", 1);
        StudentRegistration slot2 = buildReg(2L, "M2", "Môn 2", LocalDate.of(2026, 12, 20), 2, "A2", "A", "S2", 2);
        StudentRegistration slot3 = buildReg(3L, "M3", "Môn 3", LocalDate.of(2026, 12, 20), 3, "A3", "A", "S3", 3);
        StudentRegistration slot4 = buildReg(4L, "M4", "Môn 4", LocalDate.of(2026, 12, 20), 4, "A4", "A", "S4", 4);
        StudentRegistration unscheduled = StudentRegistration.builder()
                .id(5L).mssv("22110001").fullName("Võ Thành Đạt").examSession(null).build();

        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(slot4, unscheduled, slot2, slot1, slot3));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).hasSize(4);
        assertThat(result).extracting(StudentPersonalExamDTO::getTimeRange)
                .containsExactly("07:00 – 08:30", "09:30 – 11:00", "13:30 – 15:00", "15:30 – 17:00");
    }

    @Test
    @DisplayName("[ESS-53] getMyProfile khi khong tim thay trong Student/Registration/User -> Fallback an toan ve MSSV")
    void getMyProfile_WhenNoRecordsExist_ShouldFallbackSafelyToMssv() {
        when(studentRepository.findByStudentCode("99999999")).thenReturn(Optional.empty());
        when(registrationRepository.findByMssv("99999999")).thenReturn(List.of());
        when(userRepository.findByUsername("99999999")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("99999999")).thenReturn(List.of());

        StudentProfileDTO profile = studentPortalService.getMyProfile("99999999");

        assertThat(profile.getMssv()).isEqualTo("99999999");
        assertThat(profile.getFullName()).isEqualTo("99999999");
        assertThat(profile.getTotalSubjects()).isZero();
        assertThat(profile.getScheduledSubjects()).isZero();
    }

    @Test
    @DisplayName("[PBI-05.1] getMyExamSchedule anh xa day du so luong SV, giang vien coi thi, hinh thuc thi, khoa va dot thi")
    void getMyExamSchedule_ShouldMapSessionDetailsForStudentTable() {
        Subject subject = Subject.builder()
                .subjectCode("IT101")
                .subjectName("Cấu trúc dữ liệu")
                .faculty("Công nghệ Thông tin")
                .examFormat("COMPUTER_PRACTICE")
                .build();
        Room room = Room.builder().roomCode("PM01").building("Tòa C").capacity(40).build();
        ExamSchedule schedule = ExamSchedule.builder()
                .academicTerm("HK1 2026-2027")
                .status("PUBLISHED")
                .build();
        Invigilator inv1 = Invigilator.builder().id(1L).teacherCode("GV001").fullName("Nguyễn Văn An").build();
        Invigilator inv2 = Invigilator.builder().id(2L).teacherCode("GV002").fullName("Trần Thị Bình").build();

        ExamSession session = ExamSession.builder()
                .id(10L)
                .examDate(LocalDate.of(2026, 12, 20))
                .timeSlot(1)
                .status("ADJUSTED")
                .room(room)
                .subject(subject)
                .examSchedule(schedule)
                .invigilators(List.of(inv1, inv2))
                .build();

        StudentRegistration reg1 = StudentRegistration.builder()
                .id(1L).mssv("22110001").fullName("Võ Thành Đạt").sbd("SBD01").seatNumber(1).examSession(session).build();
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg1));
        when(registrationRepository.countByExamSessionIdIn(List.of(10L)))
                .thenReturn(List.<Object[]>of(new Object[]{10L, 2L}));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).hasSize(1);
        StudentPersonalExamDTO dto = result.get(0);
        assertThat(dto.getStudentCount()).isEqualTo(2);
        assertThat(dto.getInvigilators()).contains("Nguyễn Văn An", "Trần Thị Bình");
        assertThat(dto.getExamFormat()).isEqualTo("COMPUTER_PRACTICE");
        assertThat(dto.getFaculty()).isEqualTo("Công nghệ Thông tin");
        assertThat(dto.getAcademicTerm()).isEqualTo("HK1 2026-2027");
        assertThat(dto.getStatus()).isEqualTo("ADJUSTED");
        verify(registrationRepository).countByExamSessionIdIn(List.of(10L));
    }

    @Test
    @DisplayName("[ESS-53] getMyExamSchedule hides DRAFT schedules until publication")
    void getMyExamSchedule_ShouldHideDraftSchedules() {
        StudentRegistration published = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration draft = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 21), 2, "B202", "Tòa B", "SBD02", 2);
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");

        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(published, draft));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        when(registrationRepository.countByExamSessionIdIn(anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{1L, 1L}));

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT101");
        verify(registrationRepository).countByExamSessionIdIn(List.of(1L));
    }

    @Test
    @DisplayName("[PBI-05.1] lookupExamScheduleByMssv khi MSSV khong ton tai -> Nem ResourceNotFoundException")
    void lookupExamScheduleByMssv_WhenStudentNotFound_ShouldThrowNotFound() {
        when(studentRepository.findByStudentCode("00000000")).thenReturn(Optional.empty());
        when(registrationRepository.findByMssv("00000000")).thenReturn(List.of());

        assertThatThrownBy(() -> studentPortalService.lookupExamScheduleByMssv("00000000"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("00000000");
    }

    @Test
    @DisplayName("[ESS-53] lookupExamScheduleByMssv từ chối tài khoản không phải sinh viên")
    void lookupExamScheduleByMssv_WhenAccountIsNotStudent_ShouldThrowNotFound() {
        Student student = Student.builder().studentCode("admin").build();
        User account = User.builder()
                .username("admin")
                .role(Role.builder().roleName("ROLE_ADMIN").build())
                .build();
        when(studentRepository.findByStudentCode("admin")).thenReturn(Optional.of(student));
        when(userRepository.findByUsername("admin")).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> studentPortalService.lookupExamScheduleByMssv("admin"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("[PBI-05.1] exportMyExamSchedulePdf hien thi MSSV, mon thi, hinh thuc COMPUTER_PRACTICE va khung gio 120 phut")
    void exportMyExamSchedulePdf_ShouldContainStudentSubjectFormatAndActualTimeRange() throws IOException {
        Student student = Student.builder()
                .studentCode("22110001")
                .fullName("Võ Thành Đạt")
                .className("K46A CNTT")
                .faculty("Công nghệ Thông tin")
                .build();
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        reg.getExamSession().setDurationMinutes(120);
        reg.getExamSession().getSubject().setExamFormat("COMPUTER_PRACTICE");

        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.of(student));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of());
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> exams = studentPortalService.getMyExamSchedule("22110001");
        assertThat(exams).hasSize(1);
        assertThat(exams.get(0).getTimeRange()).isEqualTo("07:00 – 09:00");

        byte[] pdfBytes = studentPortalService.exportMyExamSchedulePdf("22110001");

        assertThat(pdfBytes).isNotEmpty();
        assertThat(new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        String pdfText = extractPdfText(pdfBytes);
        assertThat(pdfText).contains("22110001");
        assertThat(pdfText).contains("Cấu trúc dữ liệu");
        assertThat(pdfText).contains("Thực hành máy tính");
        assertThat(pdfText).contains("07:00");
        assertThat(pdfText).contains("09:00");
    }

    @Test
    @DisplayName("[PBI-05.1] getMyExamSchedule dung gio bat dau tu cau hinh ca thi va thoi luong thuc te cua ca")
    void getMyExamSchedule_ShouldUseConfiguredStartTimeAndSessionDuration() {
        ExamSlotConfig slot1 = ExamSlotConfig.builder()
                .slotNumber(1)
                .label("Ca 1")
                .startTime(LocalTime.of(8, 0))
                .durationMinutes(90)
                .bufferMinutes(15)
                .build();
        ExamTimeframeConfig config = ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .requiredSlots(4)
                .slots(List.of(slot1))
                .build();
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        reg.getExamSession().setDurationMinutes(120);

        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(config));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTimeRange()).isEqualTo("08:00 – 10:00");
    }

    @Test
    @DisplayName("[PBI-05.1] getMyExamSchedule loai phuong an ARCHIVED khoi API, PDF va Excel")
    void getMyExamSchedule_ShouldExcludeArchivedScheduleEverywhere() throws IOException {
        StudentRegistration official = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration archived = buildReg(
                2L, "IT999", "Môn đã lưu trữ", LocalDate.of(2026, 12, 21), 2, "B202", "Tòa B", "SBD02", 2);
        archived.getExamSession().getExamSchedule().setStatus("ARCHIVED");
        StudentRegistration pending = buildReg(
                3L, "IT998", "Môn chờ duyệt", LocalDate.of(2026, 12, 22), 3, "C303", "Tòa C", "SBD03", 3);
        pending.getExamSession().getExamSchedule().setStatus("PENDING_APPROVAL");
        StudentRegistration approved = buildReg(
                4L, "IT997", "Môn đã duyệt", LocalDate.of(2026, 12, 23), 4, "C304", "Tòa C", "SBD04", 4);
        approved.getExamSession().getExamSchedule().setStatus("APPROVED");
        StudentRegistration unknown = buildReg(
                5L, "IT996", "Môn chưa xác định", LocalDate.of(2026, 12, 24), 5, "C305", "Tòa C", "SBD05", 5);
        unknown.getExamSession().getExamSchedule().setStatus(null);

        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(official, archived, pending, approved, unknown));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        stubStudentProfile("22110001", "Võ Thành Đạt");

        List<StudentPersonalExamDTO> apiResult = studentPortalService.getMyExamSchedule("22110001");
        assertThat(apiResult).extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT101");

        byte[] excelBytes = studentPortalService.exportMyExamScheduleExcel("22110001");
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(excelBytes))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isEqualTo(2);
            assertThat(wb.getSheetAt(0).getRow(1).getCell(2).getStringCellValue()).isEqualTo("IT101");
            assertThat(wb.getSheetAt(0).getRow(2).getCell(0).getStringCellValue())
                    .isEqualTo(StudentPortalServiceImpl.EXAM_NOTE);
        }

        String pdfText = extractPdfText(studentPortalService.exportMyExamSchedulePdf("22110001"));
        assertThat(pdfText).contains("IT101");
        assertThat(pdfText).doesNotContain("IT999");
    }

    @Test
    @DisplayName("[ESS-53] mặc định lọc theo học kỳ hiện tại và hỗ trợ đầy đủ bộ lọc")
    void getMyExamSchedule_ShouldDefaultToCurrentSemesterAndApplyFilters() {
        StudentRegistration oldTerm = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 6, 20), 1, "A201", "Tòa A", "SBD01", 1);
        oldTerm.getExamSession().getExamSchedule().setId(10L);
        oldTerm.getExamSession().getExamSchedule().setAcademicTerm("HK1 2025-2026");
        StudentRegistration currentTerm = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 20), 2, "B103", "Tòa B", "SBD02", 2);
        currentTerm.getExamSession().getExamSchedule().setId(20L);
        currentTerm.getExamSession().getExamSchedule().setAcademicTerm("HK1 2026-2027");
        currentTerm.getExamSession().getSubject().setFaculty("Công nghệ Thông tin");
        currentTerm.getExamSession().setDurationMinutes(120);

        ExamSchedule currentSchedule = currentTerm.getExamSession().getExamSchedule();
        ExamSchedule oldSchedule = oldTerm.getExamSession().getExamSchedule();
        oldSchedule.setStartDate(LocalDate.of(2025, 11, 1));
        oldSchedule.setEndDate(LocalDate.of(2026, 1, 31));
        currentSchedule.setStartDate(LocalDate.of(2026, 11, 1));
        currentSchedule.setEndDate(LocalDate.of(2027, 1, 31));
        when(examScheduleRepository.findAll()).thenReturn(List.of(oldSchedule, currentSchedule));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(oldTerm, currentTerm));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> defaultResult = studentPortalService.getMyExamSchedule("22110001");
        assertThat(defaultResult).extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT202");
        assertThat(defaultResult.get(0).getDurationMinutes()).isEqualTo(120);
        assertThat(defaultResult.get(0).getExamBatchCode()).isEqualTo("HK1 2026-2027");
        assertThat(defaultResult.get(0).getScheduleId()).isEqualTo(20L);

        assertThat(studentPortalService.getMyExamSchedule(
                "22110001", "HK1 2025-2026", null, null, null, null, null, null))
                .extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT101");
        assertThat(studentPortalService.getMyExamSchedule(
                "22110001", "HK1 2026-2027", "20", "2026-12-20", 2, "IT202", "B103", "Công nghệ"))
                .extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT202");
        assertThat(studentPortalService.getMyExamSchedule(
                "22110001", "HK1 2026-2027", null, null, null, null, "B103", null))
                .hasSize(1);
        assertThat(studentPortalService.getMyExamSchedule(
                "22110001", "HK1 2026-2027", null, null, null, null, null, "Kinh tế"))
                .isEmpty();
    }

    @Test
    @DisplayName("[ESS-53] mặc định chọn kỳ hiện tại, bỏ qua kỳ nháp/lưu trữ và không phụ thuộc thứ tự truy vấn")
    void getMyExamSchedule_DefaultPicksCurrentTerm_NotDraftOrArchived_OrderIndependent() {
        StudentRegistration archived = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 6, 20), 1, "A201", "Tòa A", "SBD01", 1);
        archived.getExamSession().getExamSchedule().setId(10L);
        archived.getExamSession().getExamSchedule().setAcademicTerm("HK1 2025-2026");
        archived.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2025, 11, 1));
        archived.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2026, 1, 31));

        StudentRegistration current = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 20), 2, "B103", "Tòa B", "SBD02", 2);
        current.getExamSession().getExamSchedule().setId(20L);
        current.getExamSession().getExamSchedule().setAcademicTerm("HK1 2026-2027");
        current.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2026, 11, 1));
        current.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2027, 1, 31));

        StudentRegistration future = buildReg(
                3L, "IT303", "Cơ sở dữ liệu", LocalDate.of(2027, 6, 20), 1, "C201", "Tòa C", "SBD03", 1);
        future.getExamSession().getExamSchedule().setId(30L);
        future.getExamSession().getExamSchedule().setAcademicTerm("HK2 2026-2027");
        future.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2027, 2, 1));
        future.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2027, 5, 31));

        StudentRegistration draft = buildReg(
                4L, "IT404", "Trí tuệ máy tính", LocalDate.of(2027, 6, 21), 2, "C202", "Tòa C", "SBD04", 2);
        draft.getExamSession().getExamSchedule().setId(40L);
        draft.getExamSession().getExamSchedule().setAcademicTerm("HK2 2026-2027");
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");
        draft.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2027, 2, 1));
        draft.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2027, 5, 31));

        // Thứ tự truy vấn đảo ngược: future -> current -> archived -> draft
        when(examScheduleRepository.findAll()).thenReturn(List.of(
                future.getExamSession().getExamSchedule(),
                current.getExamSession().getExamSchedule(),
                archived.getExamSession().getExamSchedule(),
                draft.getExamSession().getExamSchedule()));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(future, current, archived, draft));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT202");
    }

    @Test
    @DisplayName("[ESS-53] chỉ có một kỳ công bố, kỳ nháp sau không làm danh sách rỗng; thứ tự truy vấn đảo")
    void getMyExamSchedule_OnlyPublishedTerm_KeepsPublished_WhenQueryReversed() {
        StudentRegistration published = buildReg(
                1L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 20), 2, "B103", "Tòa B", "SBD02", 2);
        published.getExamSession().getExamSchedule().setId(20L);
        published.getExamSession().getExamSchedule().setAcademicTerm("HK1 2026-2027");
        published.getExamSession().getExamSchedule().setStatus("PUBLISHED");
        published.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2026, 11, 1));
        published.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2027, 1, 31));

        StudentRegistration draft = buildReg(
                2L, "IT404", "Trí tuệ máy tính", LocalDate.of(2027, 6, 21), 2, "C202", "Tòa C", "SBD04", 2);
        draft.getExamSession().getExamSchedule().setId(40L);
        draft.getExamSession().getExamSchedule().setAcademicTerm("HK2 2026-2027");
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");
        draft.getExamSession().getExamSchedule().setStartDate(LocalDate.of(2027, 2, 1));
        draft.getExamSession().getExamSchedule().setEndDate(LocalDate.of(2027, 5, 31));

        // Thứ tự truy vấn đảo: draft trước, published sau; vẫn phải chọn published.
        when(examScheduleRepository.findAll()).thenReturn(List.of(
                draft.getExamSession().getExamSchedule(),
                published.getExamSession().getExamSchedule()));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001"))
                .thenReturn(List.of(draft, published));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT202");
    }

    @Test
    @DisplayName("[ESS-53] trả về mã đợt thi dự phòng theo scheduleId khi chưa có học kỳ")
    void getMyExamSchedule_WhenAcademicTermBlank_ShouldFallbackBatchCodeToScheduleId() {
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        reg.getExamSession().getExamSchedule().setId(7L);
        reg.getExamSession().getExamSchedule().setAcademicTerm(null);
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());

        List<StudentPersonalExamDTO> result = studentPortalService.getMyExamSchedule("22110001");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getExamBatchCode()).isEqualTo("SCHEDULE-7");
        assertThat(result.get(0).getScheduleId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("[ESS-53] sinh viên tồn tại nhưng chưa có lịch công bố trả về danh sách rỗng thay vì 404")
    void lookupExamScheduleByMssv_WhenStudentExistsButNoPublishedSchedule_ShouldReturnEmpty() {
        Student student = Student.builder().studentCode("22110001").fullName("Võ Thành Đạt").build();
        StudentRegistration draft = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        draft.getExamSession().getExamSchedule().setStatus("DRAFT");
        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.of(student));
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(draft));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());

        assertThat(studentPortalService.lookupExamScheduleByMssv("22110001")).isEmpty();
    }

    @Test
    @DisplayName("[ESS-53] cache 15 phút cô lập theo người dùng và xóa được khi lịch thay đổi")
    void getMyExamSchedule_ShouldCachePerUserAndInvalidateOnChange() {
        StudentRegistration regA = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        StudentRegistration regB = buildReg(
                2L, "IT202", "Hệ điều hành", LocalDate.of(2026, 12, 21), 2, "B103", "Tòa B", "SBD02", 2);
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(regA));
        when(registrationRepository.findWithInvigilatorsByMssv("22110002")).thenReturn(List.of(regB));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        when(enrollmentRepository.findByStudentCode("22110002")).thenReturn(List.of());

        assertThat(studentPortalService.getMyExamSchedule("22110001"))
                .extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT101");
        assertThat(studentPortalService.getMyExamSchedule("22110001")).hasSize(1);
        assertThat(studentPortalService.getMyExamSchedule("22110002"))
                .extracting(StudentPersonalExamDTO::getSubjectCode).containsExactly("IT202");

        verify(registrationRepository, org.mockito.Mockito.times(1))
                .findWithInvigilatorsByMssv("22110001");
        verify(registrationRepository, org.mockito.Mockito.times(1))
                .findWithInvigilatorsByMssv("22110002");

        scheduleCache.evictAll();
        studentPortalService.getMyExamSchedule("22110001");
        verify(registrationRepository, org.mockito.Mockito.times(2))
                .findWithInvigilatorsByMssv("22110001");
    }

    @Test
    @DisplayName("[ESS-53] truy vấn lịch thi và xuất PDF hoàn tất dưới 2 giây")
    void getMyExamScheduleAndExportPdf_ShouldFinishUnderTwoSeconds() throws IOException {
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        stubStudentProfile("22110001", "Võ Thành Đạt");

        long queryStart = System.nanoTime();
        assertThat(studentPortalService.getMyExamSchedule("22110001")).hasSize(1);
        long queryMillis = (System.nanoTime() - queryStart) / 1_000_000;
        assertThat(queryMillis).isLessThan(2000);

        long pdfStart = System.nanoTime();
        byte[] pdfBytes = studentPortalService.exportMyExamSchedulePdf("22110001");
        long pdfMillis = (System.nanoTime() - pdfStart) / 1_000_000;
        assertThat(pdfBytes).isNotEmpty();
        assertThat(pdfMillis).isLessThan(2000);
    }

    @Test
    @DisplayName("[ESS-53] PDF có đủ họ tên, MSSV, lớp, ngành và dòng yêu cầu in đậm cuối bảng")
    void exportMyExamSchedulePdf_ShouldContainProfileFieldsAndExamNote() throws IOException {
        StudentRegistration reg = buildReg(
                1L, "IT101", "Cấu trúc dữ liệu", LocalDate.of(2026, 12, 20), 1, "A201", "Tòa A", "SBD01", 1);
        when(registrationRepository.findWithInvigilatorsByMssv("22110001")).thenReturn(List.of(reg));
        when(enrollmentRepository.findByStudentCode("22110001")).thenReturn(List.of());
        Student student = Student.builder()
                .studentCode("22110001")
                .fullName("Võ Thành Đạt")
                .className("K46A CNTT")
                .faculty("Công nghệ Thông tin")
                .build();
        when(studentRepository.findByStudentCode("22110001")).thenReturn(Optional.of(student));
        when(userRepository.findByUsername("22110001")).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv("22110001")).thenReturn(List.of());

        String pdfText = extractPdfText(studentPortalService.exportMyExamSchedulePdf("22110001"));

        assertThat(pdfText).contains("Võ Thành Đạt");
        assertThat(pdfText).contains("22110001");
        assertThat(pdfText).contains("K46A CNTT");
        assertThat(pdfText).contains("Công nghệ Thông tin");
        assertThat(pdfText).contains(StudentPortalServiceImpl.EXAM_NOTE);
    }

    private void stubStudentProfile(String mssv, String fullName) {
        Student student = Student.builder()
                .studentCode(mssv)
                .fullName(fullName)
                .className("K46A CNTT")
                .faculty("Công nghệ Thông tin")
                .build();
        when(studentRepository.findByStudentCode(mssv)).thenReturn(Optional.of(student));
        when(userRepository.findByUsername(mssv)).thenReturn(Optional.empty());
        when(studentService.getRegistrationsByMssv(mssv)).thenReturn(List.of());
    }

    private String extractPdfText(byte[] pdfBytes) throws IOException {
        PdfReader reader = new PdfReader(pdfBytes);
        try {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            StringBuilder text = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                text.append(extractor.getTextFromPage(page)).append(' ');
            }
            return text.toString().replaceAll("\\s+", " ");
        } finally {
            reader.close();
        }
    }
}
