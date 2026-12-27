package com.ess.modules.section;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.security.*;
import java.util.*;

@Service
public class SectionWorkbookService {
    static final String[] TEACHING={"Ky","MaMon","MaKhoaDieuPhoi","MaLopHocPhan","MaGiangVien"};
    static final String[] ROSTER={"Ky","MaMon","MaKhoaDieuPhoi","MaLopHocPhan","MaSinhVien"};
    static final String[] PROGRAMS={"MaSinhVien","MaNganh","MaHuong"};
    private static final int MAX_ROWS=25000;
    private static final long MAX_BYTES=12L*1024*1024;
    private final CourseSectionService sections;
    private final ScheduleTimeBlockService gate;
    public SectionWorkbookService(CourseSectionService sections,ScheduleTimeBlockService gate) {this.sections=sections;this.gate=gate;}
    public record ImportRow(String sheet,int row,CourseSectionService.SectionKey key,String value){}
    public record ProgramRow(int row,String student,String program,String track){}
    public record Receipt(String digest,int teachings,int roster,int classifications,List<String> errors) {
        public Receipt { errors=List.copyOf(errors); }
        public boolean valid(){return errors.isEmpty()&&(teachings+roster+classifications>0);}
    }
    private record Parsed(String digest,List<ImportRow> entries,List<ProgramRow> programs,List<String> errors) {}
    public byte[] template() {
        try (Workbook book=new XSSFWorkbook();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            header(book,"Teaching",TEACHING);
            header(book,"Roster",ROSTER);
            header(book,"Programs",PROGRAMS);
            book.write(out); return out.toByteArray();
        } catch(IOException e){throw new BusinessException(500,"Không tạo được mẫu Excel.");}
    }
    private static void header(Workbook book,String name,String[] headers){
        Row row=book.createSheet(name).createRow(0);
        for(int c=0;c<headers.length;c++)row.createCell(c,CellType.STRING).setCellValue(headers[c]);
    }
    public Receipt preview(MultipartFile file) {
        return validate(parse(file));
    }
    @Transactional
    public Receipt apply(MultipartFile file,String expectedDigest) {
        gate.lockForMutation();
        Parsed parsed=parse(file);
        if(expectedDigest==null||!parsed.digest().equals(expectedDigest))
            throw new BusinessException(409,"Tệp tải lên khác tệp đã xem trước.");
        Receipt receipt=validate(parsed);
        if(!receipt.valid())throw new BusinessException("Tệp không hợp lệ. Xem trước lại trước khi ghi.");
        Map<CourseSectionService.SectionKey,Long> ids=new LinkedHashMap<>();
        for(ImportRow row:parsed.entries()){
            Long id=ids.computeIfAbsent(row.key(),key->sections.find(key).map(CourseSectionService.SectionRow::id)
                    .orElseGet(()->sections.create(key)));
            if("Teaching".equals(row.sheet())) sections.assignTeacher(id,row.value());
            else sections.linkEnrollment(id,row.value());
        }
        for(ProgramRow row:parsed.programs()) sections.updateClassification(row.student(),row.program(),row.track());
        return receipt;
    }
    private Receipt validate(Parsed p){
        var errors=new ArrayList<>(p.errors());
        Set<List<Object>> seen=new HashSet<>();
        Map<List<String>,CourseSectionService.SectionKey> studentClaims=new HashMap<>();
        int teachers=0,roster=0;
        for(ImportRow row:p.entries()){
            try{
                if(!seen.add(List.of(row.sheet(),row.key(),row.value())))
                    throw new BusinessException("Dòng trùng.");
                sections.validateKey(row.key());
                if(sections.find(row.key()).filter(s->!s.active()).isPresent())
                    throw new BusinessException("Lớp học phần đã ngừng hoạt động.");
                if("Teaching".equals(row.sheet())) {sections.validateTeacher(row.value());teachers++;}
                else{
                    var claim=List.of(row.value(),row.key().termCode(),row.key().subjectCode());
                    var previous=studentClaims.putIfAbsent(claim,row.key());
                    if(previous!=null && !previous.equals(row.key()))
                        throw new BusinessException("Một đăng ký không thể thuộc hai lớp/khoa.");
                    sections.validateLink(row.key(),row.value());roster++;
                }
            }catch(BusinessException e){errors.add(row.sheet()+", dòng "+row.row()+": "+e.getMessage());}
        }
        Set<String> programs=new HashSet<>();
        for(ProgramRow row:p.programs())try{
            if(!programs.add(row.student()))throw new BusinessException("Dòng sinh viên trùng.");
            sections.classification(row.student());
            if(row.program().isBlank()&&!row.track().isBlank())throw new BusinessException("Thiếu mã ngành cho mã hướng.");
            if(!row.program().isBlank())CourseSectionService.required(row.program(),30,"Mã ngành");
            if(!row.track().isBlank())CourseSectionService.required(row.track(),30,"Mã hướng");
        }catch(BusinessException e){errors.add("Programs, dòng "+row.row()+": "+e.getMessage());}
        if(teachers+roster+p.programs().size()==0&&errors.isEmpty())errors.add("Tệp không có dòng dữ liệu.");
        return new Receipt(p.digest(),teachers,roster,p.programs().size(),errors);
    }

