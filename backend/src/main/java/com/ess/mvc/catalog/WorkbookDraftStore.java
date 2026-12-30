package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.service.RoomService;
import com.ess.modules.student.service.SubjectService;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.lecturer.service.LecturerExcelImportService;
import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Bounded, in-memory staged imports. No preview write or durable draft, no client-supplied workbook on apply. */
@Service
public class WorkbookDraftStore {
    static final String SESSION_TICKET = WorkbookDraftStore.class.getName()+".ticket";
    static final int MAX_BYTES=15*1024*1024, MAX_TOTAL_BYTES=32*1024*1024, MAX_ENTRIES=512;
    static final int MAX_EXPANDED=60*1024*1024, MAX_ENTRY_EXPANDED=30*1024*1024;
    static final int MAX_ROWS=25_000, MAX_COLS=32, MAX_CELLS=300_000, MAX_CELL_LENGTH=4096, MAX_SHEETS=10, PAGE_SIZE=50;
    static final int STUDENT_MAX_ROWS=100_000, STUDENT_MAX_CELLS=1_200_000;
    static final int STUDENT_MAX_EXPANDED=120*1024*1024, STUDENT_MAX_ENTRY_EXPANDED=100*1024*1024;
    static final int MAX_DRAFTS=8;
    private static final Duration TTL=Duration.ofMinutes(15);
    private final RoomService rooms;
    private final SubjectService subjects;
    private final StudentService students;
    private final LecturerExcelImportService lecturers;
    private final BusyTimeExcelImportService busyTimes;
    private final Clock clock;
    private final Map<String,Draft> drafts=new HashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public WorkbookDraftStore(RoomService rooms,SubjectService subjects,StudentService students,
                              LecturerExcelImportService lecturers,BusyTimeExcelImportService busyTimes) {
        this(rooms,subjects,students,lecturers,busyTimes,Clock.systemUTC());
    }
    WorkbookDraftStore(RoomService rooms,SubjectService subjects,StudentService students,LecturerExcelImportService lecturers,
                       BusyTimeExcelImportService busyTimes,Clock clock) {
        this.rooms=Objects.requireNonNull(rooms);this.subjects=Objects.requireNonNull(subjects);
        this.students=Objects.requireNonNull(students);this.lecturers=Objects.requireNonNull(lecturers);
        this.busyTimes=Objects.requireNonNull(busyTimes);this.clock=Objects.requireNonNull(clock);
    }

    public enum Module {
        ROOMS("rooms","Xem trước phòng thi","/mvc/catalog/rooms"),
        SUBJECTS("subjects","Xem trước môn học","/mvc/catalog/subjects"),
        LECTURERS("lecturers","Xem trước giảng viên","/mvc/catalog/lecturers"),
        BUSY_TIMES("busy-times","Xem trước lịch bận","/mvc/catalog/lecturers"),
        STUDENTS_FULL("students-full","Xem trước đăng ký học phần","/mvc/students/import"),
        STUDENTS_QUICK("students-quick","Xem trước danh sách sinh viên","/mvc/students/import");
        private final String path,title,catalogPath;
        Module(String path,String title,String catalogPath){this.path=path;this.title=title;this.catalogPath=catalogPath;}
        public String getPath(){return path;}
        public String getTitle(){return title;}
        public String getCatalogPath(){return catalogPath;}
        boolean student(){return this==STUDENTS_FULL||this==STUDENTS_QUICK;}
        int maxRows(){return student()?STUDENT_MAX_ROWS:MAX_ROWS;}
        public static Module parse(String path) {
            for (var module:values()) if(module.path.equals(path))return module;
            throw new BusinessException(404,"Danh mục nhập Excel không hợp lệ.");
        }
    }
    public record Column(String field,int index,String title) {}
    public record CellView(String field,String value,List<String> reasons) { public boolean invalid(){return !reasons.isEmpty();} }
    public record RowView(int row,List<CellView> cells,List<String> rowReasons) {}
    public record Page(String token,long version,Module module,int totalRows,int failedRows,int issueCount,boolean clean,
                       int page,int totalPages,List<Column> columns,List<RowView> rows,String semesterId,Long scheduleId,
                       boolean scopeInvalid,List<String> globalReasons) {}
    public record ApplyResult(boolean applied,int importedRows,String message) {}

