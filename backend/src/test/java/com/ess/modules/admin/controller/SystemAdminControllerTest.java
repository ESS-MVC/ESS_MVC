package com.ess.modules.admin.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.service.SystemAdminService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SystemAdminControllerTest {

    @Mock
    private SystemAdminService systemAdminService;

    @InjectMocks
    private SystemAdminController controller;

    @Test
    void controllerRequiresAdminRole() {
        PreAuthorize auth = SystemAdminController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertEquals("hasRole('ADMIN')", auth.value());
    }

    @Test
    void restoreDatabaseRejectsInvalidExtension() {
        MockMultipartFile badFile = new MockMultipartFile("file", "malware.sh", "text/plain", "rm -rf".getBytes());

        assertThrows(BusinessException.class, () -> controller.restoreDatabase(badFile, "pass", "CONFIRM_RESTORE", null));
        verifyNoInteractions(systemAdminService);
    }

    @Test
    void restoreDatabaseRejectsEmptyFile() {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "backup.sql", "text/plain", new byte[0]);

        assertThrows(BusinessException.class, () -> controller.restoreDatabase(emptyFile, "pass", "CONFIRM_RESTORE", null));
        verifyNoInteractions(systemAdminService);
    }

    @Test
    void restoreDatabaseDelegatesTo2FaSafeRestorePipeline() {
        MockMultipartFile sqlFile = new MockMultipartFile("file", "backup.sql", "application/sql", "SELECT 1;".getBytes());

        ResponseEntity<ApiResponse<String>> res = controller.restoreDatabase(sqlFile, "Admin@123", "CONFIRM_RESTORE", null);
        assertEquals(200, res.getStatusCode().value());
        verify(systemAdminService).restoreFromUploadedSql(any(), eq("backup.sql"), eq("admin"), eq("Admin@123"), eq("CONFIRM_RESTORE"));
    }
}
