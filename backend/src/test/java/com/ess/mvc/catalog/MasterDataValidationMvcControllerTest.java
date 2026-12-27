package com.ess.mvc.catalog;

import com.ess.modules.room.dto.ValidationReportDTO;
import com.ess.modules.room.service.DataValidationScannerService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MasterDataValidationMvcControllerTest {
    private final DataValidationScannerService scanner=mock(DataValidationScannerService.class);
    private final MasterDataValidationMvcController controller=new MasterDataValidationMvcController(scanner);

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
}