    public final class Ticket implements HttpSessionBindingListener {
        private final String token;
        private Ticket(String token){this.token=token;}
        public String getToken(){return token;}
        @Override public void valueUnbound(HttpSessionBindingEvent event){release(token);}
    }
    private static final class Draft {
        final String token,sessionId,username,filename;
        final Module module;
        final String semesterId;
        final Long scheduleId;
        final Instant expires;
        byte[] bytes;
        WorkbookValidation validation;
        long version=1;
        boolean scopeInvalid;
        Draft(String token,String sessionId,String username,String filename,Module module,Instant expires,
                byte[] bytes,WorkbookValidation validation,String semesterId,Long scheduleId){
            this.token=token;this.sessionId=sessionId;this.username=username;this.filename=filename;
            this.module=module;this.expires=expires;this.bytes=bytes;this.validation=validation;
            this.semesterId=semesterId;this.scheduleId=scheduleId;
        }
    }
    private record PreviewState(WorkbookValidation validation,String semesterId,Long scheduleId) {}

    public synchronized Ticket start(String sessionId,String username,Module module,MultipartFile file) {
        return start(sessionId,username,module,file,null);
    }

    public synchronized Ticket start(String sessionId,String username,Module module,MultipartFile file,String semesterId) {
        expire();
        if(module==Module.STUDENTS_FULL) {
            if(semesterId==null||semesterId.isBlank()||semesterId.length()>100)throw bad("Hãy chọn mã học kỳ để nhập dữ liệu.");
            semesterId=semesterId.trim();
        } else if(semesterId!=null&&!semesterId.isBlank()) throw bad("Học kỳ chỉ áp dụng cho nhập đăng ký học phần.");
        if(file==null||file.isEmpty()||file.getSize()>MAX_BYTES) throw bad("Tệp Excel phải có dữ liệu và không quá 15 MB.");
        String name=Objects.toString(file.getOriginalFilename(),"").toLowerCase(Locale.ROOT);
        String filename=name.endsWith(".xlsx")?"draft.xlsx":name.endsWith(".xls")?"draft.xls":null;
        if(filename==null) throw bad("Chỉ chấp nhận tệp Excel .xlsx hoặc .xls.");
        byte[] bytes;
        try { bytes=file.getBytes().clone(); } catch(IOException e){throw bad("Không thể đọc tệp Excel.");}
        List<String> previous=drafts.values().stream().filter(d->d.sessionId.equals(sessionId)).map(d->d.token).toList();
        int used=totalBytes()-previous.stream().mapToInt(token->drafts.get(token).bytes.length).sum();
        if(drafts.size()-previous.size()>=MAX_DRAFTS||bytes.length>MAX_BYTES||used+bytes.length>MAX_TOTAL_BYTES)
            throw bad("Bộ nhớ xem trước đang đầy; hãy hoàn tất bản nháp khác hoặc thử lại sau.");
        validateBounds(bytes,filename,module);
        PreviewState state=initialPreview(module,filename,bytes,semesterId);
        WorkbookValidation validation=state.validation();
        if(validation.totalRows()==0)throw bad("Tệp Excel không chứa dòng dữ liệu nào.");
        String token=UUID.randomUUID().toString();
        previous.forEach(drafts::remove);
        drafts.put(token,new Draft(token,sessionId,username,filename,module,clock.instant().plus(TTL),bytes,validation,
                state.semesterId(),state.scheduleId()));
        return new Ticket(token);
    }

