package com.ess.modules.lecturer.service;

import com.ess.common.dto.PageResponse;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit test cho LecturerService (JUnit 5 + Mockito, khong can database).
 *
 * Anh xa voi ticket [UT]:
 *  [UT-1] Them moi giang vien thanh cong voi du lieu hop le
 *  [UT-2] Chan them giang vien khi trung ma giang vien
 *  [UT-3] Chan cau hinh dinh muc ca coi thi maxSlots <= 0
 *  [UT-4] Luu tru khai bao ca ban cua giang vien thanh cong
 *  [UT-5] Chan dang ky trung lap ca ban trong cung mot ngay
 *  [UT-6] Xoa ca ban va kiem tra danh sach ca ban tra ve
 * Cac test con lai bo sung cho tieu chi do phu (coverage) >= 80%.
 */
@ExtendWith(MockitoExtension.class)
class LecturerServiceTest {
    @org.junit.jupiter.api.BeforeEach
    void namespaceLockFixture() {
        org.mockito.Mockito.lenient().when(roleRepository.lockAccountIdentifierNamespace())
                .thenReturn(java.util.Optional.of(new com.ess.modules.auth.entity.Role(1L,"ROLE_ADMIN")));
    }


    private static final LocalDate BUSY_DATE = LocalDate.of(2030, 1, 15);

    @Mock
    private InvigilatorRepository invigilatorRepository;

    @Mock
    private LecturerBusyTimeRepository busyTimeRepository;

    @Mock
    private com.ess.modules.auth.repository.UserRepository userRepository;

    @Mock
    private com.ess.modules.auth.repository.RoleRepository roleRepository;

    @Mock
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Mock
    private ExamTimeframeConfigRepository timeframeRepository;

    @InjectMocks
    private LecturerService lecturerService;

    private void configureBusyTimeWindow(int... slots) {
        when(timeframeRepository.findTopByOrderByIdDesc()).thenReturn(Optional.of(ExamTimeframeConfig.builder()
                .startDate(BUSY_DATE.minusDays(1)).endDate(BUSY_DATE.plusDays(1))
                .slots(java.util.Arrays.stream(slots).mapToObj(slot ->
                        ExamSlotConfig.builder().slotNumber(slot).enabled(true).build()).toList())
                .build()));
    }

    private LecturerDTO.LecturerDTOBuilder validDto() {
        return LecturerDTO.builder()
                .teacherCode("GV001")
                .fullName("ThS. Nguyễn Văn B")
                .email("nguyenb@qnu.edu.vn")
                .maxDutySlots(8)
                .facultyId(1L)
                .departmentId(10L);
    }

    private Invigilator teacher(Long id) {
        return Invigilator.builder().id(id).teacherCode("GV00" + id).fullName("Giảng viên " + id)
                .email("gv" + id + "@qnu.edu.vn").maxDutySlots(5).build();
    }

    // =====================================================================
    //  [UT-1] .. [UT-3]  QUAN LY GIANG VIEN
    // =====================================================================

    @Test
    @DisplayName("[UT-1] Thêm mới giảng viên thành công với dữ liệu hợp lệ")
    void testCreateLecturer_Success() {
        when(invigilatorRepository.existsByTeacherCode("GV001")).thenReturn(false);
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(invocation -> {
            Invigilator i = invocation.getArgument(0);
            i.setId(1L);
            return i;
        });

        var seen = new java.util.HashSet<java.util.UUID>();
        when(roleRepository.findByRoleName("ROLE_TEACHER")).thenReturn(Optional.of(
                new com.ess.modules.auth.entity.Role(3L, "ROLE_TEACHER")));
        when(passwordEncoder.encode(any(CharSequence.class))).thenAnswer(call -> {
            java.util.UUID token;
            try { token = java.util.UUID.fromString(call.getArgument(0).toString()); }
            catch (IllegalArgumentException ex) { throw new AssertionError("Initial credential must be generated per account"); }
            assertTrue(token.version() == 4 && seen.add(token), "Each locally provisioned account needs a distinct opaque value");
            return "synthetic-encoder-result";
        });

        LecturerDTO created = lecturerService.createLecturer(validDto().build());
        lecturerService.createLecturer(validDto().teacherCode("GV002").email("synthetic2@qnu.edu.vn").build());

        assertNotNull(created);
        assertEquals(1L, created.getId());
        assertEquals("GV001", created.getTeacherCode());
        assertEquals("ThS. Nguyễn Văn B", created.getFullName());
        assertEquals(8, created.getMaxDutySlots());
        assertEquals(10L, created.getDepartmentId());
        assertTrue(created.isActive());
        verify(invigilatorRepository, times(2)).save(any(Invigilator.class));
        assertEquals(2, seen.size());
        var createdAccounts = ArgumentCaptor.forClass(com.ess.modules.auth.entity.User.class);
        verify(userRepository, times(2)).save(createdAccounts.capture());
        assertTrue(createdAccounts.getAllValues().stream().allMatch(u ->
                "ROLE_TEACHER".equals(u.getRole().getRoleName()) && !u.isLocked()
                        && "synthetic-encoder-result".equals(u.getPasswordHash())));
    }

