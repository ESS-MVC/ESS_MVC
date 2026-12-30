package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.StudentScopedPreview;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.room.service.CatalogIdentityGuard;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.room.service.RoomValidator;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.impl.SubjectServiceImpl;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkbookDraftStoreTest {
    private final RoomRepository roomRepo=mock(RoomRepository.class);
    private final SubjectRepository subjectRepo=mock(SubjectRepository.class);
    private final RoomService rooms=new RoomService(roomRepo,new RoomValidator());
    private final SubjectServiceImpl subjects=new SubjectServiceImpl(subjectRepo,roomRepo,
            mock(StudentRegistrationRepository.class),mock(CatalogIdentityGuard.class));
    private final MutableClock clock=new MutableClock();
    private final StudentService students=mock(StudentService.class);
    private final LecturerExcelImportService lecturers=mock(LecturerExcelImportService.class);
    private final BusyTimeExcelImportService busyTimes=mock(BusyTimeExcelImportService.class);
    private final WorkbookDraftStore store=new WorkbookDraftStore(rooms,subjects,students,lecturers,busyTimes,clock);
    private static final WorkbookDraftStore.Module ROOM=WorkbookDraftStore.Module.ROOMS;
    private static final WorkbookDraftStore.Module SUBJECT=WorkbookDraftStore.Module.SUBJECTS;

    @Test void inlineStringRoomRepairAppliesCorrectedValueAndPreservesOtherRows() throws Exception {
        var file=inlineWorkbook("rooms.xlsx",List.of(List.of("Mã phòng","Sức chứa","Loại phòng","Tòa nhà","Tầng"),
                List.of("RINLINE1","0","STANDARD","A & B","1"),List.of("RINLINE2","41","LAB","C","2")));
        assertInlineCell(file,"B2","0");
        var saved=new AtomicReference<List<Room>>();
        when(roomRepo.saveAll(anyList())).thenAnswer(inv->{List<Room> rows=inv.getArgument(0);saved.set(rows);return rows;});
        String token=store.start("inline","officer",ROOM,file).getToken();
        var before=store.page("inline","officer",ROOM,token,0);
        assertEquals("0",value(before,2,"capacity"));assertEquals(1,before.issueCount());
        verify(roomRepo,never()).saveAll(anyList());
        store.edit("inline","officer",ROOM,token,before.version(),2,"capacity","40");
        var after=store.page("inline","officer",ROOM,token,0);
        assertEquals("40",value(after,2,"capacity"),"inlineStr repair must replace the old inline value");
        assertTrue(after.clean());assertEquals(0,after.issueCount());
        assertEquals("A & B",value(after,2,"building"));assertEquals("41",value(after,3,"capacity"));
        assertEquals("LAB",value(after,3,"roomType"));assertEquals("2",value(after,3,"floor"));
        verify(roomRepo,never()).saveAll(anyList());
        assertEquals(2,store.apply("inline","officer",ROOM,token,after.version()).importedRows());
        assertEquals(List.of("RINLINE1","RINLINE2"),saved.get().stream().map(Room::getRoomCode).toList());
        assertEquals(List.of(40,41),saved.get().stream().map(Room::getCapacity).toList());
        assertEquals(List.of("A & B","C"),saved.get().stream().map(Room::getBuilding).toList());
        assertEquals(List.of(1,2),saved.get().stream().map(Room::getFloor).toList());
        verify(roomRepo).saveAll(anyList());
    }

    @Test void inlineStringSubjectRepairsKeepExactBigintAndOtherCells() throws Exception {
        var file=inlineWorkbook("subjects.xlsx",List.of(SubjectServiceImpl.EXTENDED_HEADERS,
                List.of("MINLINE1","QA & Demo","CNTT","ORAL","LAB","75","20","Không","9007199254740993"),
                List.of("MINLINE2","Second","CNTT","ESSAY","NONE","120","21","Không","invalid")));
        assertInlineCell(file,"F2","75");assertInlineCell(file,"I2","9007199254740993");assertInlineCell(file,"I3","invalid");
        when(subjectRepo.findAll()).thenReturn(List.of());
        var saved=new AtomicReference<List<Subject>>();
        when(subjectRepo.saveAll(anyList())).thenAnswer(inv->{List<Subject> rows=inv.getArgument(0);saved.set(rows);return rows;});
        String token=store.start("inline","officer",SUBJECT,file).getToken();
        var before=store.page("inline","officer",SUBJECT,token,0);assertEquals(2,before.issueCount());
        store.edit("inline","officer",SUBJECT,token,before.version(),2,"defaultDuration","90");
        var partial=store.page("inline","officer",SUBJECT,token,0);
        assertEquals("90",value(partial,2,"defaultDuration"),"edited inline duration must be visible");
        assertEquals(1,partial.issueCount());assertEquals("9007199254740993",value(partial,2,"responsibleDepartmentId"));
        store.edit("inline","officer",SUBJECT,token,partial.version(),3,"responsibleDepartmentId","9007199254740995");
        var after=store.page("inline","officer",SUBJECT,token,0);assertTrue(after.clean());
        assertEquals("9007199254740995",value(after,3,"responsibleDepartmentId"));
        assertEquals("QA & Demo",value(after,2,"subjectName"));assertEquals("120",value(after,3,"defaultDuration"));
        verify(subjectRepo,never()).saveAll(anyList());
        assertEquals(2,store.apply("inline","officer",SUBJECT,token,after.version()).importedRows());
        assertEquals(List.of(9_007_199_254_740_993L,9_007_199_254_740_995L),saved.get().stream().map(Subject::getResponsibleDepartmentId).toList());
        assertEquals(List.of(90,120),saved.get().stream().map(Subject::getDefaultDuration).toList());
        assertEquals(List.of("QA & Demo","Second"),saved.get().stream().map(Subject::getSubjectName).toList());
    }

    @Test void binaryXlsRoomRepairStillPreservesWorkbookAndWritesExactValue() throws Exception {
        MockMultipartFile file;
        try(Workbook book=new HSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            Sheet sheet=book.createSheet();row(sheet,0,List.of("Mã phòng","Sức chứa","Loại phòng","Tòa nhà","Tầng"));
            row(sheet,1,List.of("RXLS","0","STANDARD","BIN","2"));book.write(out);
            file=new MockMultipartFile("file","rooms.xls","application/vnd.ms-excel",out.toByteArray());
        }
        var saved=new AtomicReference<List<Room>>();
        when(roomRepo.saveAll(anyList())).thenAnswer(inv->{List<Room> rows=inv.getArgument(0);saved.set(rows);return rows;});
        String token=store.start("xls","officer",ROOM,file).getToken();
        var before=store.page("xls","officer",ROOM,token,0);assertFalse(before.clean());
        store.edit("xls","officer",ROOM,token,before.version(),2,"capacity","42");
        var after=store.page("xls","officer",ROOM,token,0);assertTrue(after.clean());assertEquals("42",value(after,2,"capacity"));
        assertEquals("BIN",value(after,2,"building"));assertEquals("2",value(after,2,"floor"));
        assertEquals(1,store.apply("xls","officer",ROOM,token,after.version()).importedRows());
        assertEquals(42,saved.get().get(0).getCapacity());assertEquals("RXLS",saved.get().get(0).getRoomCode());
    }

    private static String value(WorkbookDraftStore.Page page,int row,String field) {
        return page.rows().stream().filter(r->r.row()==row).findFirst().orElseThrow().cells().stream()
                .filter(c->c.field().equals(field)).findFirst().orElseThrow().value();
    }

    /** Generates genuine inlineStr OOXML, equivalent to the browser upload fixture rather than POI shared strings. */
    private static MockMultipartFile inlineWorkbook(String filename,List<List<String>> rows)throws Exception {
        StringBuilder sheet=new StringBuilder("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for(int r=0;r<rows.size();r++) {
            sheet.append("<row r=\"").append(r+1).append("\">");
            for(int c=0;c<rows.get(r).size();c++) {
                assertTrue(c<26);
                sheet.append("<c r=\"").append((char)('A'+c)).append(r+1).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(xmlText(rows.get(r).get(c))).append("</t></is></c>");
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        Map<String,String> files=Map.of(
                "[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>",
                "_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
                "xl/workbook.xml","<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"QA\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml",sheet.toString());
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(out)) {
            for(var entry:files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"+entry.getValue()).getBytes(StandardCharsets.UTF_8));zip.closeEntry();
            }
        }
        return new MockMultipartFile("file",filename,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",out.toByteArray());
    }
    private static String xmlText(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    private static void assertInlineCell(MockMultipartFile file,String coordinate,String expected)throws Exception {
        try(ZipInputStream zip=new ZipInputStream(file.getInputStream())) {
            ZipEntry entry;boolean found=false;
            while((entry=zip.getNextEntry())!=null)if(entry.getName().equals("xl/worksheets/sheet1.xml")) {
                String xml=new String(zip.readAllBytes(),StandardCharsets.UTF_8);
                assertTrue(xml.contains("r=\""+coordinate+"\" t=\"inlineStr\"><is><t xml:space=\"preserve\">"+xmlText(expected)+"</t></is>"));found=true;break;
            }
            assertTrue(found,"genuine inline-string sheet expected");
        }
        try(Workbook book=WorkbookFactory.create(file.getInputStream())) {
            var ref=new org.apache.poi.ss.util.CellReference(coordinate);Cell cell=book.getSheetAt(0).getRow(ref.getRow()).getCell(ref.getCol());
            assertEquals(CellType.STRING,cell.getCellType());assertEquals(expected,cell.getStringCellValue());
        }
    }

    @Test void roomPreviewEditAndApplyUsesCorrectedBytesWithoutPreviewWrites() throws Exception {
        var gate=mock(ScheduleTimeBlockService.class);ReflectionTestUtils.setField(rooms,"schedulingPolicyGate",gate);
        var saved=new AtomicReference<List<Room>>();
        when(roomRepo.saveAll(anyList())).thenAnswer(inv->{List<Room> rows=inv.getArgument(0);saved.set(rows);return rows;});
        var token=store.start("session","officer",ROOM,roomFile(0)).getToken();
        var page=store.page("session","officer",ROOM,token,0);
        assertEquals(1,page.failedRows());assertFalse(page.clean());
        assertTrue(page.rows().get(0).cells().stream().anyMatch(c->c.field().equals("capacity")&&c.invalid()));
        verify(roomRepo,never()).saveAll(anyList());verifyNoInteractions(gate);
        assertThrows(BusinessException.class,()->store.apply("session","officer",ROOM,token,page.version()));
        assertThrows(BusinessException.class,()->store.edit("session","officer",ROOM,token,page.version(),2,"roomCode","UNTRUSTED"));
        store.edit("session","officer",ROOM,token,page.version(),2,"capacity","50");
        var clean=store.page("session","officer",ROOM,token,0);
        assertTrue(clean.clean());assertEquals(page.version()+1,clean.version());
        verify(roomRepo,never()).saveAll(anyList());verifyNoInteractions(gate);
        assertThrows(BusinessException.class,()->store.apply("session","officer",ROOM,token,page.version()));
        assertTrue(store.apply("session","officer",ROOM,token,clean.version()).applied());
        assertEquals("R01",saved.get().get(0).getRoomCode());assertEquals(50,saved.get().get(0).getCapacity());
        verify(gate).lockForMutation();verify(roomRepo).saveAll(anyList());
        assertThrows(BusinessException.class,()->store.apply("session","officer",ROOM,token,clean.version()));
    }

    @Test void subjectPreviewPreservesTextBigintAndRevalidatesAllRemainingErrors() throws Exception {
        when(subjectRepo.findAll()).thenReturn(List.of());
        var saved=new AtomicReference<List<Subject>>();
        when(subjectRepo.saveAll(anyList())).thenAnswer(inv->{List<Subject> rows=inv.getArgument(0);saved.set(rows);return rows;});
        var token=store.start("s","officer",SUBJECT,subjectFile()).getToken();
        var page=store.page("s","officer",SUBJECT,token,0);assertEquals(2,page.issueCount());
        store.edit("s","officer",SUBJECT,token,page.version(),2,"defaultDuration","90");
        page=store.page("s","officer",SUBJECT,token,0);assertFalse(page.clean());assertEquals(1,page.issueCount());
        store.edit("s","officer",SUBJECT,token,page.version(),2,"responsibleDepartmentId","9007199254740993");
        page=store.page("s","officer",SUBJECT,token,0);assertTrue(page.clean());
        verify(subjectRepo,never()).saveAll(anyList());
        var result=store.apply("s","officer",SUBJECT,token,page.version());assertTrue(result.applied());
        assertEquals(1,result.importedRows());assertEquals(9_007_199_254_740_993L,saved.get().get(0).getResponsibleDepartmentId());
        assertEquals("LAB",saved.get().get(0).getSpecialRoomRequirement());assertEquals(90,saved.get().get(0).getDefaultDuration());
    }

    @Test void databaseDriftKeepsDraftForRepairWithoutPartialSave() throws Exception {
        var token=store.start("s","officer",ROOM,roomFile(30)).getToken();
        assertTrue(store.page("s","officer",ROOM,token,0).clean());
        when(roomRepo.existsByRoomCode("R01")).thenReturn(true);
        assertFalse(store.apply("s","officer",ROOM,token,1).applied());
        var page=store.page("s","officer",ROOM,token,0);assertEquals(2,page.version());assertFalse(page.clean());
        verify(roomRepo,never()).saveAll(anyList());
        store.edit("s","officer",ROOM,token,2,2,"roomCode","R02");
        assertTrue(store.page("s","officer",ROOM,token,0).clean());
    }

    @Test void ownerModuleSessionAndExpiryAreEnforcedAndLogoutDiscardsDraft() throws Exception {
        var session=new MockHttpSession();String id=session.getId();
        var ticket=store.start(id,"owner",ROOM,roomFile(30));session.setAttribute(WorkbookDraftStore.SESSION_TICKET,ticket);
        String token=ticket.getToken();
        assertThrows(BusinessException.class,()->store.page("other","owner",ROOM,token,0));
        assertThrows(BusinessException.class,()->store.page(id,"other",ROOM,token,0));
        assertThrows(BusinessException.class,()->store.page(id,"owner",SUBJECT,token,0));
        session.invalidate();assertThrows(BusinessException.class,()->store.page(id,"owner",ROOM,token,0));
        var next=store.start("s","owner",ROOM,roomFile(30)).getToken();clock.instant=clock.instant.plus(Duration.ofMinutes(16));
        assertThrows(BusinessException.class,()->store.apply("s","owner",ROOM,next,1));verify(roomRepo,never()).saveAll(anyList());
    }

    @Test void concurrentDuplicateApplyConsumesDraftOnlyOnce() throws Exception {
        var token=store.start("s","owner",ROOM,roomFile(30)).getToken();
        CountDownLatch start=new CountDownLatch(1);ExecutorService executor=Executors.newFixedThreadPool(2);
        Callable<Boolean> call=()->{start.await();try{return store.apply("s","owner",ROOM,token,1).applied();}
            catch(BusinessException e){assertEquals(404,e.getCode());return false;}};
        try {var a=executor.submit(call);var b=executor.submit(call);start.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));verify(roomRepo).saveAll(anyList());
        } finally {executor.shutdownNow();}
    }

    @Test void invalidOrOutOfBoundsWorkbookNeverReachesDatabaseParser() throws Exception {
        var fake=new MockMultipartFile("file","fake.xlsx","application/octet-stream",new byte[]{1,2,3,4});
        assertThrows(BusinessException.class,()->store.start("s","owner",ROOM,fake));
        try(Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            book.createSheet().createRow(WorkbookDraftStore.MAX_ROWS+1).createCell(0).setCellValue("too far");book.write(out);
            var large=new MockMultipartFile("file","rows.xlsx","application/octet-stream",out.toByteArray());
            assertThrows(BusinessException.class,()->store.start("s","owner",ROOM,large));
        }
        verifyNoInteractions(roomRepo);
    }

    @Test void duplicateZipLocalEntryNamesAreRejectedBeforeWorkbookParsing() throws Exception {
        for(String second:List.of("xl/workbook.xml","XL/WORKBOOK.XML")) {
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(var zip=new org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream(out)) {
                // This writer permits repeated entry names; JDK ZipOutputStream rejects exact duplicates.
                for(String name:List.of("xl/workbook.xml",second)) {
                    zip.putArchiveEntry(new org.apache.commons.compress.archivers.zip.ZipArchiveEntry(name));
                    zip.closeArchiveEntry();
                }
            }
            var duplicate=new MockMultipartFile("file","duplicate.xlsx","application/octet-stream",out.toByteArray());
            var error=assertThrows(BusinessException.class,()->store.start("s","owner",ROOM,duplicate));
            assertEquals("T\u1ec7p Excel c\u00f3 th\u00e0nh ph\u1ea7n n\u00e9n tr\u00f9ng t\u00ean.",error.getMessage());
        }
        verifyNoInteractions(roomRepo,subjectRepo,students,lecturers,busyTimes);
    }

    @Test void previewServicesAreReadOnlyWithoutMutationTransaction() throws Exception {
        assertTrue(RoomService.class.getMethod("previewRoomsExcel",org.springframework.web.multipart.MultipartFile.class)
                .getAnnotation(Transactional.class).readOnly());
        assertTrue(SubjectServiceImpl.class.getMethod("previewSubjectsExcel",org.springframework.web.multipart.MultipartFile.class)
                .getAnnotation(Transactional.class).readOnly());
    }

    @Test void lecturerAndBusyTimeDispatchUsesOwnPreviewAndApplyOnly() throws Exception {
        when(lecturers.previewLecturersExcel(any())).thenReturn(cleanReport());
        when(busyTimes.previewBusyTimesExcel(any())).thenReturn(cleanReport());
        when(lecturers.importLecturersFromExcel(any())).thenReturn(importedOne());
        when(busyTimes.importBusyTimesFromExcel(any())).thenReturn(importedOne());
        var lecture=WorkbookDraftStore.Module.LECTURERS;var busy=WorkbookDraftStore.Module.BUSY_TIMES;
        var lecturerToken=store.start("s","owner",lecture,roomFile(30)).getToken();
        assertTrue(store.page("s","owner",lecture,lecturerToken,0).clean());
        verify(lecturers,never()).importLecturersFromExcel(any());verifyNoInteractions(busyTimes);
        assertTrue(store.apply("s","owner",lecture,lecturerToken,1).applied());
        var busyToken=store.start("s","owner",busy,roomFile(30)).getToken();
        verify(busyTimes,never()).importBusyTimesFromExcel(any());
        assertTrue(store.apply("s","owner",busy,busyToken,1).applied());
        verify(lecturers).importLecturersFromExcel(any());verify(busyTimes).importBusyTimesFromExcel(any());
        verifyNoInteractions(roomRepo,subjectRepo,students);
    }

    @Test void fullStudentDraftRequiresAndPreservesSemesterAcrossPreviewEditAndApply() throws Exception {
        var full=WorkbookDraftStore.Module.STUDENTS_FULL;
        assertThrows(BusinessException.class,()->store.start("s","owner",full,roomFile(0)));
        when(students.previewFullStudentExcel(any(),eq("2026-1"))).thenReturn(invalidReport(),cleanReport());
        when(students.importStudentsFromExcel(any(),eq("2026-1"))).thenReturn(StudentImportResultResponse.builder().importedRows(1).build());
        var token=store.start("s","owner",full,roomFile(0)," 2026-1 ").getToken();
        assertEquals("2026-1",store.page("s","owner",full,token,0).semesterId());
        store.edit("s","owner",full,token,1,2,"capacity","40");
        assertEquals("2026-1",store.page("s","owner",full,token,0).semesterId());
        assertTrue(store.apply("s","owner",full,token,2).applied());
        verify(students,times(2)).previewFullStudentExcel(any(),eq("2026-1"));
        verify(students).importStudentsFromExcel(any(),eq("2026-1"));
        verify(students,never()).importQuickStudentExcel(any(),any(),any());
    }

    @Test void quickStudentEditAndApplyBothUseInitiallyBoundScheduleAndSemester() throws Exception {
        var quick=WorkbookDraftStore.Module.STUDENTS_QUICK;
        when(students.previewQuickStudentExcel(any())).thenReturn(new StudentScopedPreview(invalidReport(),42L,"2026-2"));
        when(students.previewQuickStudentExcel(any(),eq(42L),eq("2026-2"))).thenReturn(cleanReport());
        when(students.importQuickStudentExcel(any(),eq(42L),eq("2026-2"))).thenReturn(1);
        var token=store.start("s","owner",quick,roomFile(0)).getToken();
        var first=store.page("s","owner",quick,token,0);assertEquals(42L,first.scheduleId());assertEquals("2026-2",first.semesterId());
        store.edit("s","owner",quick,token,1,2,"capacity","40");
        assertTrue(store.apply("s","owner",quick,token,2).applied());
        verify(students).previewQuickStudentExcel(any());verify(students).previewQuickStudentExcel(any(),eq(42L),eq("2026-2"));
        verify(students).importQuickStudentExcel(any(),eq(42L),eq("2026-2"));
    }

    @Test void quickStudentScopeDriftInvalidatesDraftInsteadOfRebindingToCurrentSchedule() throws Exception {
        var quick=WorkbookDraftStore.Module.STUDENTS_QUICK;
        when(students.previewQuickStudentExcel(any())).thenReturn(new StudentScopedPreview(cleanReport(),42L,"2026-2"));
        when(students.importQuickStudentExcel(any(),eq(42L),eq("2026-2"))).thenThrow(new BusinessException(409,"scope changed"));
        when(students.previewQuickStudentExcel(any(),eq(42L),eq("2026-2"))).thenThrow(new BusinessException(409,"scope changed"));
        var token=store.start("s","owner",quick,roomFile(30)).getToken();
        assertEquals(409,assertThrows(BusinessException.class,()->store.apply("s","owner",quick,token,1)).getCode());
        var page=store.page("s","owner",quick,token,0);assertTrue(page.scopeInvalid());assertFalse(page.clean());assertEquals(42L,page.scheduleId());
        assertThrows(BusinessException.class,()->store.apply("s","owner",quick,token,page.version()));
        verify(students).previewQuickStudentExcel(any());verify(students).importQuickStudentExcel(any(),eq(42L),eq("2026-2"));
    }

    @Test void studentBoundsAccommodateOriginalSeventyFiveThousandRowScale() throws Exception {
        var full=WorkbookDraftStore.Module.STUDENTS_FULL;
        when(students.previewFullStudentExcel(any(),eq("2026-1"))).thenReturn(cleanReport());
        try(Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            Sheet sheet=book.createSheet();row(sheet,0,List.of("MSSV"));sheet.createRow(75_000).createCell(0).setCellValue("S75000");book.write(out);
            var file=new MockMultipartFile("file","students.xlsx","application/octet-stream",out.toByteArray());
            assertNotNull(store.start("s","owner",full,file,"2026-1"));
        }
        verify(students).previewFullStudentExcel(any(),eq("2026-1"));
    }

    private static WorkbookValidation cleanReport(){return new WorkbookValidation(1,Map.of("capacity",1),List.of());}
    private static WorkbookValidation invalidReport(){return new WorkbookValidation(1,Map.of("capacity",1),
            List.of(new WorkbookValidation.Issue(2,null,"capacity","0","invalid")));}
    private static ExcelImportResultDTO importedOne(){return ExcelImportResultDTO.builder().importedRows(1).failedRows(0).build();}

    private static MockMultipartFile roomFile(int capacity)throws Exception {
        try(Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            Sheet sheet=book.createSheet();row(sheet,0,List.of("Mã phòng","Sức chứa","Loại phòng","Tòa nhà","Tầng"));
            row(sheet,1,List.of("R01",Integer.toString(capacity),"STANDARD","A","1"));book.write(out);
            return new MockMultipartFile("file","rooms.xlsx","application/octet-stream",out.toByteArray());
        }
    }
    private static MockMultipartFile subjectFile()throws Exception {
        try(Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            Sheet sheet=book.createSheet();row(sheet,0,SubjectServiceImpl.EXTENDED_HEADERS);
            row(sheet,1,List.of("M1","Demo","CNTT","ORAL","LAB","75","20","Không","invalid"));book.write(out);
            return new MockMultipartFile("file","subjects.xlsx","application/octet-stream",out.toByteArray());
        }
    }
    private static void row(Sheet sheet,int index,List<String> values){Row row=sheet.createRow(index);for(int i=0;i<values.size();i++)row.createCell(i).setCellValue(values.get(i));}
    private static final class MutableClock extends Clock {
        Instant instant=Instant.parse("2026-12-28T00:00:00Z");
        @Override public Instant instant(){return instant;}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
    }
}