    public synchronized Page page(String sessionId,String username,Module module,String token,int requestedPage) {
        Draft draft=require(sessionId,username,module,token);
        try(Workbook book=open(draft.bytes)) {
            Sheet sheet=book.getSheetAt(0);
            var formatter=new DataFormatter();
            var evaluator=module==Module.ROOMS?book.getCreationHelper().createFormulaEvaluator():null;
            var studentFormatter=module.student()?new StudentImportHelper():null;
            List<Column> columns=draft.validation.columns().entrySet().stream().sorted(Map.Entry.comparingByValue())
                    .map(entry->new Column(entry.getKey(),entry.getValue(),columnTitle(sheet,entry.getKey(),entry.getValue(),formatter,evaluator,studentFormatter)))
                    .toList();
            int pages=Math.max(1,(sheet.getLastRowNum()+PAGE_SIZE-1)/PAGE_SIZE);
            int page=Math.max(0,Math.min(requestedPage,pages-1));
            Map<Integer,Map<String,List<String>>> issues=new HashMap<>();
            for(var issue:draft.validation.issues()) if(issue.row()>=page*PAGE_SIZE+2&&issue.row()<=page*PAGE_SIZE+PAGE_SIZE+1)
                issues.computeIfAbsent(issue.row(),k->new HashMap<>()).computeIfAbsent(issue.field(),k->new ArrayList<>())
                        .add(Objects.toString(issue.reason(),"Dữ liệu không hợp lệ"));
            List<RowView> rows=new ArrayList<>();
            for(int index=page*PAGE_SIZE+1;index<=Math.min(sheet.getLastRowNum(),(page+1)*PAGE_SIZE);index++) {
                Row row=sheet.getRow(index);
                int number=index+1;
                Map<String,List<String>> rowIssues=issues.getOrDefault(number,Map.of());
                List<CellView> cells=columns.stream().map(column->new CellView(column.field(),
                        cellText(row,column.index(),formatter,evaluator,studentFormatter),List.copyOf(rowIssues.getOrDefault(column.field(),List.of())))).toList();
                List<String> rowReasons=rowIssues.entrySet().stream().filter(e->e.getKey()==null||!draft.validation.columns().containsKey(e.getKey()))
                        .flatMap(e->e.getValue().stream()).toList();
                if(row!=null||!rowIssues.isEmpty())rows.add(new RowView(number,cells,rowReasons));
            }
            List<String> globalReasons=draft.validation.issues().stream().filter(i->i.row()<2||i.row()>sheet.getLastRowNum()+1)
                    .map(i->Objects.toString(i.reason(),"Dữ liệu không hợp lệ")).toList();
            return new Page(token,draft.version,module,draft.validation.totalRows(),draft.validation.failedRows(),
                    draft.validation.issues().size(),draft.validation.clean()&&!draft.scopeInvalid,page,pages,columns,List.copyOf(rows),
                    draft.semesterId,draft.scheduleId,draft.scopeInvalid,globalReasons);
        } catch(IOException|RuntimeException e){if(e instanceof BusinessException b)throw b;throw bad("Không thể hiển thị bản nháp Excel.");}
    }

