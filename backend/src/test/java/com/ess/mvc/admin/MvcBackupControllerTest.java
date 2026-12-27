package com.ess.mvc.admin;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.dto.BackupOverviewDTO;
import com.ess.modules.admin.dto.BackupRecordDTO;
import com.ess.modules.admin.service.SystemAdminService;
import com.ess.modules.admin.service.BackupEligibilityException;
import java.io.OutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MvcBackupControllerTest {
    private final SystemAdminService service = mock(SystemAdminService.class);
    private final MvcBackupController controller = new MvcBackupController(service);
    private final UsernamePasswordAuthenticationToken actor = new UsernamePasswordAuthenticationToken("admin", null);

    @Test
    void catalogDisplaysOnlyExistingTargetWhenNotInMaintenance() {
        var item = BackupRecordDTO.builder().id(9L).fileName("backup.sql").build();
        when(service.getBackupOverview()).thenReturn(
                BackupOverviewDTO.builder().maintenanceMode(true).items(List.of(item)).build());
        var model = new ExtendedModelMap();
        assertEquals("mvc/admin/backups", controller.catalog(9L, model, new MockHttpServletResponse()));
        assertFalse(model.containsAttribute("restoreTarget"));
        verify(service).getBackupOverview();
        verifyNoMoreInteractions(service);
    }

    @Test
    void createUsesAuthenticatedActorAndRedirectsOnlyAfterCompletion() {
        var redirect = new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/admin/backups", controller.create("  before-demo  ", actor,
                redirect, new ExtendedModelMap(), new MockHttpServletResponse()));
        verify(service).createBackup("MANUAL", "admin", "before-demo");
        assertNotNull(redirect.getFlashAttributes().get("success"));
    }

    @Test
    void rejectsOversizedNoteBeforeCreatingBackup() {
        var response = new MockHttpServletResponse();
        assertEquals("mvc/admin/operation-result", controller.create("x".repeat(501), actor,
                new RedirectAttributesModelMap(), new ExtendedModelMap(), response));
        assertEquals(400, response.getStatus());
        verify(service).isMaintenanceMode();
        verifyNoMoreInteractions(service);
    }

    @Test
    void catalogRestoreKeepsExactCredentialsAndSuccessDoesNotRequireFlashSession() {
        var model = new ExtendedModelMap();
        assertEquals("mvc/admin/operation-result", controller.restoreFromCatalog(9L, "test-password",
                "CONFIRM_RESTORE", actor, model, new MockHttpServletResponse()));
        verify(service).restoreFromBackupId(9L, "admin", "test-password", "CONFIRM_RESTORE");
        assertEquals(true, model.get("success"));
        assertFalse(model.toString().contains("test-password"));
    }

    @Test
    void catalogRestoreRejectionRetainsStatusAndDoesNotClaimSuccess() {
        doThrow(new BusinessException(409, "filesystem detail"))
                .when(service).restoreFromBackupId(9L, "admin", "test-password", "CONFIRM_RESTORE");
        when(service.isMaintenanceMode()).thenReturn(true);
        var model = new ExtendedModelMap();
        var response = new MockHttpServletResponse();
        assertEquals("mvc/admin/operation-result", controller.restoreFromCatalog(9L, "test-password",
                "CONFIRM_RESTORE", actor, model, response));
        assertEquals(409, response.getStatus());
        assertEquals(false, model.get("success"));
        assertEquals(true, model.get("maintenance"));
        assertFalse(model.toString().contains("filesystem detail"));
    }

    @Test
    void invalidUploadDoesNotCallRestorePipeline() {
        var model = new ExtendedModelMap();
        var response = new MockHttpServletResponse();
        var upload = new MockMultipartFile("file", "wrong.txt", "text/plain", "test".getBytes());
        assertEquals("mvc/admin/operation-result", controller.restoreFromUpload(upload, "test-password",
                "CONFIRM_RESTORE", actor, model, response));
        assertEquals(400, response.getStatus());
        verify(service).isMaintenanceMode();
        verifyNoMoreInteractions(service);
    }

    @Test
    void downloadWritesOnlyVerifiedBytesAndUsesNoStoreAttachmentHeaders() throws Exception {
        var artifact=mock(SystemAdminService.VerifiedBackupDownload.class);
        when(artifact.fileName()).thenReturn("backup_ess_20261227_120000.sql");
        byte[] bytes={83,81,76};when(artifact.size()).thenReturn(3L);
        doAnswer(i->{i.<OutputStream>getArgument(0).write(bytes);return null;}).when(artifact).writeTo(any());
        when(service.openVerifiedDownload(7L)).thenReturn(artifact);
        var response=new MockHttpServletResponse();
        assertNull(controller.download(7L,new ExtendedModelMap(),response));
        assertArrayEquals(bytes,response.getContentAsByteArray());
        assertTrue(response.getHeader("Content-Disposition").contains("backup_ess_20261227_120000.sql"));
        assertEquals("no-store",response.getHeader("Cache-Control"));
        assertEquals("3",response.getHeader("Content-Length"));
        verify(artifact).close();
    }

    @Test
    void checksumAndSchemaFailuresIdentifyReasonWithoutRawPath() {
        for (var reason:List.of(BackupEligibilityException.Reason.CHECKSUM,BackupEligibilityException.Reason.SCHEMA,
                BackupEligibilityException.Reason.CATALOG,BackupEligibilityException.Reason.FLYWAY)) {
            doThrow(new BackupEligibilityException(409,reason,"private filesystem diagnostic"))
                .when(service).restoreFromBackupId(9L,"admin","test-password","CONFIRM_RESTORE");
            var response=new MockHttpServletResponse();var model=new ExtendedModelMap();
            assertEquals("mvc/admin/operation-result",controller.restoreFromCatalog(9L,"test-password","CONFIRM_RESTORE",actor,model,response));
            assertEquals(409,response.getStatus());assertEquals(false,model.get("success"));
            String message=(String)model.get("message");
            assertFalse(message.contains("private filesystem diagnostic"));
            String expected=switch(reason) {
                case CHECKSUM -> "SHA-256";case SCHEMA -> "cấu trúc";case CATALOG -> "danh mục";case FLYWAY -> "Flyway";
                default -> throw new IllegalStateException();
            };
            assertTrue(message.contains(expected),message);
        }
    }

    @Test
    void rejectedDownloadRendersFailureNotAnAttachment() {
        when(service.openVerifiedDownload(9L)).thenThrow(new BackupEligibilityException(404,
                BackupEligibilityException.Reason.CATALOG,"private"));
        var response=new MockHttpServletResponse();var model=new ExtendedModelMap();
        assertEquals("mvc/admin/operation-result",controller.download(9L,model,response));
        assertEquals(404,response.getStatus());assertNull(response.getHeader("Content-Disposition"));
        assertEquals(false,model.get("success"));
    }

    @Test
    void deniedAdminViewRetains403AndNoCredentialDetail() {
        var denied=new MvcAdminPageAdvice().forbidden();
        assertEquals(403,denied.getStatus().value());
        assertEquals("mvc/admin/operation-result",denied.getViewName());
        assertEquals(true,denied.getModel().get("accessDenied"));
    }

    @Test
    void auditLabelCannotInjectPathOrControlCharacters() {
        assertEquals("backup.sql", MvcBackupController.safeAuditLabel("C:\\folder\\backup.sql"));
        assertEquals("tep-sao-luu-tai-len.sql", MvcBackupController.safeAuditLabel("unsafe\"name.sql"));
    }
}
