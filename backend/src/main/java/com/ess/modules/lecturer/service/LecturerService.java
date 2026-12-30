package com.ess.modules.lecturer.service;

import com.ess.common.dto.PageResponse;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class LecturerService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    static final int MAX_PAGE_SIZE = 100;
    /** Ca thi trong ngay: 1 (sang som), 2 (giua sang), 3 (dau chieu), 4 (cuoi chieu). */
    static final int MIN_BUSY_SLOT = 1;
    static final int MAX_BUSY_SLOT = 4;
    private static final Pattern QNU_EMAIL = Pattern.compile(LecturerDTO.QNU_EMAIL_REGEX);
    private static final Sort BY_CODE = Sort.by("teacherCode").ascending();

    private final InvigilatorRepository invigilatorRepository;
    private final LecturerBusyTimeRepository busyTimeRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final ExamTimeframeConfigRepository timeframeRepository;

    // ===================== QUAN LY GIANG VIEN =====================

    public List<LecturerDTO> getAllLecturers() {
        return invigilatorRepository.findAll().stream().map(this::mapToDTO).toList();
    }

    /** Danh sach co phan trang, loc theo Khoa/Bo mon. Tham so null bi bo qua; nhieu tham so thi phai thoa tat ca. */
    @Transactional(readOnly = true)
    public PageResponse<LecturerDTO> searchLecturers(Long facultyId, Long departmentId, Boolean active,
                                                     String keyword, int page, int size) {
        PageRequest pageable = PageRequest.of(
                Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), BY_CODE);
        Page<LecturerDTO> result = invigilatorRepository
                .findAll(buildSpecification(facultyId, departmentId, active, keyword), pageable)
                .map(this::mapToDTO);
        return PageResponse.<LecturerDTO>builder()
                .items(result.getContent())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    /** Danh sach KHONG phan trang, cung bo loc (client khong truyen page/size thi nhan ve mang). */
    @Transactional(readOnly = true)
    public List<LecturerDTO> searchAllLecturers(Long facultyId, Long departmentId, Boolean active, String keyword) {
        return invigilatorRepository
                .findAll(buildSpecification(facultyId, departmentId, active, keyword), BY_CODE).stream()
                .map(this::mapToDTO)
                .toList();
    }

    public LecturerDTO getLecturerById(Long id) {
        return mapToDTO(findOrThrow(id));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LecturerDTO createLecturer(LecturerDTO dto) {
        lockSchedulingPolicy();
        lockAccountNamespace();
        String code = dto.getTeacherCode().trim().toUpperCase();
        if (invigilatorRepository.existsByTeacherCode(code)) {
            throw new BusinessException("Mã giảng viên '" + dto.getTeacherCode() + "' đã tồn tại");
        }
        Optional<User> existingAccount = findMatchingTeacherAccount(code);
        Invigilator invigilator = new Invigilator();
        invigilator.setTeacherCode(code);
        invigilator.setActive(true);

        Invigilator saved = invigilatorRepository.save(applyChanges(invigilator, dto));
        autoProvisionLecturerUser(saved, existingAccount);
        log.info("Tạo mới thành công giảng viên: {}", saved.getFullName());
        return mapToDTO(saved);
    }

    private void lockAccountNamespace() {
        if (roleRepository != null)
            roleRepository.lockAccountIdentifierNamespace().orElseThrow(() -> new BusinessException(503,"Thiếu khóa định danh tài khoản."));
    }

    static boolean hasTeacherRole(User user) {
        return user.getRole() != null && "ROLE_TEACHER".equals(user.getRole().getRoleName());
    }

    private Optional<User> findMatchingTeacherAccount(String code) {
        if (userRepository == null) {
            return Optional.empty();
        }
        Optional<User> existing = userRepository.findByUsername(code);
        if (existing.isPresent() && !hasTeacherRole(existing.get())) {
            throw new BusinessException("Mã giảng viên trùng với tài khoản không có vai trò giảng viên.");
        }
        return existing;
    }

    private void lockLinkedTeacherAccount(Optional<User> account) {
        account.ifPresent(user -> {
            user.setLocked(true);
            userRepository.save(user);
        });
    }

    private void autoProvisionLecturerUser(Invigilator inv, Optional<User> existingAccount) {
        if (userRepository == null || roleRepository == null || passwordEncoder == null
                || existingAccount.isPresent()) {
            return;
        }

        UserRepository.checkNewIdentifiers(userRepository, java.util.List.of(inv.getTeacherCode(), inv.getEmail()));
        Role teacherRole = roleRepository.findByRoleName("ROLE_TEACHER")
                .orElseGet(() -> roleRepository.save(new Role(null, "ROLE_TEACHER")));

        User user = User.builder()
                .username(inv.getTeacherCode())
                .fullName(inv.getFullName())
                .email(inv.getEmail())
                .passwordHash(passwordEncoder.encode(java.util.UUID.randomUUID().toString()))
                .role(teacherRole)
                .isLocked(false)
                .failedAttempts(0)
                .build();

        userRepository.save(user);
        userRepository.flush();
        UserRepository.checkPersistedCrossColumnIdentifiers(userRepository, java.util.List.of(inv.getTeacherCode(),inv.getEmail()));
        log.info("Đã tự động khởi tạo tài khoản đăng nhập cho giảng viên {} (BUG-INT-20)", inv.getTeacherCode());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LecturerDTO updateLecturer(Long id, LecturerDTO dto) {
        lockSchedulingPolicy();
        lockAccountNamespace();
        Invigilator invigilator = findOrThrow(id);
        // The persisted code identifies the linked account and historical duties; never rename it
        // through a general profile update, even when no references are currently visible.
        if (!java.util.Objects.equals(invigilator.getTeacherCode(), dto.getTeacherCode())) {
            throw new BusinessException(409, "Không được đổi mã giảng viên đã lưu.");
        }
        Optional<User> account = findMatchingTeacherAccount(invigilator.getTeacherCode());
        applyChanges(invigilator, dto);
        invigilator.setActive(dto.isActive());
        Invigilator saved = invigilatorRepository.save(invigilator);
        if (!saved.isActive()) {
            lockLinkedTeacherAccount(account);
        }
        // Reactivating an invigilator must not unlock an independently locked account.
        return mapToDTO(saved);
    }

    /** Ngung phan cong: chuyen sang khong hoat dong, giu nguyen lich su coi thi. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deactivateLecturer(Long id) {
        lockSchedulingPolicy();
        lockAccountNamespace();
        Invigilator invigilator = findOrThrow(id);
        Optional<User> account = findMatchingTeacherAccount(invigilator.getTeacherCode());
        invigilator.setActive(false);
        invigilatorRepository.save(invigilator);
        lockLinkedTeacherAccount(account);
        log.info("Đã ngừng phân công giảng viên: {}", invigilator.getFullName());
    }

    @Transactional
    public void configureDutyQuota(Long id, int quota) {
        lockSchedulingPolicy();
        if (quota <= 0) {
            throw new BusinessException("Định mức ca coi thi phải lớn hơn 0");
        }
        Invigilator invigilator = findOrThrow(id);
        invigilator.setMaxDutySlots(quota);
        invigilatorRepository.save(invigilator);
    }

    // ===================== LICH BAN (HC-05) =====================

    /** Khai bao ca ban. Mot giang vien khong the khai bao trung cung ngay + cung ca. */
    @Transactional(rollbackFor = Exception.class)
    public BusyTimeDTO registerBusyTime(BusyTimeDTO busyTime) {
        lockSchedulingPolicy();
        if (busyTime.getTeacherId() == null) {
            throw new BusinessException("Thiếu mã giảng viên cần khai báo ca bận");
        }
        if (busyTime.getBusyDate() == null) {
            throw new BusinessException("Ngày bận không được để trống");
        }
        if (busyTime.getBusySlot() < MIN_BUSY_SLOT || busyTime.getBusySlot() > MAX_BUSY_SLOT) {
            throw new BusinessException("Ca bận phải nằm trong khoảng từ " + MIN_BUSY_SLOT + " đến " + MAX_BUSY_SLOT);
        }
        if (busyTime.getReason() != null && busyTime.getReason().length() > 255) {
            throw new BusinessException("Lý do ca bận không được vượt quá 255 ký tự.");
        }
        Invigilator invigilator = invigilatorRepository.findById(busyTime.getTeacherId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên"));

        requireConfiguredBusyTime(busyTime);

        requireNotRegistered(busyTime.getTeacherId(), busyTime.getBusyDate(), busyTime.getBusySlot());

        LecturerBusyTime saved = busyTimeRepository.save(LecturerBusyTime.builder()
                .teacherId(busyTime.getTeacherId())
                .busyDate(busyTime.getBusyDate())
                .busySlot(busyTime.getBusySlot())
                .reason(busyTime.getReason())
                .build());

        log.info("Đã ghi nhận ca bận cho giảng viên {} ngày {} ca {}",
                invigilator.getFullName(), saved.getBusyDate(), saved.getBusySlot());
        return mapBusyToDTO(saved, invigilator);
    }

    /** Same-day MVC selection: validate everything before writing, in one transaction. */
    @Transactional(rollbackFor = Exception.class)
    public void registerBusyTimes(Long teacherId, LocalDate date, List<Integer> slots, String reason) {
        lockSchedulingPolicy();
        if (teacherId == null || date == null || slots == null || slots.isEmpty()
                || slots.size() > MAX_BUSY_SLOT) {
            throw new BusinessException("Hãy chọn giảng viên, ngày bận và từ 1 đến 4 ca.");
        }
        if (reason != null && reason.length() > 255) {
            throw new BusinessException("Lý do ca bận không được vượt quá 255 ký tự.");
        }
        var uniqueSlots = new LinkedHashSet<Integer>();
        for (Integer slot : slots) {
            if (slot == null || slot < MIN_BUSY_SLOT || slot > MAX_BUSY_SLOT) {
                throw new BusinessException("Ca bận phải nằm trong khoảng từ " + MIN_BUSY_SLOT + " đến " + MAX_BUSY_SLOT);
            }
            if (!uniqueSlots.add(slot)) {
                throw new BusinessException("Ca bận bị chọn trùng: " + slot);
            }
        }

        findOrThrow(teacherId);
        var timeframe = timeframeRepository.findTopByOrderByIdDesc().orElse(null);
        requireConfiguredBusyDate(date, timeframe);
        for (Integer slot : uniqueSlots) {
            requireConfiguredBusySlot(slot, timeframe);
            requireNotRegistered(teacherId, date, slot);
        }

        // The DB unique constraint is the final safeguard; a failed flush rolls back the whole command.
        busyTimeRepository.saveAllAndFlush(uniqueSlots.stream()
                .map(slot -> LecturerBusyTime.builder()
                        .teacherId(teacherId).busyDate(date).busySlot(slot).reason(reason).build())
                .toList());
    }

    private void requireNotRegistered(Long teacherId, LocalDate date, int slot) {
        if (busyTimeRepository.existsByTeacherIdAndBusyDateAndBusySlot(teacherId, date, slot)) {
            throw new BusinessException("Giảng viên đã đăng ký ca bận này (ngày " + date + ", ca " + slot + ")");
        }
    }

    /** Busy declarations are valid only in the current exam calendar (ESS-95). */
    private void requireConfiguredBusyTime(BusyTimeDTO busyTime) {
        var timeframe = timeframeRepository.findTopByOrderByIdDesc().orElse(null);
        requireConfiguredBusyDate(busyTime.getBusyDate(), timeframe);
        requireConfiguredBusySlot(busyTime.getBusySlot(), timeframe);
    }

    static void requireConfiguredBusyDate(LocalDate date, ExamTimeframeConfig timeframe) {
        if (timeframe == null || timeframe.getStartDate() == null || timeframe.getEndDate() == null) {
            throw new BusinessException(409, "Khung thời gian thi chưa được cấu hình đầy đủ.");
        }
        if (date.isBefore(timeframe.getStartDate()) || date.isAfter(timeframe.getEndDate())) {
            throw new BusinessException(409, "Ngày thi nằm ngoài khung kỳ thi: " + date);
        }
        if (timeframe.getExcludedDates() != null && timeframe.getExcludedDates().contains(date)) {
            throw new BusinessException(409, "Ngày thi là ngày nghỉ đã cấu hình: " + date);
        }
    }

    static void requireConfiguredBusySlot(int slot, ExamTimeframeConfig timeframe) {
        if (timeframe == null || timeframe.getSlots() == null || timeframe.getSlots().stream()
                .noneMatch(configured -> configured.getSlotNumber() == slot && configured.isEnabled())) {
            throw new BusinessException(409, "Ca thi không được bật: " + slot);
        }
    }

    @Transactional(readOnly = true)
    public List<BusyTimeDTO> getBusyTimes(Long teacherId) {
        Invigilator invigilator = findOrThrow(teacherId);
        return busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(teacherId).stream()
                .map(b -> mapBusyToDTO(b, invigilator))
                .toList();
    }

    /** Huy (xoa) mot ca ban da khai bao. */
    @Transactional(rollbackFor = Exception.class)
    public void deleteBusyTime(Long teacherId, Long busyTimeId) {
        lockSchedulingPolicy();
        LecturerBusyTime busyTime = busyTimeRepository.findByIdAndTeacherId(busyTimeId, teacherId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca bận với ID: " + busyTimeId));
        busyTimeRepository.delete(busyTime);
        log.info("Đã hủy ca bận {} của giảng viên {}", busyTimeId, teacherId);
    }

    // ===================== HAM HO TRO =====================

    private Specification<Invigilator> buildSpecification(Long facultyId, Long departmentId, Boolean active, String keyword) {
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (facultyId != null) p.add(cb.equal(root.get("facultyId"), facultyId));
            if (departmentId != null) p.add(cb.equal(root.get("departmentId"), departmentId));
            if (active != null) p.add(cb.equal(root.get("isActive"), active));
            if (keyword != null && !keyword.isBlank()) {
                String like = "%" + keyword.trim().toLowerCase() + "%";
                p.add(cb.or(cb.like(cb.lower(root.get("fullName")), like),
                        cb.like(cb.lower(root.get("teacherCode")), like)));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
    }

    private Invigilator findOrThrow(Long id) {
        return invigilatorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giảng viên với ID: " + id));
    }

    /** Kiem tra rang buoc (maxSlots > 0, email @qnu.edu.vn) roi gan cac truong dung chung cho create/update. */
    private Invigilator applyChanges(Invigilator i, LecturerDTO dto) {
        if (dto.getMaxDutySlots() <= 0) {
            throw new BusinessException("Định mức ca coi thi phải là số nguyên dương lớn hơn 0");
        }
        String email = dto.getEmail();
        if (email == null || !QNU_EMAIL.matcher(email.trim()).matches()) {
            throw new BusinessException("Email giảng viên phải có đuôi @qnu.edu.vn");
        }
        i.setFullName(dto.getFullName().trim());
        i.setEmail(email.trim().toLowerCase());
        i.setPhone(dto.getPhone());
        i.setMaxDutySlots(dto.getMaxDutySlots());
        i.setFacultyId(dto.getFacultyId());
        if (dto.getDepartmentId() != null) {
            i.setDepartmentId(dto.getDepartmentId());
        }
        return i;
    }

    private LecturerDTO mapToDTO(Invigilator i) {
        return LecturerDTO.builder()
                .id(i.getId())
                .teacherCode(i.getTeacherCode())
                .fullName(i.getFullName())
                .email(i.getEmail())
                .phone(i.getPhone())
                .maxDutySlots(i.getMaxDutySlots())
                .facultyId(i.getFacultyId())
                .departmentId(i.getDepartmentId())
                .isActive(i.isActive())
                .build();
    }

    private BusyTimeDTO mapBusyToDTO(LecturerBusyTime b, Invigilator invigilator) {
        return BusyTimeDTO.builder()
                .id(b.getId())
                .teacherId(b.getTeacherId())
                .teacherCode(invigilator.getTeacherCode())
                .busyDate(b.getBusyDate())
                .busySlot(b.getBusySlot())
                .reason(b.getReason())
                .createdAt(b.getCreatedAt())
                .build();
    }
}