    public synchronized void edit(String sessionId,String username,Module module,String token,long version,int row,String field,String value) {
        Draft draft=require(sessionId,username,module,token); checkVersion(draft,version);
        Integer col=draft.validation.columns().get(field);
        if(draft.scopeInvalid)throw new BusinessException(409,"Phạm vi nhập đã thay đổi; vui lòng tạo bản nháp mới.");
        if(value==null||value.length()>MAX_CELL_LENGTH||row<2||row>module.maxRows()+1||col==null
                ||draft.validation.issues().stream().noneMatch(i->i.row()==row&&i.field().equals(field)))
            throw bad("Chỉ sửa ô lỗi thuộc bản nháp đang xem.");
        byte[] edited;
        try (Workbook book=open(draft.bytes); BoundedOutput out=new BoundedOutput(MAX_BYTES)) {
            Row target=book.getSheetAt(0).getRow(row-1);
            if(target==null)throw bad("Dòng Excel không tồn tại.");
            Cell cell=target.getCell(col,Row.MissingCellPolicy.CREATE_NULL_AS_BLANK);
            if(cell.getCellType()==CellType.FORMULA)cell.setCellFormula(null);
            // POI 5.3 writes <v> for INLINE_STR but reads the old <is> first.
            // Blank only the edited inline cell (retains its reference and style)
            // before setting the exact user-entered string; other cells are untouched.
            if (cell instanceof org.apache.poi.xssf.usermodel.XSSFCell x
                    && x.getCTCell().getT() == org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType.INLINE_STR)
                cell.setBlank();
            cell.setCellValue(value); // preserve exact user-entered decimal identifiers as text
            book.write(out); edited=out.bytes();
        } catch(IOException|RuntimeException e){if(e instanceof BusinessException b)throw b;throw bad("Không thể sửa ô Excel hoặc bản nháp vượt giới hạn.");}
        if(totalBytes()-draft.bytes.length+edited.length>MAX_TOTAL_BYTES)throw bad("Bộ nhớ xem trước đang đầy.");
        validateBounds(edited,draft.filename,module);
        WorkbookValidation validation=previewAgain(draft,edited);
        draft.bytes=edited;draft.validation=validation;draft.version++;
    }

    public synchronized ApplyResult apply(String sessionId,String username,Module module,String token,long version) {
        Draft draft=require(sessionId,username,module,token);checkVersion(draft,version);
        if(draft.scopeInvalid)throw new BusinessException(409,"Phạm vi nhập đã thay đổi; vui lòng tạo bản nháp mới.");
        if(!draft.validation.clean())throw bad("Chỉ lưu khi toàn bộ dữ liệu hợp lệ.");
        try {
            MultipartFile edited=new BytesFile(draft.filename,draft.bytes);
            ImportOutcome result=importEdited(draft,edited);
            if(result.failed()) {
                refreshValidation(draft);
                return new ApplyResult(false,0,"Dữ liệu đã thay đổi hoặc còn lỗi. Kiểm tra lại bản nháp.");
            }
            drafts.remove(token); // service transaction has returned successfully
            return new ApplyResult(true,result.imported(),"Đã nhập "+result.imported()+" dòng từ Excel.");
        } catch(BusinessException e) {
            refreshValidation(draft);
            return new ApplyResult(false,0,"Không thể nhập dữ liệu. Kiểm tra lại bản nháp và dữ liệu hiện tại.");
        }
    }

    public synchronized void discard(String sessionId,String username,Module module,String token,long version) {
        checkVersion(require(sessionId,username,module,token),version);drafts.remove(token);
    }
    private void refreshValidation(Draft draft) {
        try { draft.validation=previewAgain(draft,draft.bytes); }
        catch(BusinessException error) {
            if(draft.module==Module.STUDENTS_QUICK&&error.getCode()==409)draft.scopeInvalid=true;
            throw error;
        }
        finally { draft.version++; }
    }
    private synchronized void release(String token){drafts.remove(token);}
    private int totalBytes(){return drafts.values().stream().mapToInt(d->d.bytes.length).sum();}
    private void expire(){Instant now=clock.instant();drafts.values().removeIf(d->!d.expires.isAfter(now));}
    private Draft require(String sessionId,String username,Module module,String token){
        expire();Draft draft=drafts.get(token);
        if(draft==null||!draft.sessionId.equals(sessionId)||!draft.username.equals(username)||draft.module!=module)
            throw new BusinessException(404,"Bản nháp không tồn tại hoặc đã hết hạn.");
        return draft;
    }
    private void checkVersion(Draft draft,long version){if(draft.version!=version)throw new BusinessException(409,"Bản nháp đã thay đổi; hãy tải lại trang.");}
    private PreviewState initialPreview(Module module,String filename,byte[] bytes,String semesterId) {
        try {
            var file=new BytesFile(filename,bytes);
            if(module==Module.STUDENTS_QUICK) {
                var result=students.previewQuickStudentExcel(file);
                return new PreviewState(result.validation(),result.semesterId(),result.scheduleId());
            }
            return new PreviewState(previewFor(module,file,semesterId,null),semesterId,null);
        } catch(BusinessException error){throw error;} catch(RuntimeException error){throw bad("Tệp Excel không hợp lệ hoặc không thể đọc.");}
    }