    private Parsed parse(MultipartFile file){
        if(file==null||file.isEmpty()||file.getSize()>MAX_BYTES)throw new BusinessException("Tệp Excel rỗng hoặc vượt 12 MiB.");
        var entries=new ArrayList<ImportRow>();
        var programs=new ArrayList<ProgramRow>();
        var errors=new ArrayList<String>();
        try{
            byte[] bytes=file.getBytes();
            String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            try(Workbook book=WorkbookFactory.create(new ByteArrayInputStream(bytes))){
                for(Sheet sheet:book){
                    String name=sheet.getSheetName();
                    String[] headers=switch(name){case "Teaching"->TEACHING;case "Roster"->ROSTER;case "Programs"->PROGRAMS;default->null;};
                    if(headers==null){errors.add("Sheet không được hỗ trợ: "+name);continue;}
                    if(sheet.getLastRowNum()>MAX_ROWS){errors.add("Sheet "+name+" vượt "+MAX_ROWS+" dòng.");continue;}
                    try{verifyHeader(sheet,headers);}catch(BusinessException e){errors.add(name+": "+e.getMessage());continue;}
                    for(int i=1;i<=sheet.getLastRowNum();i++){
                        Row row=sheet.getRow(i);if(row==null)continue;
                        try{
                            String[] cells=new String[headers.length];
                            for(int c=0;c<cells.length;c++)cells[c]=cell(row,c);
                            if(Arrays.stream(cells).allMatch(String::isBlank))continue;
                            // Reject nonempty columns outside schema, preventing silently skipped data.
                            for(int c=cells.length;c<row.getLastCellNum();c++)if(!cell(row,c).isBlank())
                                throw new BusinessException("Có cột ngoài mẫu.");
                            if("Programs".equals(name)){
                                programs.add(new ProgramRow(i+1,CourseSectionService.required(cells[0],20,"Mã SV"),cells[1],cells[2]));
                            }else{
                                var key=new CourseSectionService.SectionKey(cells[0],cells[1],cells[2],cells[3]);
                                entries.add(new ImportRow(name,i+1,key,CourseSectionService.required(cells[4],
                                    "Teaching".equals(name)?50:20,"Mã người")));
                            }
                        }catch(BusinessException e){errors.add(name+", dòng "+(i+1)+": "+e.getMessage());}
                    }
                }
            }
            return new Parsed(digest,entries,programs,errors);
        }catch(BusinessException e){throw e;}
        catch(Exception e){throw new BusinessException("Không đọc được tệp Excel. Dùng mẫu gốc, không công thức hoặc mật khẩu.");}
    }
    private static void verifyHeader(Sheet sheet,String[] headers){
        Row header=sheet.getRow(0);
        if(header==null)throw new BusinessException("Thiếu hàng tiêu đề.");
        for(int c=0;c<headers.length;c++)if(!headers[c].equals(cell(header,c)))
            throw new BusinessException("Cột "+(c+1)+" phải là "+headers[c]);
        for(int c=headers.length;c<header.getLastCellNum();c++)if(!cell(header,c).isBlank())
            throw new BusinessException("Có cột ngoài mẫu.");
    }
    static String cell(Row row,int i){
        Cell c=row.getCell(i,Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if(c==null)return "";
        if(c.getCellType()!=CellType.STRING)throw new BusinessException("Mã phải ở dạng văn bản, không dùng số/công thức.");
        return c.getStringCellValue().strip();
    }
}
