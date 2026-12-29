package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.Duration;
import java.util.regex.Pattern;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthSessionService authSessions;
    private final FacultyRepository facultyRepository;

    public Page<UserDTO> getAllUsers(String role, String keyword, Pageable pageable) {
        String normalizedRole = normalizeListRole(role);
        String normalizedKeyword = normalizeKeyword(keyword);

        Page<User> users = (normalizedRole == null && normalizedKeyword == null)
                ? userRepository.findAll(pageable)
                : userRepository.searchUsers(normalizedRole, normalizedKeyword, pageable);
        return users.map(this::mapToDTO);
    }

    @Transactional(readOnly = true)
    public Page<UserDTO> getUsersInFaculty(String role, String keyword, String facultyCode, Pageable pageable) {
        String code = facultyCode.trim();
        if (code.isEmpty() || code.length() > 20) {
            throw new BusinessException("Mã khoa không hợp lệ");
        }
        Faculty faculty = facultyRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new BusinessException("Mã khoa không hợp lệ"));
        return userRepository.searchUsersInFaculty(normalizeListRole(role), normalizeKeyword(keyword),
                faculty.getId(), faculty.getName(), pageable).map(this::mapToDTO);
    }

    private static String normalizeListRole(String role) {
        return StringUtils.hasText(role) ? (role.startsWith("ROLE_") ? role : "ROLE_" + role) : null;
    }

    private static String normalizeKeyword(String keyword) {
        return StringUtils.hasText(keyword) ? keyword.trim() : null;
    }

    public UserStatisticsDTO getUserStatistics() {
        return UserStatisticsDTO.builder()
                .totalUsers(userRepository.count())
                .adminCount(userRepository.countByRole_RoleName("ROLE_ADMIN"))
                .officerCount(userRepository.countByRole_RoleName("ROLE_EXAM_OFFICER"))
                .teacherCount(userRepository.countByRole_RoleName("ROLE_TEACHER"))
                .studentCount(userRepository.countByRole_RoleName("ROLE_STUDENT"))
                .lockedCount(userRepository.countByIsLockedTrue())
                .build();
    }

    public UserDTO getUserById(Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        return mapToDTO(user);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO createUser(CreateUserDTO dto) {
        PasswordInputPolicy.requireWithinBcryptLimit(dto.getPassword());
        lockIdentifierNamespace();
        String username = dto.getUsername().trim();
        String email = dto.getEmail().trim();
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException("Username '" + username + "' đã tồn tại trong hệ thống");
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được sử dụng");
        }
        rejectOtherLoginCandidate(username, null);
        rejectOtherLoginCandidate(email, null);

        String targetRole = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
        Role role = roleRepository.findByRoleName(targetRole)
                .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(dto.getPassword()))
                .fullName(dto.getFullName().trim())
                .email(email)
                .role(role)
                .isLocked(false)
                .failedAttempts(0)
                .build();

        User saved = userRepository.save(user);
        log.info("Tạo mới thành công người dùng: {} với vai trò {}", saved.getUsername(), targetRole);
        return mapToDTO(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO updateUser(Long id, UpdateUserDTO dto) {
        lockIdentifierNamespace();
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        String email = dto.getEmail().trim();
        if (!user.getEmail().equalsIgnoreCase(email) && userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được tài khoản khác sử dụng");
        }
        // Do not block unrelated edits to legacy records; an actual email change must be unambiguous.
        if (!Objects.equals(user.getEmail(), email)) {
            rejectOtherLoginCandidate(email, id);
        }

        user.setFullName(dto.getFullName().trim());
        user.setEmail(email);

        boolean revokeSessions = false;
        if (StringUtils.hasText(dto.getRoleName())) {
            String roleName = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
            Role role = roleRepository.findByRoleName(roleName)
                    .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));
            revokeSessions = user.getRole() == null || !Objects.equals(user.getRole().getRoleName(), role.getRoleName());
            user.setRole(role);
        }

        if (dto.getIsLocked() != null) {
            revokeSessions |= dto.getIsLocked() || user.isLocked() != dto.getIsLocked();
            user.setLocked(dto.getIsLocked());
            user.setLockedUntil(null);
            if (!dto.getIsLocked()) {
                user.setFailedAttempts(0);
            }
        }

        User updated = userRepository.save(user);
        if (revokeSessions) {
            authSessions.revokeForUser(id);
        }
        return mapToDTO(updated);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        if (!StringUtils.hasText(newPassword) || newPassword.length() < 6) {
            throw new BusinessException(400, "Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        PasswordInputPolicy.requireWithinBcryptLimit(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedAttempts(0);
        user.setLocked(false);
        user.setLockedUntil(null);

        userRepository.save(user);
        authSessions.revokeForUser(id);
        log.info("Đã reset mật khẩu thành công cho tài khoản ID: {}", id);
    }

    @Transactional
    public void lockOrUnlockUser(Long id, boolean isLocked) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        user.setLocked(isLocked);
        user.setLockedUntil(null);
        if (!isLocked) {
            user.setFailedAttempts(0);
        }
        userRepository.save(user);
        authSessions.revokeForUser(id);
    }

    /**
     * A shared DB row lock, not a JVM mutex. Acquire before user reads/write locks;
     * READ_COMMITTED observes previous account mutations after a waiter acquires it.
     * Catalog account creation also participates; authentication keeps failing
     * closed for any legacy/external cross-field ambiguity.
     */
    private void lockIdentifierNamespace() {
        roleRepository.lockAccountIdentifierNamespace().orElseThrow(() ->
                new BusinessException(503, "Không thể xác nhận cấu hình vai trò quản trị."));
    }

    /** Apply the same case/collation-aware identifier comparison used during authentication. */
    private void rejectOtherLoginCandidate(String identifier, Long currentUserId) {
        boolean usedByAnother = userRepository.findLoginCandidates(identifier).stream()
                .anyMatch(candidate -> currentUserId == null || !Objects.equals(currentUserId, candidate.getId()));
        if (usedByAnother) {
            throw new BusinessException(409, "Tên đăng nhập hoặc email trùng với tài khoản khác.");
        }
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .role(user.getRole() != null ? user.getRole().getRoleName() : null)
                .isLocked(user.isLocked())
                .failedAttempts(user.getFailedAttempts())
                .lockedUntil(user.getLockedUntil())
                .build();
    }
    /** Separate native MVC import command: no caller-supplied role, password or user ID. */
    @Service
    @RequiredArgsConstructor
    @PreAuthorize("hasRole('ADMIN')")
    public static class BulkAccountImport {
        public static final int MAX_ROWS = 1000;
        private final UserRepository users;
        private final RoleRepository roles;
        private final StudentRepository students;
        private final InvigilatorRepository lecturers;
        private final AuditLogRepository audit;
        private final PasswordEncoder encoder;
        @Autowired @Lazy private ScheduleTimeBlockService schedulingGate;
        private final SecureRandom random = new SecureRandom();
        private static final Pattern CODE = Pattern.compile("[A-Z0-9._-]{1,50}");
        private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)+");

        public enum Kind { GIANG_VIEN, SINH_VIEN }
        public record Row(Kind kind, int line, String code, String email) {}
        public record Review(Row row, String name, String state, String reason) {}
        public record Preview(List<Review> items) {
            public Preview { items = List.copyOf(items); }
            public boolean clean() { return !items.isEmpty() && items.stream().noneMatch(r -> r.state().equals("ERROR")); }
        }
        public record Ticket(String token, Preview preview) {}
        private record Draft(String session, String actor, Instant expiry, List<Row> rows, Preview preview) {}
        private final Map<String,Draft> drafts = new HashMap<>();

        @Transactional(readOnly = true)
        public Ticket preview(String session, String actor, List<Row> rows) {
            if (rows.isEmpty() || rows.size()>MAX_ROWS) throw invalid("Tệp phải có từ 1 đến 1000 dòng tài khoản.");
            var preview = inspect(rows);
            synchronized (drafts) {
                drafts.values().removeIf(d -> !d.expiry().isAfter(Instant.now()) ||
                        (d.session().equals(session) && d.actor().equals(actor)));
                if (drafts.size()>=8) throw invalid("Bộ nhớ bản xem trước đang đầy.");
                String token=UUID.randomUUID().toString();
                drafts.put(token,new Draft(session,actor,Instant.now().plus(Duration.ofMinutes(15)),List.copyOf(rows),preview));
                return new Ticket(token,preview);
            }
        }

        private static BusinessException invalid(String message) { return new BusinessException(400,message); }
        private Draft take(String session, String actor, String token) {
            synchronized (drafts) {
                Draft d=drafts.get(token);
                if(d==null || !d.expiry().isAfter(Instant.now()) || !d.session().equals(session) || !d.actor().equals(actor))
                    throw invalid("Bản xem trước không hợp lệ hoặc đã hết hạn.");
                drafts.remove(token); // one-use token, including a failed or stale apply
                return d;
            }
        }

        public void discard(String session, String actor, String token) { take(session,actor,token); }

        @Transactional(isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
        public int apply(String session, String actor, String token, String ip) {
            Draft d=take(session,actor,token);
            // Same order as catalog data writers: scheduling gate, namespace, user rows.
            schedulingGate.lockForMutation();
            roles.lockAccountIdentifierNamespace().orElseThrow(() -> new BusinessException(503,"Không xác nhận được khóa định danh."));
            Preview current=inspect(d.rows());
            if(!current.clean() || !current.equals(d.preview())) throw new BusinessException(409,"Dữ liệu đã thay đổi hoặc còn lỗi. Hãy tải lại và kiểm tra.");
            User admin=users.findByUsername(actor).flatMap(u -> users.findByIdForUpdate(u.getId()))
                    .filter(u -> u.getRole()!=null && "ROLE_ADMIN".equals(u.getRole().getRoleName()) && !u.isLocked())
                    .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Chỉ Admin hoạt động được nhập tài khoản."));
            List<User> created=new ArrayList<>();
            for (Review r:current.items()) {
                if(!r.state().equals("NEW_LOCKED")) continue;
                Role role=roles.findByRoleName(role(r.row())).orElseThrow(() -> new BusinessException(503,"Thiếu vai trò tài khoản."));
                byte[] secret=new byte[32];
                random.nextBytes(secret);
                String hash=encoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(secret));
                Arrays.fill(secret,(byte)0);
                created.add(User.builder().username(r.row().code()).email(r.row().email()).fullName(r.name())
                        .role(role).passwordHash(hash).isLocked(true).failedAttempts(0).build());
            }
            users.saveAllAndFlush(created);
            audit.save(AuditLog.builder().userId(admin.getId()).action("IMPORT_ACCOUNTS")
                    .targetEntity("UserBatch").afterStateJson("{\"created\":"+created.size()+",\"unchanged\":"+(current.items().size()-created.size())+"}")
                    .ipAddress(ip==null?null:ip.substring(0,Math.min(ip.length(),50))).build());
            users.flush(); // also flushes the appended audit before transaction commit
            return created.size();
        }

        private static String role(Row row) { return row.kind()==Kind.GIANG_VIEN?"ROLE_TEACHER":"ROLE_STUDENT"; }
        private static boolean validEmail(String email) {
            if (email.length()>150 || !EMAIL.matcher(email).matches() || email.contains("..")) return false;
            String[] parts=email.split("@",-1);
            if(parts.length!=2 || parts[0].length()>64 || parts[0].startsWith(".") || parts[0].endsWith("."))return false;
            for(String label:parts[1].split("[.]"))if(label.length()>63 || label.startsWith("-") || label.endsWith("-"))return false;
            return true;
        }
        private Preview inspect(List<Row> rows) {
            Map<String,Integer> counts=new HashMap<>();
            for(Row row:rows) {
                counts.merge(row.code().toLowerCase(Locale.ROOT),1,Integer::sum);
                counts.merge(row.email().toLowerCase(Locale.ROOT),1,Integer::sum);
            }
            List<Review> out=new ArrayList<>();
            for(Row row:rows) {
                if(!CODE.matcher(row.code()).matches() || !validEmail(row.email())) { out.add(error(row,"Mã hoặc email không hợp lệ")); continue; }
                if(counts.get(row.code().toLowerCase(Locale.ROOT))>1 || counts.get(row.email().toLowerCase(Locale.ROOT))>1) {
                    out.add(error(row,"Trùng định danh trong tệp")); continue;
                }
                var teacher=lecturers.findByTeacherCode(row.code());
                var student=students.findByStudentCode(row.code());
                String name;
                if(row.kind()==Kind.GIANG_VIEN) {
                    if(teacher.isEmpty() || student.isPresent() || !teacher.get().isActive() ||
                            !row.code().equals(teacher.get().getTeacherCode()) || teacher.get().getEmail()==null ||
                            !row.email().equalsIgnoreCase(teacher.get().getEmail())) {
                        out.add(error(row,"Không khớp giảng viên hoạt động, mã hoặc email danh mục")); continue;
                    }
                    name=teacher.get().getFullName();
                } else {
                    if(student.isEmpty() || teacher.isPresent() || !row.code().equals(student.get().getStudentCode())) {
                        out.add(error(row,"Không khớp duy nhất một sinh viên trong danh mục")); continue;
                    }
                    name=student.get().getFullName();
                }
                if(name==null || name.isBlank() || name.length()>150) {
                    out.add(error(row,"Họ tên danh mục không hợp lệ")); continue;
                }
                var byCode=users.findLoginCandidates(row.code());
                var byEmail=users.findLoginCandidates(row.email());
                if(byCode.isEmpty() && byEmail.isEmpty()) out.add(new Review(row,name,"NEW_LOCKED","Tạo mới và khóa"));
                else if(byCode.size()==1 && byEmail.size()==1 && Objects.equals(byCode.getFirst().getId(),byEmail.getFirst().getId())) {
                    User u=byCode.getFirst();
                    if(row.code().equals(u.getUsername()) && row.email().equalsIgnoreCase(u.getEmail()) &&
                            u.getRole()!=null && role(row).equals(u.getRole().getRoleName()) && name.equals(u.getFullName()))
                        out.add(new Review(row,name,"EXISTING_UNCHANGED","Giữ nguyên tài khoản, mật khẩu và phiên"));
                    else out.add(error(row,"Tài khoản đã có nhưng không trùng khớp hồ sơ"));
                } else out.add(error(row,"Tên đăng nhập hoặc email đang xung đột"));
            }
            return new Preview(out);
        }
        private static Review error(Row row,String reason) { return new Review(row,"","ERROR",reason); }
    }

}

