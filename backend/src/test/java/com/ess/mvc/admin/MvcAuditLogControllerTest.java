package com.ess.mvc.admin;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.service.AuditLogExportService;
import com.ess.modules.admin.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MvcAuditLogControllerTest {
    private final AuditLogService audit = mock(AuditLogService.class);
    private final AuditLogExportService exports = mock(AuditLogExportService.class);
    private final MvcAuditLogController controller = new MvcAuditLogController(audit, exports);

    @Test
    void listAndExportUseSameFilter() {
        var query = new MvcAuditLogController.AuditQuery();
        query.setUserId(9L);
        query.setKeyword("  sample  ");
        query.setAction("DATABASE_RESTORE");
        query.setFromDate(LocalDateTime.of(2026, 12, 1, 0, 0));
        query.setToDate(LocalDateTime.of(2026, 12, 25, 0, 0));
        when(exports.exportToPdf(query.filter())).thenReturn(new byte[] { 4, 2 });

        assertEquals("mvc/admin/audit-logs", controller.list(query,
                new BeanPropertyBindingResult(query, "query"), 2, 20,
                new ExtendedModelMap(), new MockHttpServletResponse()));
        verify(audit).searchAuditLogs(query.filter(), 2, 20);
        var response = controller.export(query, new BeanPropertyBindingResult(query, "query"), "pdf");
        assertEquals("application/pdf", response.getHeaders().getContentType().toString());
        assertArrayEquals(new byte[] { 4, 2 }, response.getBody());
        verify(exports).exportToPdf(query.filter());
    }

    @Test
    void pageControlsClampAndIncludeNewDesignCAuditActions() {
        var query=new MvcAuditLogController.AuditQuery();var model=new ExtendedModelMap();
        query.setAction("CO_PROPOSAL_APPLY");
        controller.list(query,new BeanPropertyBindingResult(query,"query"),-1,1000,model,new MockHttpServletResponse());
        verify(audit).searchAuditLogs(query.filter(),0,100);
        assertEquals(100,model.get("selectedSize"));
        var labels=(java.util.Map<?,?>)model.get("actionLabels");
        assertTrue(labels.containsKey("CO_PROPOSAL_APPLY"));assertTrue(labels.containsKey("CREATE_TIME_BLOCK"));
    }

    @Test
    void reversedDatesDoNotReadOrExport() {
        var query = new MvcAuditLogController.AuditQuery();
        query.setFromDate(LocalDateTime.of(2026, 12, 25, 0, 0));
        query.setToDate(LocalDateTime.of(2026, 12, 1, 0, 0));
        var response = new MockHttpServletResponse();
        assertEquals("mvc/admin/audit-logs", controller.list(query,
                new BeanPropertyBindingResult(query, "query"), 0, 20, new ExtendedModelMap(), response));
        assertEquals(400, response.getStatus());
        assertThrows(BusinessException.class,
                () -> controller.export(query, new BeanPropertyBindingResult(query, "query"), "xlsx"));
        verifyNoInteractions(audit, exports);
    }
}