    private WorkbookValidation previewAgain(Draft draft,byte[] bytes) {
        try {return previewFor(draft.module,new BytesFile(draft.filename,bytes),draft.semesterId,draft.scheduleId);}
        catch(BusinessException error){
            if(draft.module==Module.STUDENTS_QUICK&&error.getCode()==409)draft.scopeInvalid=true;
            throw error;
        } catch(RuntimeException error){throw bad("Tệp Excel không hợp lệ hoặc không thể đọc.");}
    }

    private WorkbookValidation previewFor(Module module,MultipartFile file,String semesterId,Long scheduleId) {
        return switch(module){
            case ROOMS -> rooms.previewRoomsExcel(file);
            case SUBJECTS -> subjects.previewSubjectsExcel(file);
            case LECTURERS -> lecturers.previewLecturersExcel(file);
            case BUSY_TIMES -> busyTimes.previewBusyTimesExcel(file);
            case STUDENTS_FULL -> students.previewFullStudentExcel(file,semesterId);
            case STUDENTS_QUICK -> students.previewQuickStudentExcel(file,scheduleId,semesterId);
        };
    }

    private record ImportOutcome(boolean failed,int imported) {}
    private ImportOutcome importEdited(Draft draft,MultipartFile file) {
        return switch(draft.module){
            case ROOMS -> new ImportOutcome(false,rooms.importRoomsExcel(file));
            case SUBJECTS -> {
                var result=subjects.importCampusSubjectsFromExcel(file);yield new ImportOutcome(result.getFailedRows()>0,result.getImportedRows());
            }
            case LECTURERS -> {
                var result=lecturers.importLecturersFromExcel(file);yield new ImportOutcome(result.getFailedRows()>0,result.getImportedRows());
            }
            case BUSY_TIMES -> {
                var result=busyTimes.importBusyTimesFromExcel(file);yield new ImportOutcome(result.getFailedRows()>0,result.getImportedRows());
            }
            case STUDENTS_FULL -> {
                var result=students.importStudentsFromExcel(file,draft.semesterId);yield new ImportOutcome(result.getFailedRows()>0,result.getImportedRows());
            }
            case STUDENTS_QUICK -> new ImportOutcome(false,students.importQuickStudentExcel(file,draft.scheduleId,draft.semesterId));
        };
    }