    @Test
    void createRejectsNonTeacherAccountBeforeSaving() {
        var other = User.builder().username("GV001").role(new Role(1L, "ROLE_ADMIN")).build();
        when(userRepository.findByUsername("GV001")).thenReturn(Optional.of(other));

        assertThrows(BusinessException.class, () -> lecturerService.createLecturer(validDto().build()));
        assertFalse(other.isLocked());
        verify(invigilatorRepository, never()).save(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    void createPreservesExistingTeacherAccountAndItsLock() {
        var user = User.builder().username("GV001").role(new Role(3L, "ROLE_TEACHER")).isLocked(true).build();
        when(userRepository.findByUsername("GV001")).thenReturn(Optional.of(user));
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(inv -> inv.getArgument(0));

        var created = lecturerService.createLecturer(validDto().build());
        assertTrue(created.isActive());
        assertTrue(user.isLocked());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(passwordEncoder);
    }

    @Test
    @DisplayName("[UT-2] Chặn thêm giảng viên khi trùng mã giảng viên -> BusinessException")
    void testCreateLecturer_DuplicateCode_ThrowsException() {
        when(invigilatorRepository.existsByTeacherCode("GV001")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> lecturerService.createLecturer(validDto().build()));

        assertTrue(ex.getMessage().contains("GV001"));
        verify(invigilatorRepository, never()).save(any());
    }

    @ParameterizedTest(name = "[UT-3] Cấu hình định mức maxSlots = {0} bị chặn")
    @ValueSource(ints = {0, -1, -100})
    void testConfigureDutyQuota_NonPositive_Rejected(int quota) {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> lecturerService.configureDutyQuota(1L, quota));

        assertTrue(ex.getMessage().contains("lớn hơn 0"));
        verify(invigilatorRepository, never()).save(any());
    }

    @Test
    @DisplayName("Cấu hình định mức ca coi thi thành công")
    void testConfigureDutyQuota_Success() {
        Invigilator invigilator = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(invigilator));

        lecturerService.configureDutyQuota(1L, 12);

        assertEquals(12, invigilator.getMaxDutySlots());
        verify(invigilatorRepository, times(1)).save(invigilator);
    }

