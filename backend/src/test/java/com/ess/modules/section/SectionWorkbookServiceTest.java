package com.ess.modules.section;
import com.ess.common.exception.BusinessException;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import java.io.ByteArrayOutputStream;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SectionWorkbookServiceTest {
    @Test void exactCanonicalTermsAndRosterMismatch() {
        var key=new CourseSectionService.SectionKey(" 2024.1 ","MH1","CNTT","JAVA01");
        assertEquals("2024.1",key.termCode());
        var row=new CourseSectionService.SectionRow(1L,key.termCode(),2L,key.subjectCode(),key.facultyCode(),key.courseClassCode(),3L,1L,true);
        assertDoesNotThrow(()->CourseSectionService.verifyRoster(row,"2024.1","MH1","JAVA01"));
        assertThrows(BusinessException.class,()->CourseSectionService.verifyRoster(row,"2024.2","MH1","JAVA01"));
        assertThrows(BusinessException.class,()->CourseSectionService.verifyRoster(row,"2024.1","MH1","JAVA02"));
    }
    @Test void previewReadsExactKeysWithoutWrites() throws Exception {
        CourseSectionService sections=mock(CourseSectionService.class);
        when(sections.find(any())).thenReturn(Optional.empty());
        SectionWorkbookService service=new SectionWorkbookService(sections,mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class));
        var file=workbook("Teaching",SectionWorkbookService.TEACHING,
            new String[][]{{"2024.1","MH01","CNTT","JAVA01","GV01"},{"2024.1","MH01","CNTT","JAVA02","GV02"}});
        var receipt=service.preview(file);
        assertTrue(receipt.valid(),receipt.errors().toString());
        assertEquals(2,receipt.teachings());
        verify(sections).validateTeacher("GV01");verify(sections).validateTeacher("GV02");
        verify(sections,never()).create(any());verify(sections,never()).assignTeacher(any(),any());
    }
    @Test void conflictingRosterLeavesDatabaseUnchanged() throws Exception {
        CourseSectionService sections=mock(CourseSectionService.class);
        when(sections.find(any())).thenReturn(Optional.empty());
        var service=new SectionWorkbookService(sections,mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class));
        var file=workbook("Roster",SectionWorkbookService.ROSTER,
            new String[][]{{"2024.1","MH01","CNTT","JAVA01","SV01"},{"2024.1","MH01","KKT","JAVA01","SV01"}});
        var receipt=service.preview(file);
        assertFalse(receipt.valid());assertTrue(receipt.errors().stream().anyMatch(e->e.contains("hai lớp")));
        verify(sections,never()).linkEnrollment(any(),any());
    }
    @Test void numericOrFormulaCodesAreRejected() throws Exception {
        CourseSectionService sections=mock(CourseSectionService.class);
        try(var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var sheet=book.createSheet("Teaching");var h=sheet.createRow(0);
            for(int i=0;i<SectionWorkbookService.TEACHING.length;i++)h.createCell(i).setCellValue(SectionWorkbookService.TEACHING[i]);
            var row=sheet.createRow(1);row.createCell(0).setCellValue(20241);
            book.write(out);
            var receipt=new SectionWorkbookService(sections,mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class)).preview(new MockMultipartFile("file","data.xlsx","",out.toByteArray()));
            assertFalse(receipt.valid());verifyNoInteractions(sections);
        }
    }
    @Test void applyRejectsDifferentDigestBeforeAnySectionWrites() throws Exception {
        CourseSectionService sections=mock(CourseSectionService.class);
        var gate=mock(com.ess.modules.constraint.timeblock.ScheduleTimeBlockService.class);
        var service=new SectionWorkbookService(sections,gate);
        var file=workbook("Teaching",SectionWorkbookService.TEACHING,
                new String[][]{{"2024.1","MH01","CNTT","JAVA01","GV01"}});
        assertThrows(BusinessException.class,()->service.apply(file,"different-preview-digest"));
        verify(gate).lockForMutation();
        verifyNoInteractions(sections);
    }
    private MockMultipartFile workbook(String name,String[] headers,String[][] rows)throws Exception{
        try(Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            Sheet sheet=book.createSheet(name);Row header=sheet.createRow(0);
            for(int i=0;i<headers.length;i++)header.createCell(i).setCellValue(headers[i]);
            for(int j=0;j<rows.length;j++){
                Row row=sheet.createRow(j+1);
                for(int i=0;i<rows[j].length;i++)row.createCell(i).setCellValue(rows[j][i]);
            }
            book.write(out);return new MockMultipartFile("file","sections.xlsx","",out.toByteArray());
        }
    }
}