    private static String columnTitle(Sheet sheet,String field,int col,DataFormatter fmt,FormulaEvaluator evaluator,StudentImportHelper studentFormatter) {
        String value=cellText(sheet.getRow(0),col,fmt,evaluator,studentFormatter);return value.isBlank()?field:value;
    }
    private static String cellText(Row row,int col,DataFormatter fmt,FormulaEvaluator evaluator,StudentImportHelper studentFormatter) {
        if(row==null)return "";Cell cell=row.getCell(col,Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        return cell==null?"":studentFormatter!=null?studentFormatter.getCellValue(cell):fmt.formatCellValue(cell,evaluator).trim();
    }
    private static Workbook open(byte[] bytes)throws IOException{return WorkbookFactory.create(new ByteArrayInputStream(bytes));}

    private static void validateBounds(byte[] bytes,String filename,Module module) {
        if(bytes.length<4||bytes.length>MAX_BYTES)throw bad("Kích thước tệp Excel không hợp lệ.");
        boolean zip=bytes[0]=='P'&&bytes[1]=='K';
        boolean ole=Byte.toUnsignedInt(bytes[0])==0xd0&&Byte.toUnsignedInt(bytes[1])==0xcf;
        if(filename.endsWith(".xlsx")?!zip:!ole)throw bad("Nội dung không khớp định dạng tệp Excel.");
        if(zip) {
            try(var in=new ZipInputStream(new ByteArrayInputStream(bytes))) {
                int entries=0,total=0;byte[] block=new byte[8192];java.util.zip.ZipEntry entry;
                Set<String> names=new HashSet<>();
                while((entry=in.getNextEntry())!=null){
                    if(++entries>MAX_ENTRIES)throw bad("Tệp Excel vượt giới hạn thành phần nén.");
                    if(!names.add(entry.getName().toLowerCase(Locale.ROOT)))
                        throw bad("T\u1ec7p Excel c\u00f3 th\u00e0nh ph\u1ea7n n\u00e9n tr\u00f9ng t\u00ean.");
                    int size=0,n;while((n=in.read(block))!=-1){
                        size+=n;total+=n;if(size>(module.student()?STUDENT_MAX_ENTRY_EXPANDED:MAX_ENTRY_EXPANDED)
                                ||total>(module.student()?STUDENT_MAX_EXPANDED:MAX_EXPANDED))throw bad("Tệp Excel nén vượt giới hạn giải nén.");
                    }
                }
            } catch(IOException e){throw bad("Tệp Excel nén không hợp lệ.");}
        }
        try(Workbook book=open(bytes)) {
            if(book.getNumberOfSheets()<1||book.getNumberOfSheets()>MAX_SHEETS)throw bad("Tệp Excel vượt giới hạn số trang tính.");
            int cells=0;
            for(Sheet sheet:book){
                if(sheet.getLastRowNum()>module.maxRows())throw bad("Tệp Excel vượt giới hạn "+module.maxRows()+" dòng mỗi trang tính.");
                for(Row row:sheet){
                    if(row.getLastCellNum()>MAX_COLS)throw bad("Tệp Excel vượt giới hạn 32 cột.");
                    for(Cell cell:row){
                        if(++cells>(module.student()?STUDENT_MAX_CELLS:MAX_CELLS))throw bad("Tệp Excel vượt giới hạn số ô.");
                        String value=switch(cell.getCellType()){
                            case STRING -> cell.getStringCellValue();case FORMULA -> cell.getCellFormula();default -> "";
                        };
                        if(value.length()>MAX_CELL_LENGTH)throw bad("Một ô Excel vượt giới hạn độ dài.");
                    }
                }
            }
        } catch(IOException|RuntimeException e){if(e instanceof BusinessException b)throw b;throw bad("Tệp Excel không hợp lệ hoặc vượt giới hạn.");}
    }
    private static BusinessException bad(String message){return new BusinessException(message);}
    private record BytesFile(String filename,byte[] bytes) implements MultipartFile {
        @Override public String getName(){return "file";} @Override public String getOriginalFilename(){return filename;}
        @Override public String getContentType(){return "application/octet-stream";} @Override public boolean isEmpty(){return bytes.length==0;}
        @Override public long getSize(){return bytes.length;} @Override public byte[] getBytes(){return bytes.clone();}
        @Override public InputStream getInputStream(){return new ByteArrayInputStream(bytes);}
        @Override public void transferTo(File dest)throws IOException{throw new IOException("Draft is memory-only");}
        @Override public void transferTo(Path dest)throws IOException{throw new IOException("Draft is memory-only");}
    }
    private static final class BoundedOutput extends OutputStream {
        private final int max;private final ByteArrayOutputStream out=new ByteArrayOutputStream();
        BoundedOutput(int max){this.max=max;}
        @Override public void write(int b)throws IOException{ensure(1);out.write(b);}
        @Override public void write(byte[] b,int off,int len)throws IOException{ensure(len);out.write(b,off,len);}
        private void ensure(int n)throws IOException{if(n>max-out.size())throw new IOException("Workbook exceeds byte limit");}
        byte[] bytes(){return out.toByteArray();}
    }
}