    @Test
    @DisplayName("Cấu hình định mức cho giảng viên không tồn tại -> ResourceNotFoundException")
    void testConfigureDutyQuota_NotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.configureDutyQuota(99L, 5));
    }

    // ---------------- Rang buoc maxSlots / email khi them va sua ----------------

    @ParameterizedTest(name = "Thêm mới với maxDutySlots = {0} bị từ chối")
    @ValueSource(ints = {0, -1, -100})
    void createLecturer_RejectsNonPositiveQuota(int quota) {
        assertThrows(BusinessException.class,
                () -> lecturerService.createLecturer(validDto().maxDutySlots(quota).build()));
        verify(invigilatorRepository, never()).save(any());
    }

    @ParameterizedTest(name = "Cập nhật với maxDutySlots = {0} bị từ chối")
    @ValueSource(ints = {0, -1, -100})
    void updateLecturer_RejectsNonPositiveQuota(int quota) {
        Invigilator existing = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));

        assertThrows(BusinessException.class,
                () -> lecturerService.updateLecturer(1L, validDto().maxDutySlots(quota).build()));

        assertEquals(5, existing.getMaxDutySlots());
        verify(invigilatorRepository, never()).save(any());
    }

    @ParameterizedTest(name = "Thêm mới với email [{0}] bị từ chối")
    @NullAndEmptySource
    @ValueSource(strings = {"a@gmail.com", "a@qnu.edu", "a@qnu.edu.vn.fake.com", "a@@qnu.edu.vn", "abc", "@qnu.edu.vn", "a@sub.qnu.edu.vn"})
    void createLecturer_RejectsInvalidEmail(String email) {
        assertThrows(BusinessException.class,
                () -> lecturerService.createLecturer(validDto().email(email).build()));
        verify(invigilatorRepository, never()).save(any());
    }

    @ParameterizedTest(name = "Cập nhật với email [{0}] bị từ chối")
    @NullAndEmptySource
    @ValueSource(strings = {"a@gmail.com", "a@qnu.edu", "a@@qnu.edu.vn"})
    void updateLecturer_RejectsInvalidEmail(String email) {
        Invigilator existing = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));

        assertThrows(BusinessException.class,
                () -> lecturerService.updateLecturer(1L, validDto().email(email).build()));

        assertEquals("gv1@qnu.edu.vn", existing.getEmail());
        verify(invigilatorRepository, never()).save(any());
    }

    @Test
    @DisplayName("Email đúng đuôi @qnu.edu.vn (không phân biệt hoa thường) được chấp nhận và lưu chữ thường")
    void createLecturer_AcceptsQnuEmailAndNormalizesCase() {
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(inv -> inv.getArgument(0));

        LecturerDTO created = lecturerService.createLecturer(validDto().email("Nguyen.B@QNU.EDU.VN").build());

        assertEquals("nguyen.b@qnu.edu.vn", created.getEmail());
    }

    // ---------------- Cap nhat / Ngung phan cong / Doc ----------------

    @Test
    @DisplayName("Cập nhật thành công: lưu định mức, Khoa và Bộ môn mới")
    void updateLecturer_Success() {
        Invigilator existing = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(inv -> inv.getArgument(0));

        LecturerDTO result = lecturerService.updateLecturer(1L, validDto().maxDutySlots(12).isActive(true).build());

        assertEquals(12, result.getMaxDutySlots());
        assertEquals(1L, result.getFacultyId());
        assertEquals(10L, result.getDepartmentId());
        assertTrue(result.isActive());
    }

    @Test
    @DisplayName("Cập nhật bỏ trống departmentId vẫn giữ nguyên Bộ môn hiện tại")
    void updateLecturer_PreservesExistingDepartmentIdWhenOmitted() {
        Invigilator existing = teacher(1L);
        existing.setDepartmentId(10L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(inv -> inv.getArgument(0));

        LecturerDTO result = lecturerService.updateLecturer(
                1L,
                validDto().departmentId(null).maxDutySlots(9).isActive(true).build()
        );

        assertEquals(10L, result.getDepartmentId());
    }

    @Test
    @DisplayName("Cập nhật giảng viên không tồn tại -> ResourceNotFoundException")
    void updateLecturer_NotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.updateLecturer(99L, validDto().build()));
    }

    @Test
    void updateLecturerRejectsForgedIdentityBeforeOtherProfileOrAccountChanges() {
        Invigilator existing = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));

        for (String attemptedCode : new String[] {"GV002", "gv001", "GV001 ", null}) {
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> lecturerService.updateLecturer(1L, validDto().teacherCode(attemptedCode)
                            .maxDutySlots(9).isActive(false).build()));
            assertEquals(409, failure.getCode());
        }
        assertEquals("GV001", existing.getTeacherCode());
        assertEquals("Giảng viên 1", existing.getFullName());
        assertEquals("gv1@qnu.edu.vn", existing.getEmail());
        assertEquals(5, existing.getMaxDutySlots());
        assertTrue(existing.isActive());
        verify(invigilatorRepository, never()).save(any());
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Ngừng phân công: giảng viên chuyển sang không hoạt động")
    void deactivateLecturer_SetsInactive() {
        Invigilator existing = teacher(1L);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));

        lecturerService.deactivateLecturer(1L);

        assertFalse(existing.isActive());
        verify(invigilatorRepository).save(existing);
    }

    @Test
    void inactiveUpdateLocksTeacherAndReactivationDoesNotUnlockIt() {
        Invigilator existing = teacher(1L);
        var user = User.builder().username("GV001").role(new Role(3L, "ROLE_TEACHER")).build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(invigilatorRepository.save(any(Invigilator.class))).thenAnswer(inv -> inv.getArgument(0));
        when(userRepository.findByUsername("GV001")).thenReturn(Optional.of(user));

        var inactive = lecturerService.updateLecturer(1L, validDto().isActive(false).build());
        assertFalse(inactive.isActive());
        assertTrue(user.isLocked());
        var active = lecturerService.updateLecturer(1L, validDto().isActive(true).build());
        assertTrue(active.isActive());
        assertTrue(user.isLocked());
        verify(userRepository, times(1)).save(user);
    }

    @Test
    void deactivateLocksOnlyMatchingTeacher() {
        Invigilator existing = teacher(1L);
        var user = User.builder().username("GV001").role(new Role(3L, "ROLE_TEACHER")).build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.findByUsername("GV001")).thenReturn(Optional.of(user));
        lecturerService.deactivateLecturer(1L);
        assertFalse(existing.isActive());
        assertTrue(user.isLocked());
        verify(userRepository).save(user);
    }

    @Test
    void legacyCrossRoleCollisionRejectsUpdateAndDeactivateWithoutMutation() {
        Invigilator existing = teacher(1L);
        var user = User.builder().username("GV001").role(new Role(2L, "ROLE_EXAM_OFFICER")).build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(userRepository.findByUsername("GV001")).thenReturn(Optional.of(user));
        assertThrows(BusinessException.class,
                () -> lecturerService.updateLecturer(1L, validDto().isActive(false).build()));
        assertThrows(BusinessException.class, () -> lecturerService.deactivateLecturer(1L));
        assertTrue(existing.isActive());
        assertEquals("Giảng viên 1", existing.getFullName());
        assertFalse(user.isLocked());
        verify(invigilatorRepository, never()).save(any());
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Ngừng phân công giảng viên không tồn tại -> ResourceNotFoundException")
    void deactivateLecturer_NotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.deactivateLecturer(99L));
    }

    @Test
    @DisplayName("Lấy toàn bộ giảng viên")
    void getAllLecturers_ReturnsMappedList() {
        when(invigilatorRepository.findAll()).thenReturn(List.of(teacher(1L), teacher(2L)));

        List<LecturerDTO> result = lecturerService.getAllLecturers();

        assertEquals(2, result.size());
        assertEquals("GV001", result.get(0).getTeacherCode());
    }

    @Test
    @DisplayName("Lấy giảng viên theo ID thành công")
    void getLecturerById_Success() {
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));

        LecturerDTO result = lecturerService.getLecturerById(1L);

        assertEquals(1L, result.getId());
        assertEquals("gv1@qnu.edu.vn", result.getEmail());
    }

    @Test
    @DisplayName("Lấy giảng viên theo ID không tồn tại -> ResourceNotFoundException")
    void getLecturerById_NotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.getLecturerById(99L));
    }

    // ---------------- Danh sach: phan trang + loc theo Khoa / Bo mon ----------------

    @Test
    @DisplayName("Danh sách có phân trang trả về đúng thông tin trang")
    void searchLecturers_ReturnsPage() {
        Invigilator inv = teacher(1L);
        inv.setDepartmentId(10L);
        when(invigilatorRepository.findAll(ArgumentMatchers.<Specification<Invigilator>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(inv), PageRequest.of(0, 10), 25));

        PageResponse<LecturerDTO> result = lecturerService.searchLecturers(1L, 10L, true, "gv", 0, 10);

        assertEquals(1, result.getItems().size());
        assertEquals(25, result.getTotalElements());
        assertEquals(3, result.getTotalPages());
        assertEquals(10L, result.getItems().get(0).getDepartmentId());
    }

    @Test
    @DisplayName("Danh sách không phân trang (giữ tương thích giao diện) trả về mảng đã lọc")
    void searchAllLecturers_ReturnsList() {
        when(invigilatorRepository.findAll(ArgumentMatchers.<Specification<Invigilator>>any(), any(Sort.class)))
                .thenReturn(List.of(teacher(1L), teacher(2L)));

        List<LecturerDTO> result = lecturerService.searchAllLecturers(1L, null, true, "gv");

        assertEquals(2, result.size());
        assertEquals("GV002", result.get(1).getTeacherCode());
    }

    @Test
    @DisplayName("Kích thước trang bị giới hạn tối đa 100, số trang âm được đưa về 0")
    void searchLecturers_ClampsPageAndSize() {
        when(invigilatorRepository.findAll(ArgumentMatchers.<Specification<Invigilator>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        lecturerService.searchLecturers(null, null, null, null, -5, 1000);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(invigilatorRepository).findAll(ArgumentMatchers.<Specification<Invigilator>>any(), captor.capture());
        assertEquals(0, captor.getValue().getPageNumber());
        assertEquals(100, captor.getValue().getPageSize());
    }

    @Test
    @DisplayName("Kích thước trang nhỏ hơn 1 được đưa về 1")
    void searchLecturers_SizeBelowOneBecomesOne() {
        when(invigilatorRepository.findAll(ArgumentMatchers.<Specification<Invigilator>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        lecturerService.searchLecturers(null, null, null, null, 0, 0);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(invigilatorRepository).findAll(ArgumentMatchers.<Specification<Invigilator>>any(), captor.capture());
        assertEquals(1, captor.getValue().getPageSize());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void runSpecification(Long facultyId, Long departmentId, Boolean active, String keyword) {
        when(invigilatorRepository.findAll(ArgumentMatchers.<Specification<Invigilator>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        lecturerService.searchLecturers(facultyId, departmentId, active, keyword, 0, 10);

        ArgumentCaptor<Specification<Invigilator>> captor = ArgumentCaptor.forClass((Class) Specification.class);
        verify(invigilatorRepository).findAll(captor.capture(), any(Pageable.class));

        Root<Invigilator> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        assertDoesNotThrow(() -> captor.getValue().toPredicate(root, query, cb));
    }

    @Test
    @DisplayName("Bộ lọc động: đủ điều kiện Khoa, Bộ môn, trạng thái, từ khóa")
    void searchLecturers_SpecificationWithAllFilters() {
        runSpecification(1L, 10L, true, "  Nguyen ");
    }

    @Test
    @DisplayName("Bộ lọc động: không có điều kiện nào (từ khóa rỗng bị bỏ qua)")
    void searchLecturers_SpecificationWithoutFilters() {
        runSpecification(null, null, null, "   ");
    }

    // =====================================================================
    //  [UT-4] .. [UT-6]  LICH BAN
    // =====================================================================

    @Test
    @DisplayName("[UT-4] Lưu trữ khai báo ca bận của giảng viên thành công")
    void testRegisterBusyTime_Success() {
        configureBusyTimeWindow(2);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 2)).thenReturn(false);
        when(busyTimeRepository.save(any(LecturerBusyTime.class))).thenAnswer(inv -> {
            LecturerBusyTime b = inv.getArgument(0);
            b.setId(100L);
            return b;
        });

        BusyTimeDTO saved = lecturerService.registerBusyTime(BusyTimeDTO.builder()
                .teacherId(1L).busyDate(BUSY_DATE).busySlot(2).reason("Họp khoa").build());

        assertEquals(100L, saved.getId());
        assertEquals(1L, saved.getTeacherId());
        assertEquals("GV001", saved.getTeacherCode());
        assertEquals(BUSY_DATE, saved.getBusyDate());
        assertEquals(2, saved.getBusySlot());
        assertEquals("Họp khoa", saved.getReason());
        verify(busyTimeRepository, times(1)).save(any(LecturerBusyTime.class));
    }

    @Test
    void sameDayBusyBatchValidatesAllSlotsAndSavesOnlyOnce() {
        configureBusyTimeWindow(2, 3);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));

        lecturerService.registerBusyTimes(1L, BUSY_DATE, List.of(2, 3), "Họp khoa");

        verify(busyTimeRepository).saveAllAndFlush(argThat(rows -> {
            var entries = new java.util.ArrayList<LecturerBusyTime>();
            rows.forEach(entries::add);
            return entries.size() == 2
                    && entries.stream().map(LecturerBusyTime::getBusySlot).toList().equals(List.of(2, 3))
                    && entries.stream().allMatch(row -> row.getTeacherId().equals(1L)
                            && row.getBusyDate().equals(BUSY_DATE) && "Họp khoa".equals(row.getReason())
                            && row.getCreatedAt() == null);
        }));
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    void sameDayBusyBatchWithExistingSecondSlotNeverPersistsFirstSlot() {
        configureBusyTimeWindow(1, 3);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        doReturn(false).when(busyTimeRepository).existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 1);
        doReturn(true).when(busyTimeRepository).existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 3);

        assertThrows(BusinessException.class,
                () -> lecturerService.registerBusyTimes(1L, BUSY_DATE, List.of(1, 3), null));

        verify(busyTimeRepository).existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 1);
        verify(busyTimeRepository, never()).saveAllAndFlush(anyList());
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    void sameDayBusyBatchRejectsDuplicateSelectionsBeforeCheckingStorage() {
        assertThrows(BusinessException.class,
                () -> lecturerService.registerBusyTimes(1L, BUSY_DATE, List.of(1, 1), null));
        verifyNoInteractions(invigilatorRepository, timeframeRepository, busyTimeRepository);
    }

    @Test
    void busyReasonBeyondColumnLimitIsRejectedBeforePersistence() {
        var invalid = BusyTimeDTO.builder().teacherId(1L).busyDate(BUSY_DATE)
                .busySlot(2).reason("a".repeat(256)).build();
        assertThrows(BusinessException.class, () -> lecturerService.registerBusyTime(invalid));
        verifyNoInteractions(busyTimeRepository);
    }

    @Test
    void busyReasonAtColumnLimitIsPreserved() {
        configureBusyTimeWindow(2);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.save(any(LecturerBusyTime.class))).thenAnswer(inv -> inv.getArgument(0));
        var reason = "a".repeat(255);
        var saved = lecturerService.registerBusyTime(BusyTimeDTO.builder()
                .teacherId(1L).busyDate(BUSY_DATE).busySlot(2).reason(reason).build());
        assertEquals(reason, saved.getReason());
        verify(busyTimeRepository).save(any(LecturerBusyTime.class));
    }

    @Test
    @DisplayName("[UT-5] Chặn đăng ký trùng lặp ca bận trong cùng một ngày")
    void testRegisterBusyTime_DuplicateSameDaySameSlot_Rejected() {
        configureBusyTimeWindow(2);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 2)).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class, () -> lecturerService.registerBusyTime(
                BusyTimeDTO.builder().teacherId(1L).busyDate(BUSY_DATE).busySlot(2).build()));

        assertTrue(ex.getMessage().contains("đã đăng ký ca bận"));
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    @DisplayName("Cùng ngày nhưng khác ca thì vẫn được đăng ký")
    void registerBusyTime_SameDayDifferentSlot_Allowed() {
        configureBusyTimeWindow(3);
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.existsByTeacherIdAndBusyDateAndBusySlot(1L, BUSY_DATE, 3)).thenReturn(false);
        when(busyTimeRepository.save(any(LecturerBusyTime.class))).thenAnswer(inv -> inv.getArgument(0));

        BusyTimeDTO saved = lecturerService.registerBusyTime(
                BusyTimeDTO.builder().teacherId(1L).busyDate(BUSY_DATE).busySlot(3).build());

        assertEquals(3, saved.getBusySlot());
    }

    @ParameterizedTest(name = "Ca bận = {0} nằm ngoài khoảng 1-4 bị từ chối")
    @ValueSource(ints = {0, -1, 5, 100})
    void registerBusyTime_InvalidSlot_Rejected(int slot) {
        assertThrows(BusinessException.class, () -> lecturerService.registerBusyTime(
                BusyTimeDTO.builder().teacherId(1L).busyDate(BUSY_DATE).busySlot(slot).build()));
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    @DisplayName("Thiếu mã giảng viên hoặc ngày bận -> BusinessException")
    void registerBusyTime_MissingTeacherOrDate_Rejected() {
        assertThrows(BusinessException.class, () -> lecturerService.registerBusyTime(
                BusyTimeDTO.builder().busyDate(BUSY_DATE).busySlot(1).build()));
        assertThrows(BusinessException.class, () -> lecturerService.registerBusyTime(
                BusyTimeDTO.builder().teacherId(1L).busySlot(1).build()));
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    @DisplayName("Khai báo ca bận cho giảng viên không tồn tại -> ResourceNotFoundException")
    void registerBusyTime_TeacherNotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.registerBusyTime(
                BusyTimeDTO.builder().teacherId(99L).busyDate(BUSY_DATE).busySlot(1).build()));
        verify(busyTimeRepository, never()).save(any());
    }

    @Test
    @DisplayName("[UT-6] Xóa ca bận và kiểm tra danh sách ca bận trả về")
    void testDeleteBusyTime_ThenListReturnsRemaining() {
        Invigilator teacher = teacher(1L);
        LecturerBusyTime toDelete = LecturerBusyTime.builder().id(10L).teacherId(1L).busyDate(BUSY_DATE).busySlot(1).build();
        LecturerBusyTime remaining = LecturerBusyTime.builder().id(11L).teacherId(1L).busyDate(BUSY_DATE).busySlot(4)
                .reason("Dạy lớp").createdAt(LocalDateTime.of(2029, 12, 20, 8, 30)).build();

        when(busyTimeRepository.findByIdAndTeacherId(10L, 1L)).thenReturn(Optional.of(toDelete));
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher));
        when(busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(1L)).thenReturn(List.of(remaining));

        lecturerService.deleteBusyTime(1L, 10L);
        List<BusyTimeDTO> after = lecturerService.getBusyTimes(1L);

        verify(busyTimeRepository, times(1)).delete(toDelete);
        assertEquals(1, after.size());
        assertEquals(11L, after.get(0).getId());
        assertEquals(4, after.get(0).getBusySlot());
        assertEquals(LocalDateTime.of(2029, 12, 20, 8, 30), after.get(0).getCreatedAt());
        assertEquals("GV001", after.get(0).getTeacherCode());
        assertTrue(after.stream().noneMatch(b -> b.getId().equals(10L)));
    }

    @Test
    @DisplayName("Xóa ca bận không tồn tại (hoặc không thuộc giảng viên) -> ResourceNotFoundException")
    void deleteBusyTime_NotFound() {
        when(busyTimeRepository.findByIdAndTeacherId(10L, 1L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.deleteBusyTime(1L, 10L));
        verify(busyTimeRepository, never()).delete(any(LecturerBusyTime.class));
    }

    @Test
    @DisplayName("Danh sách ca bận trả về đúng thứ tự và thông tin")
    void getBusyTimes_ReturnsMappedListInOrder() {
        LecturerBusyTime first = LecturerBusyTime.builder().id(1L).teacherId(1L).busyDate(BUSY_DATE).busySlot(1).build();
        LecturerBusyTime second = LecturerBusyTime.builder().id(2L).teacherId(1L).busyDate(BUSY_DATE.plusDays(1)).busySlot(2).build();
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(1L)).thenReturn(List.of(first, second));

        List<BusyTimeDTO> result = lecturerService.getBusyTimes(1L);

        assertEquals(2, result.size());
        assertEquals(BUSY_DATE, result.get(0).getBusyDate());
        assertEquals(BUSY_DATE.plusDays(1), result.get(1).getBusyDate());
    }

    @Test
    @DisplayName("Giảng viên chưa có ca bận nào -> danh sách rỗng")
    void getBusyTimes_EmptyList() {
        when(invigilatorRepository.findById(1L)).thenReturn(Optional.of(teacher(1L)));
        when(busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(1L)).thenReturn(List.of());

        assertTrue(lecturerService.getBusyTimes(1L).isEmpty());
    }

    @Test
    @DisplayName("Lấy ca bận của giảng viên không tồn tại -> ResourceNotFoundException")
    void getBusyTimes_TeacherNotFound() {
        when(invigilatorRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> lecturerService.getBusyTimes(99L));
    }
}
