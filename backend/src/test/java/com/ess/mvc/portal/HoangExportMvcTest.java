package com.ess.mvc.portal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.report.service.ReportExportService;
import com.ess.modules.report.service.ReportService;
import com.ess.modules.schedule.service.ScheduleExportService;
import com.ess.modules.student.service.StudentPortalService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HoangExportMvcTest {
    @Test void selfExcelAndStaffPdfKeepBytesAndHeadersWithoutRestAdapter() {
        var service = mock(StudentPortalService.class);
        var controller = new StudentPortalMvcController(service);
        var actor = new UsernamePasswordAuthenticationToken("SV01", null, List.of());
        byte[] excel = {80, 75, 3, 4};
        byte[] pdf = {37, 80, 68, 70};
        when(service.exportMyExamScheduleExcel("SV01")).thenReturn(excel);
        when(service.exportMyExamSchedulePdf("SV02")).thenReturn(pdf);
        when(service.exportMyExamSchedulePdf("SV01")).thenReturn(pdf);
        var xlsx = controller.excel(actor);
        assertThat(xlsx.getBody()).isEqualTo(excel);
        assertThat(xlsx.getHeaders().getContentDisposition().getFilename()).isEqualTo("lich-thi-ca-nhan-SV01.xlsx");
        assertThat(xlsx.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(xlsx.getHeaders().getContentType().toString()).contains("spreadsheetml.sheet");
        var doc = controller.pdf(actor, " SV02 ");
        assertThat(doc.getBody()).isEqualTo(pdf);
        assertThat(doc.getHeaders().getContentDisposition().getFilename()).isEqualTo("lich-thi-ca-nhan-SV02.pdf");
        assertThat(doc.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(doc.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(controller.pdf(actor,null).getHeaders().getContentDisposition().getFilename())
                .isEqualTo("lich-thi-ca-nhan-SV01.pdf");
        assertThatThrownBy(() -> controller.pdf(actor, "invalid id")).isInstanceOf(BusinessException.class);
        verify(service).exportMyExamScheduleExcel("SV01");
        verify(service).exportMyExamSchedulePdf("SV02");
        verify(service).exportMyExamSchedulePdf("SV01");
        verifyNoMoreInteractions(service);
    }

    @Test void reportExportsRetainServiceFiltersAndDownloadFormat() {
        var reporting = mock(ReportExportService.class);
        var controller = new ReportingMvcController(mock(ReportService.class), reporting, mock(ScheduleExportService.class));
        LocalDate from = LocalDate.of(2027,1,6), to = from.plusDays(3);
        byte[] workbook = {80,75}, pdf = {37,80,68,70};
        when(reporting.exportToExcel(6L, "T1", from, to)).thenReturn(workbook);
        when(reporting.exportToPdf(6L, "T1", from, to)).thenReturn(pdf);
        var excel = controller.export("xlsx",6L,"T1",from,to);
        assertThat(excel.getBody()).isEqualTo(workbook);
        assertThat(excel.getHeaders().getContentDisposition().getFilename()).isEqualTo("bao-cao-thong-ke-ky-thi.xlsx");
        assertThat(excel.getHeaders().getCacheControl()).isEqualTo("no-store");
        var doc = controller.export("PDF",6L,"T1",from,to);
        assertThat(doc.getBody()).isEqualTo(pdf);
        assertThat(doc.getHeaders().getContentDisposition().getFilename()).isEqualTo("bao-cao-thong-ke-ky-thi.pdf");
        assertThat(doc.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        verify(reporting).exportToExcel(6L, "T1", from, to);
        verify(reporting).exportToPdf(6L, "T1", from, to);
    }
}
