package com.ess.mvc.people;

import com.ess.common.exception.BusinessException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.ResetPasswordDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.service.UserService;
import com.ess.modules.lecturer.service.FacultyService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.io.*;
import java.util.zip.ZipInputStream;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpHeaders;
import com.ess.modules.auth.service.UserService.BulkAccountImport;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/mvc/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AccountManagementMvcController {
    private final UserService users;
    private final FacultyService faculties;
    @Autowired private BulkAccountImport accountImport;

    @ModelAttribute("roles")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public java.util.Map<String, String> roles() { return PeopleViews.ROLES; }

    @InitBinder("createForm")
    void bindCreate(WebDataBinder binder) {
        binder.setAllowedFields("username", "password", "fullName", "email", "roleName");
        trimField(binder, "username");
        trimField(binder, "fullName");
        trimField(binder, "email");
    }

    @InitBinder("editForm")
    void bindProfile(WebDataBinder binder) {
        binder.setAllowedFields("fullName", "email", "roleName");
        trimField(binder, "fullName");
        trimField(binder, "email");
    }

    // React validates trimmed nonsecret inputs; never trim/normalize a password.
    private static void trimField(WebDataBinder binder, String name) {
        binder.registerCustomEditor(String.class, name, new StringTrimmerEditor(true));
    }

    public record LedgerQuery(int page, int size, String role, String keyword, String facultyCode) {}
    @ModelAttribute("ledger")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public LedgerQuery ledger(HttpServletRequest request, Authentication principal) {
        return new LedgerQuery(navNumber(request.getParameter("page"), 0, 0),
                navNumber(request.getParameter("size"), 10, 1),
                request.getParameter("role"), request.getParameter("keyword"),
                PeopleViews.hasRole(principal, "ROLE_ADMIN") ? request.getParameter("facultyCode") : null);
    }
    private static int navNumber(String value, int fallback, int minimum) {
        try { int result = Integer.parseInt(value); return result < minimum ? fallback : result; }
        catch (NumberFormatException e) { return fallback; }
    }

    private static void preserveLedger(Model model, RedirectAttributes redirect) {
        if (!(model.getAttribute("ledger") instanceof LedgerQuery q)) return;
        redirect.addAttribute("page", q.page());
        redirect.addAttribute("size", q.size());
        if (StringUtils.hasText(q.role())) redirect.addAttribute("role", q.role());
        if (StringUtils.hasText(q.keyword())) redirect.addAttribute("keyword", q.keyword());
        if (StringUtils.hasText(q.facultyCode())) redirect.addAttribute("facultyCode", q.facultyCode());
    }

    static String lockStatus(UserDTO user, LocalDateTime now) {
        if (!user.isLocked()) return "Hoạt động";
        if (user.getLockedUntil() == null) return "Khóa vĩnh viễn";
        return now.isBefore(user.getLockedUntil())
                ? "Khóa tạm thời" : "Hết thời hạn khóa tạm (mở khi đăng nhập)";
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public String index(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size, @RequestParam(required = false) String role,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String facultyCode,
            Authentication principal, Model model) {
        boolean admin = PeopleViews.hasRole(principal, "ROLE_ADMIN");
        boolean hasFaculty = StringUtils.hasText(facultyCode);
        if (hasFaculty && !admin) throw new AccessDeniedException("Lọc tài khoản theo khoa yêu cầu quyền Admin");
        PeopleViews.requirePage(page, size);
        var pageable = PageRequest.of(page, size, Sort.by("id").descending());
        var result = hasFaculty ? users.getUsersInFaculty(role, keyword, facultyCode, pageable)
                : users.getAllUsers(role, keyword, pageable);
        model.addAttribute("users", result);
        Map<Long, String> statusById = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now();
        result.getContent().forEach(u -> statusById.put(u.getId(), lockStatus(u, now)));
        model.addAttribute("statusById", statusById);
        model.addAttribute("stats", users.getUserStatistics());
        model.addAttribute("admin", admin);
        if (admin) model.addAttribute("faculties", faculties.getFaculties());
        model.addAttribute("roleFilter", role);
        model.addAttribute("keyword", keyword);
        model.addAttribute("facultyCode", facultyCode);
        model.addAttribute("size", size);
        return "mvc/people/users";
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public String details(@PathVariable Long id, Authentication principal, Model model) {
        UserDTO user = users.getUserById(id);
        model.addAttribute("user", user);
        model.addAttribute("lockStatus", lockStatus(user, LocalDateTime.now()));
        model.addAttribute("admin", PeopleViews.hasRole(principal, "ROLE_ADMIN"));
        return "mvc/people/user-detail";
    }

    @GetMapping("/new")
    public String createForm(Model model) {
        model.addAttribute("createForm", new CreateUserDTO());
        return "mvc/people/user-create";
    }

    @PostMapping
    public String create(@Valid @ModelAttribute("createForm") CreateUserDTO form, BindingResult binding,
            HttpServletResponse response, Model model, RedirectAttributes redirect) {
        try {
            if (binding.hasErrors()) {
                PeopleViews.validationErrors(model, response, binding);
                return "mvc/people/user-create";
            }
            UserDTO created = users.createUser(form);
            redirect.addFlashAttribute("success", "Đã tạo tài khoản.");
            preserveLedger(model, redirect);
            return "redirect:/mvc/users/" + created.getId();
        } catch (BusinessException e) {
            PeopleViews.businessError(model, response, e);
            return "mvc/people/user-create";
        } finally { form.setPassword(null); }
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        UserDTO user = users.getUserById(id);
        model.addAttribute("user", user);
        model.addAttribute("editForm", UpdateUserDTO.builder().fullName(user.getFullName())
                .email(user.getEmail()).roleName(user.getRole()).build());
        return "mvc/people/user-edit";
    }

    @PostMapping("/{id}/edit")
    public String edit(@PathVariable Long id, @Valid @ModelAttribute("editForm") UpdateUserDTO form,
            BindingResult binding, HttpServletResponse response, Model model, RedirectAttributes redirect) {
        if (binding.hasErrors()) PeopleViews.validationErrors(model, response, binding);
        else {
            try {
                users.updateUser(id, form);
                redirect.addFlashAttribute("success", "Đã cập nhật thông tin tài khoản.");
                preserveLedger(model, redirect);
                return "redirect:/mvc/users/" + id;
            } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
        }
        model.addAttribute("user", users.getUserById(id));
        return "mvc/people/user-edit";
    }

    @PostMapping("/{id}/lock")
    public String lock(@PathVariable Long id, @RequestParam boolean locked, Model model, RedirectAttributes redirect) {
        users.lockOrUnlockUser(id, locked);
        redirect.addFlashAttribute("success", locked ? "Đã khóa tài khoản." : "Đã mở khóa tài khoản.");
        preserveLedger(model, redirect);
        return "redirect:/mvc/users/" + id;
    }

    @GetMapping("/{id}/reset-password")
    public String resetForm(@PathVariable Long id, Model model) {
        model.addAttribute("user", users.getUserById(id));
        return "mvc/people/user-reset";
    }

    @PostMapping("/{id}/reset-password")
    public String reset(@PathVariable Long id, @Valid @ModelAttribute("resetForm") ResetPasswordDTO form,
            BindingResult binding, HttpServletResponse response, Model model, RedirectAttributes redirect) {
        try {
            if (binding.hasErrors()) PeopleViews.validationErrors(model, response, binding);
            else {
                try {
                    users.resetPassword(id, form.getNewPassword());
                    redirect.addFlashAttribute("success", "Đã đặt lại mật khẩu và thu hồi các phiên cũ.");
                    preserveLedger(model, redirect);
                    return "redirect:/mvc/users/" + id;
                } catch (BusinessException e) { PeopleViews.businessError(model, response, e); }
            }
            return resetForm(id, model);
        } finally { form.setNewPassword(null); }
    }
    @GetMapping("/import")
    public String importForm(Model model) {
        model.addAttribute("accountImportPage",true);
        return "mvc/people/users";
    }

    @GetMapping("/import/template")
    public ResponseEntity<byte[]> accountTemplate() throws IOException {
        try (XSSFWorkbook workbook=new XSSFWorkbook(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            CellStyle text=workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            for(var kind:BulkAccountImport.Kind.values()){
                Sheet sheet=workbook.createSheet(kind.name());
                sheet.setDefaultColumnStyle(0,text);
                sheet.setDefaultColumnStyle(1,text);
                var header=sheet.createRow(0);
                header.createCell(0).setCellValue(kind==BulkAccountImport.Kind.GIANG_VIEN?"Mã GV":"MSSV");
                header.createCell(1).setCellValue("Email");
                sheet.setColumnWidth(0,6000);sheet.setColumnWidth(1,11000);
            }
            workbook.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=ess-accounts.xlsx")
                    .header(HttpHeaders.CONTENT_TYPE,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet").body(out.toByteArray());
        }
    }

    @PostMapping("/import/preview")
    public String previewAccounts(@RequestParam MultipartFile file, Authentication actor,
                                  HttpServletRequest request, HttpServletResponse response, Model model) {
        try {
            model.addAttribute("ticket",accountImport.preview(request.getSession().getId(),actor.getName(),parseAccounts(file)));
        } catch (BusinessException e) { PeopleViews.businessError(model,response,e); }
        return importForm(model);
    }

    @PostMapping("/import/apply")
    public String applyAccounts(@RequestParam String token,@RequestParam(defaultValue="false") boolean confirmed,
                                Authentication actor,HttpServletRequest request,HttpServletResponse response,
                                Model model,RedirectAttributes redirect) {
        try {
            if(!confirmed) throw new BusinessException(400,"Hãy xác nhận đã kiểm tra hồ sơ và email.");
            int created=accountImport.apply(request.getSession().getId(),actor.getName(),token,request.getRemoteAddr());
            redirect.addFlashAttribute("success","Đã tạo "+created+" tài khoản ở trạng thái khóa. Cấp mật khẩu riêng sau khi xác minh danh tính.");
            return "redirect:/mvc/users";
        } catch (BusinessException e) { PeopleViews.businessError(model,response,e); return importForm(model); }
    }

    @PostMapping("/import/discard")
    public String discardAccounts(@RequestParam String token,Authentication actor,HttpServletRequest request,
                                  HttpServletResponse response,Model model) {
        try { accountImport.discard(request.getSession().getId(),actor.getName(),token); }
        catch(BusinessException e) { PeopleViews.businessError(model,response,e); }
        return importForm(model);
    }

    static List<BulkAccountImport.Row> parseAccounts(MultipartFile file) {
        final int maxBytes=2*1024*1024;
        if(file==null || file.isEmpty() || file.getSize()>maxBytes || file.getOriginalFilename()==null ||
                !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".xlsx"))
            throw new BusinessException(400,"Chỉ nhận Excel .xlsx không quá 2 MB.");
        try (InputStream in=file.getInputStream()) {
            byte[] bytes=in.readNBytes(maxBytes+1);
            if(bytes.length>maxBytes) throw new IOException("size");
            // Bound expansion before handing the OOXML package to POI; reject active content.
            try (ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
                var seen=new HashSet<String>(); int entries=0; long expanded=0;
                byte[] buf=new byte[8192];
                for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()) {
                    String n=e.getName().toLowerCase(Locale.ROOT);
                    if(++entries>256 || !seen.add(n) || n.contains("vbaproject") || n.contains("externallink") ||
                            n.contains("macrosheet") || n.contains("activex") || n.contains("embeddings"))
                        throw new IOException("unsupported package");
                    long size=0;
                    ByteArrayOutputStream relationships=n.endsWith(".rels")?new ByteArrayOutputStream():null;
                    for(int count;(count=zip.read(buf))!=-1;) {
                        size+=count;expanded+=count;
                        if(size>8L*1024*1024 || expanded>16L*1024*1024) throw new IOException("expanded size");
                        if(relationships!=null) {
                            if(size>64*1024) throw new IOException("relationship size");
                            relationships.write(buf,0,count);
                        }
                    }
                    if(relationships!=null && relationships.toString(java.nio.charset.StandardCharsets.UTF_8)
                            .toLowerCase(Locale.ROOT).matches("(?s).*targetmode\\s*=\\s*['\" ]*external.*"))
                        throw new IOException("external relationship");
                }
                if(entries==0) throw new IOException("not xlsx");
            }
            List<BulkAccountImport.Row> rows=new ArrayList<>();
            try (XSSFWorkbook book=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                if(book.isMacroEnabled() || !book.getExternalLinksTable().isEmpty() ||
                        book.getNumberOfSheets()<1 || book.getNumberOfSheets()>2)
                    throw new IOException("unsupported workbook");
                for(Sheet sheet:book) {
                    var kind=BulkAccountImport.Kind.valueOf(sheet.getSheetName());
                    if(sheet.getNumMergedRegions()!=0 || sheet.getLastRowNum()>BulkAccountImport.MAX_ROWS) throw new IOException("sheet bounds");
                    Row header=sheet.getRow(0);
                    if(header==null || header.getLastCellNum()!=2 ||
                            !(kind==BulkAccountImport.Kind.GIANG_VIEN?"Mã GV":"MSSV").equals(textCell(header.getCell(0))) ||
                            !"Email".equals(textCell(header.getCell(1)))) throw new IOException("header");
                    for(int idx=1;idx<=sheet.getLastRowNum();idx++) {
                        Row row=sheet.getRow(idx); if(row==null)continue;
                        if(row.getLastCellNum()>2)throw new IOException("unexpected column");
                        String code=textCell(row.getCell(0)),email=textCell(row.getCell(1));
                        if(code.isEmpty() && email.isEmpty())continue;
                        // Never resolve an unsupported Unicode look-alike through case conversion.
                        if(!code.chars().allMatch(c -> c<128) || !email.chars().allMatch(c -> c<128))
                            throw new IOException("non-ascii identifier");
                        if(rows.size()>=BulkAccountImport.MAX_ROWS)throw new IOException("row limit");
                        rows.add(new BulkAccountImport.Row(kind,idx+1,code.toUpperCase(Locale.ROOT),email.toLowerCase(Locale.ROOT)));
                    }
                }
            }
            if(rows.isEmpty()) throw new IOException("empty");
            return List.copyOf(rows);
        } catch(IOException | RuntimeException e) {
            throw new BusinessException(400,"Tệp không đúng mẫu tài khoản: chỉ hai cột văn bản, tối đa 1000 dòng, không công thức.");
        }
    }

    private static String textCell(Cell cell) throws IOException {
        if(cell==null || cell.getCellType()==CellType.BLANK) return "";
        if(cell.getCellType()!=CellType.STRING) throw new IOException("text required");
        String text=cell.getStringCellValue().trim();
        if(text.length()>150)throw new IOException("cell length");
        return text;
    }

}
