package com.ess.modules.student.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.student.entity.Student;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudentAccountProvisioningServiceTest {
    @Mock UserRepository users;
    @Mock RoleRepository roles;
    @Mock PasswordEncoder passwords;
    private StudentAccountProvisioningService service;
    @Captor ArgumentCaptor<List<User>> saved;
    private final Role studentRole = new Role(4L, "ROLE_STUDENT");

    @BeforeEach
    void useProductionDefaults() {
        org.mockito.Mockito.lenient().when(roles.lockAccountIdentifierNamespace()).thenReturn(java.util.Optional.of(new com.ess.modules.auth.entity.Role(1L,"ROLE_ADMIN")));
        service = new StudentAccountProvisioningService(users, roles, passwords);
    }

    @Test
    void repeatedStudentRowsCreateOnlyOneAccountWithNoSharedInitialPassword() {
        when(roles.findByRoleName("ROLE_STUDENT")).thenReturn(Optional.of(studentRole));
        when(passwords.encode(anyString())).thenReturn("unique-hash");
        var student = Student.builder().studentCode("4651050001").fullName("Student").build();
        assertEquals(1, service.provision(List.of(student, student)));
        verify(users).saveAll(saved.capture());
        assertEquals(1, saved.getValue().size());
        assertEquals("ROLE_STUDENT", saved.getValue().get(0).getRole().getRoleName());
        assertTrue(saved.getValue().get(0).isLocked());
        verify(passwords).encode(argThat(raw -> raw != null && raw.length() > 16));
        assertEquals("4651050001@student.qnu.edu.vn", saved.getValue().get(0).getEmail());
    }

    @Test
    void repeatedImportPreservesExistingPasswordAndAccountState() {
        var existing = User.builder().username("SV001").passwordHash("existing-hash")
                .role(studentRole).isLocked(false).build();
        when(users.findByUsernameIn(anyCollection())).thenReturn(List.of(existing));
        assertEquals(0, service.provision(List.of(Student.builder().studentCode("sv001").build())));
        assertEquals("existing-hash", existing.getPasswordHash());
        assertFalse(existing.isLocked());
        verify(users, never()).saveAll(any());
        verifyNoInteractions(passwords);
    }

    @Test
    void previewFindsRoleCollisionWithoutIssuingOrChangingAnyAccount() {
        var existingStudent=User.builder().username("SV001").role(studentRole).build();
        var existingAdmin=User.builder().username("SV002").role(new Role(1L,"ROLE_ADMIN")).build();
        when(users.findByUsernameIn(anyCollection())).thenReturn(List.of(existingStudent,existingAdmin));
        assertEquals(java.util.Set.of("SV002"),service.conflictingStudentCodes(List.of("sv001","sv002"," SV002 ")));
        verify(users).findByUsernameIn(argThat(codes -> codes.size()==2 && codes.containsAll(List.of("SV001","SV002"))));
        verify(users,never()).saveAll(any());
        verifyNoInteractions(roles,passwords);
    }

    @Test
    void studentCodeCannotTakeOverAnotherRoleAccount() {
        when(users.findByUsernameIn(anyCollection())).thenReturn(List.of(User.builder()
                .username("SV001").role(new Role(1L, "ROLE_ADMIN")).build()));
        assertThrows(BusinessException.class,
                () -> service.provision(List.of(Student.builder().studentCode("SV001").build())));
        verify(users, never()).saveAll(any());
    }
}
