package com.ess.mvc.portal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.report.service.ReportExportServiceImpl;
import com.ess.modules.report.service.ReportServiceImpl;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.MasterScheduleExportFilter;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.service.ScheduleExportServiceImpl;
import com.ess.modules.student.entity.Subject;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoomAndDepartmentReportingTest {
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ExamSessionRepository sessions = mock(ExamSessionRepository.class);
    private final RoomRepository rooms = mock(RoomRepository.class);
    private final InvigilatorRepository lecturers = mock(InvigilatorRepository.class);
    private final ReportServiceImpl report = new ReportServiceImpl(schedules, sessions, rooms, lecturers);
    private final ScheduleExportServiceImpl export = new ScheduleExportServiceImpl(schedules, sessions);

    @Test void drawingAndUnknownRoomsHaveTheirOwnCountsInUiDataAndBothFileFormats() throws Exception {
        var schedule = schedule(1);
        var list = List.of(session(schedule,1,"SUB-THEORY","THEORY",101L),
                session(schedule,2,"SUB-LAB","LAB",101L),
                session(schedule,3,"SUB-COMPUTER","COMPUTER_ROOM",101L),
                session(schedule,4,"SUB-DRAW","DRAWING",102L),
                session(schedule,5,"SUB-NOROOM",null,null),
                session(schedule,6,"SUB-STANDARD","STANDARD",102L));
        when(schedules.findById(20L)).thenReturn(Optional.of(schedule));
        when(sessions.findByExamScheduleId(20L)).thenReturn(list);
        var overview = report.getOverview(20L,null,null,null);
        assertThat(overview.getTotalSessions()).isEqualTo(6);
        assertThat(overview.getTheorySessionsCount()).isEqualTo(2);
        assertThat(overview.getLabSessionsCount()).isEqualTo(2);
        assertThat(overview.getPracticalLabSessionsCount()).isEqualTo(1);
        assertThat(overview.getComputerRoomSessionsCount()).isEqualTo(1);
        assertThat(overview.getDrawingSessionsCount()).isEqualTo(1);
        assertThat(overview.getOtherRoomSessionsCount()).isEqualTo(1);
        var reportExport = new ReportExportServiceImpl(report);
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(reportExport.exportToExcel(20L,null,null,null)))) {
            Map<String,String> rows=new HashMap<>();
            for(var row:wb.getSheet("TongQuan")) rows.put(row.getCell(0).getStringCellValue(),row.getCell(1).getStringCellValue());
            assertThat(rows).containsEntry("Số ca phòng vẽ","1").containsEntry("Số ca phòng khác/chưa xác định","1")
                    .containsEntry("Số ca phòng thực hành/máy tính","2")
                    .containsEntry("Số ca phòng lý thuyết","2")
                    .containsEntry("Trong đó: số ca phòng TH (LAB)","1")
                    .containsEntry("Trong đó: số ca phòng máy tính","1");
        }
        assertThat(pdfText(reportExport.exportToPdf(20L,null,null,null))).contains("Ca phòng vẽ","Ca phòng thực hành/máy tính","Ca phòng khác/chưa xác định");
    }

    @Test void numericDepartmentIdSeparatesSubjectsInSameFacultyAndWorksCombinedWithFaculty() throws Exception {
        var schedule=schedule(1);
        var a=session(schedule,1,"SUB-DEPT-101","THEORY",101L);
        var b=session(schedule,2,"SUB-DEPT-102","THEORY",102L);
        var missing=session(schedule,3,"SUB-DEPT-MISSING","THEORY",null);
        var overlap=session(schedule,4,"SUB-DEPT-1010","THEORY",1010L);
        when(schedules.findById(20L)).thenReturn(Optional.of(schedule));
        when(sessions.findByExamScheduleId(20L)).thenReturn(List.of(a,b,missing,overlap));
        var filter=MasterScheduleExportFilter.builder().faculty("TEST FACULTY").department("101").build();
        assertThat(subjectCodes(export.exportMasterScheduleExcel(20L,filter))).containsExactly("SUB-DEPT-101");
        var pdf=pdfText(export.exportMasterSchedulePdf(20L,filter));
        assertThat(pdf).contains("SUB-DEPT-101").doesNotContain("SUB-DEPT-102","SUB-DEPT-MISSING","SUB-DEPT-1010");
        // Old textual alias retained only for old clients; not a BM ID lookup.
        assertThat(subjectCodes(export.exportMasterScheduleExcel(20L,MasterScheduleExportFilter.builder()
                .department("TEST FACULTY").build()))).hasSize(4);
        assertThatThrownBy(()->export.exportMasterScheduleExcel(20L,
                MasterScheduleExportFilter.builder().department("9223372036854775808").build()))
                .isInstanceOf(BusinessException.class);
    }

    @Test void v2PracticalUsesPinnedDepartmentRatherThanCurrentSubjectOrInvigilator() throws Exception {
        var schedule=schedule(2);
        var a=session(schedule,1,"SUB-PIN","DRAWING",999L);
        a.getSubject().setExamFormat("PRACTICAL");
        a.setResponsibleDepartmentIdSnapshot(101L);
        var b=session(schedule,2,"SUB-NEW","DRAWING",101L);
        b.getSubject().setExamFormat("PRACTICAL");
        b.setResponsibleDepartmentIdSnapshot(102L);
        var missing=session(schedule,3,"SUB-MISSING","DRAWING",101L);
        missing.getSubject().setExamFormat("PRACTICAL");
        when(schedules.findById(20L)).thenReturn(Optional.of(schedule));
        when(sessions.findByExamScheduleId(20L)).thenReturn(List.of(a,b,missing));
        assertThat(subjectCodes(export.exportMasterScheduleExcel(20L,MasterScheduleExportFilter.builder()
                .department("101").build()))).containsExactly("SUB-PIN");
    }

    private ExamSchedule schedule(int policy) {
        return ExamSchedule.builder().id(20L).status("PUBLISHED").academicTerm("QA").policyVersion(policy).build();
    }
    private ExamSession session(ExamSchedule schedule,long id,String code,String type,Long dept) {
        var room=type==null?null:Room.builder().id(id).roomCode("QA"+id).building("QA").roomType(type).capacity(40).build();
        return ExamSession.builder().id(id).examSchedule(schedule).room(room)
                .subject(Subject.builder().id(id).subjectCode(code).subjectName(code).faculty("TEST FACULTY")
                        .responsibleDepartmentId(dept).examFormat("MULTIPLE_CHOICE").build())
                .examDate(LocalDate.of(2027,1,6)).timeSlot(1).durationMinutes(60)
                .invigilators(new ArrayList<>()).registrations(new ArrayList<>()).build();
    }
    private List<String> subjectCodes(byte[] bytes) throws Exception {
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            List<String> codes=new ArrayList<>();
            for(var row:wb.getSheetAt(0)) {
                var cell=row.getCell(1);
                if(cell!=null && cell.getStringCellValue().startsWith("SUB-")) codes.add(cell.getStringCellValue());
            }
            return codes;
        }
    }
    private String pdfText(byte[] bytes) throws Exception {
        try(var reader=new PdfReader(bytes)) {
            var extractor=new PdfTextExtractor(reader);
            var text=new StringBuilder();
            for(int page=1;page<=reader.getNumberOfPages();page++)text.append(extractor.getTextFromPage(page)).append(' ');
            return text.toString();
        }
    }
}
