package com.ess.mvc.catalog;

import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.dto.DataScanReportDTO;
import com.ess.modules.room.dto.InlineEditResultDTO;
import com.ess.modules.room.dto.ConfirmCleanResponseDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import com.ess.modules.room.service.InlineEditService;
import com.ess.modules.schedule.dto.InlineEditDTO;
import com.ess.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MasterDataValidationMvcControllerTest {
    private final DataValidationScannerService scanner=mock(DataValidationScannerService.class);
    private final InlineEditService inlineEdit=mock(InlineEditService.class);
    private final MasterDataValidationMvcController controller=new MasterDataValidationMvcController(scanner, inlineEdit);

    @Test void structuralPassDoesNotPromiseSolvableSchedule() throws Exception {
        var report=ValidationReportDTO.builder().isValid(true).totalErrors(0).totalRecordsScanned(1)
                .errorsByEntity(Map.of()).errors(List.of()).build();
        when(scanner.getLatestValidationReport()).thenReturn(report);
        var model=new ExtendedModelMap();
        assertEquals("mvc/catalog/validation",controller.report(model));
        assertSame(report,model.get("report"));
        var message=(String)model.get("scanMessage");
        assertTrue(message.contains("cấu trúc"));
        assertTrue(message.contains("khả năng sinh lịch"));
        assertFalse(message.contains("sẵn sàng xếp lịch"));
        verify(scanner,never()).validateAll();
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')",MasterDataValidationMvcController.class
            .getMethod("report",Model.class).getAnnotation(PreAuthorize.class).value());
    }
    @Test void structuralFailureRetainsErrorCountAndOfficerRescan() throws Exception {
        var report=ValidationReportDTO.builder().isValid(false).totalErrors(3).totalRecordsScanned(4)
                .errorsByEntity(Map.of("SUBJECT",3)).errors(List.of()).build();
        when(scanner.validateAll()).thenReturn(report);
        var model=new ExtendedModelMap();
        assertEquals("mvc/catalog/validation",controller.scan(model));
        assertSame(report,model.get("report"));
        assertTrue(((String)model.get("scanMessage")).contains("3"));
        verify(scanner).validateAll();
        assertEquals("hasRole('EXAM_OFFICER')",MasterDataValidationMvcController.class
            .getMethod("scan",Model.class).getAnnotation(PreAuthorize.class).value());
    }

    @Test void storedScanDoesNotConfuseStructuralReportWithRepair() throws Exception {
        var report=DataScanReportDTO.builder().totalErrors(1).issues(List.of()).build();
        when(inlineEdit.scanMasterData()).thenReturn(report);
        var model=new ExtendedModelMap();
        assertEquals("mvc/catalog/validation",controller.repair(model));
        assertEquals(true,model.get("repairMode"));
        assertSame(report,model.get("repairReport"));
        verifyNoInteractions(scanner);
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')",MasterDataValidationMvcController.class
            .getMethod("repair",Model.class).getAnnotation(PreAuthorize.class).value());
    }

    @Test void repairUsesExistingServiceAndRedirectReportsValidAndInvalid() throws Exception {
        var payload=InlineEditDTO.builder().entityType("ROOM").entityId(9L).fieldName("capacity").newValue("50").build();
        when(inlineEdit.applyInlineEdit(payload)).thenReturn(InlineEditResultDTO.builder().valid(true).message("saved").build());
        var flash=new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/catalog/validation/repair",controller.edit("ROOM",9L,"capacity","50",flash));
        assertEquals("saved",flash.getFlashAttributes().get("notice"));
        var invalid=InlineEditDTO.builder().entityType("ROOM").entityId(9L).fieldName("capacity").newValue("0").build();
        when(inlineEdit.applyInlineEdit(invalid)).thenReturn(InlineEditResultDTO.builder().valid(false).message("invalid").build());
        var invalidFlash=new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/catalog/validation/repair",controller.edit("ROOM",9L,"capacity","0",invalidFlash));
        assertEquals("invalid",invalidFlash.getFlashAttributes().get("problem"));
        assertFalse(invalidFlash.getFlashAttributes().containsKey("notice"));
        assertEquals("hasRole('EXAM_OFFICER')",MasterDataValidationMvcController.class
            .getMethod("edit",String.class,Long.class,String.class,String.class,RedirectAttributes.class)
            .getAnnotation(PreAuthorize.class).value());
    }

    @Test void repairRejectsIdentifierAndUnlistedOrOversizedValuesWithoutWrites() {
        for (String[] target : List.of(new String[]{"STUDENT","studentCode"},new String[]{"SUBJECT","subjectCode"},
                new String[]{"INVIGILATOR","teacherCode"},new String[]{"ROOM","roomCode"},
                new String[]{"SUBJECT","expectedStudents"},new String[]{"ROOM","isActive"})) {
            var flash=new RedirectAttributesModelMap();
            controller.edit(target[0],9L,target[1],"value",flash);
            assertTrue(flash.getFlashAttributes().containsKey("problem"));
        }
        controller.edit("STUDENT",9L,"fullName","x".repeat(101),new RedirectAttributesModelMap());
        controller.edit("ROOM",0L,"capacity","50",new RedirectAttributesModelMap());
        verifyNoInteractions(inlineEdit);
    }

    @Test void confirmRevalidatesThroughServiceAndDoesNotClaimSuccessOnFailure() throws Exception {
        when(inlineEdit.confirmClean()).thenThrow(new BusinessException("stale errors"))
            .thenReturn(ConfirmCleanResponseDTO.builder().confirmed(true).message("confirmed").build());
        var bad=new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/catalog/validation/repair",controller.confirm(bad));
        assertEquals("stale errors",bad.getFlashAttributes().get("problem"));
        assertFalse(bad.getFlashAttributes().containsKey("notice"));
        var good=new RedirectAttributesModelMap(); controller.confirm(good);
        assertEquals("confirmed",good.getFlashAttributes().get("notice"));
        verify(inlineEdit,times(2)).confirmClean();
        assertEquals("hasRole('EXAM_OFFICER')",MasterDataValidationMvcController.class
            .getMethod("confirm",RedirectAttributes.class).getAnnotation(PreAuthorize.class).value());
    }
}
