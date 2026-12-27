package com.ess.modules.student.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.student.entity.Student;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class StudentAccountProvisioningService {
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwords;

    private static final String PRODUCTION_MAIL_DOMAIN = "student.qnu.edu.vn";

    public StudentAccountProvisioningService(
            UserRepository users,
            RoleRepository roles,
            PasswordEncoder passwords
    ) {
        this.users = users;
        this.roles = roles;
        this.passwords = passwords;
    }

    @Transactional(rollbackFor = Exception.class)
    public int provision(Collection<Student> students) {
        Map<String, Student> distinct = new LinkedHashMap<>();
        for (Student student : students) {
            distinct.put(student.getStudentCode().trim().toUpperCase(Locale.ROOT), student);
        }
        if (distinct.isEmpty()) return 0;
        Set<String> existing = new HashSet<>();
        for (User account : users.findByUsernameIn(distinct.keySet())) {
            if (account.getRole() == null || !"ROLE_STUDENT".equals(account.getRole().getRoleName())) {
                throw new BusinessException(409, "MSSV trùng tài khoản có vai trò khác: " + account.getUsername());
            }
            existing.add(account.getUsername().toUpperCase(Locale.ROOT));
        }
        if (existing.size() == distinct.size()) {
            return 0;
        }
        var studentRole = roles.findByRoleName("ROLE_STUDENT")
                .orElseThrow(() -> new BusinessException(503, "Vai trò sinh viên chưa được cấu hình."));
        List<User> created = new ArrayList<>();
        distinct.forEach((code, student) -> {
            if (!existing.contains(code)) {
                created.add(User.builder().username(code).fullName(student.getFullName())
                        .email(code.toLowerCase(Locale.ROOT) + "@" + PRODUCTION_MAIL_DOMAIN)
                        .passwordHash(passwords.encode(UUID.randomUUID().toString()))
                        .role(studentRole).isLocked(true).build());
            }
        });
        if (!created.isEmpty()) users.saveAll(created);
        return created.size();
    }
}
