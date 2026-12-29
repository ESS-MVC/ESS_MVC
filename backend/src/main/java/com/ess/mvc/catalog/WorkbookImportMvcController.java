package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Native staged catalog import; all workbook writes use the validated draft/apply flow. */
@Controller
@RequestMapping(CatalogUi.PATH+"/{module}/import")
@RequiredArgsConstructor
public class WorkbookImportMvcController {
    private final WorkbookDraftStore drafts;

    @PostMapping("/preview")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String start(@PathVariable String module,@RequestParam("file") MultipartFile file,
                        @RequestParam(required=false) String semesterId,
                        HttpSession session,Authentication actor,RedirectAttributes flash) {
        var target=WorkbookDraftStore.Module.parse(module);
        try {
            var ticket=drafts.start(session.getId(),actor.getName(),target,file,semesterId);
            session.setAttribute(WorkbookDraftStore.SESSION_TICKET,ticket);
            return previewRedirect(target,ticket.getToken(),0);
        } catch(BusinessException error){CatalogUi.flashBusinessError(flash,error);return catalogRedirect(target);}
    }

    @GetMapping("/preview")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String view(@PathVariable String module,@RequestParam String token,@RequestParam(defaultValue="0") int page,
                       HttpSession session,Authentication actor,Model model) {
        var target=WorkbookDraftStore.Module.parse(module);checkTicket(session,token);
        model.addAttribute("draft",drafts.page(session.getId(),actor.getName(),target,token,page));
        return CatalogUi.VIEW+"workbook-preview";
    }

    @PostMapping("/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String edit(@PathVariable String module,@RequestParam String token,@RequestParam long version,
                       @RequestParam int row,@RequestParam String field,@RequestParam String value,
                       @RequestParam(defaultValue="0") int page,HttpSession session,Authentication actor,RedirectAttributes flash) {
        var target=WorkbookDraftStore.Module.parse(module);checkTicket(session,token);
        try {drafts.edit(session.getId(),actor.getName(),target,token,version,row,field,value);}
        catch(BusinessException error){CatalogUi.flashBusinessError(flash,error);}
        return previewRedirect(target,token,page);
    }

    @PostMapping("/apply")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String apply(@PathVariable String module,@RequestParam String token,@RequestParam long version,
                        HttpSession session,Authentication actor,RedirectAttributes flash) {
        var target=WorkbookDraftStore.Module.parse(module);checkTicket(session,token);
        try {
            var result=drafts.apply(session.getId(),actor.getName(),target,token,version);
            flash.addFlashAttribute(result.applied()?"notice":"problem",result.message());
            if(result.applied()) {clearTicket(session,token);return catalogRedirect(target);}
        } catch(BusinessException error){CatalogUi.flashBusinessError(flash,error);}
        return previewRedirect(target,token,0);
    }

    @PostMapping("/discard")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String discard(@PathVariable String module,@RequestParam String token,@RequestParam long version,
                          HttpSession session,Authentication actor,RedirectAttributes flash) {
        var target=WorkbookDraftStore.Module.parse(module);checkTicket(session,token);
        drafts.discard(session.getId(),actor.getName(),target,token,version);clearTicket(session,token);
        flash.addFlashAttribute("notice","Đã hủy bản nháp Excel.");return catalogRedirect(target);
    }

    private static void checkTicket(HttpSession session,String token) {
        if(!(session.getAttribute(WorkbookDraftStore.SESSION_TICKET) instanceof WorkbookDraftStore.Ticket ticket)
                ||!ticket.getToken().equals(token))throw new BusinessException(404,"Bản nháp không tồn tại hoặc đã hết hạn.");
    }
    private static void clearTicket(HttpSession session,String token) {
        if(session.getAttribute(WorkbookDraftStore.SESSION_TICKET) instanceof WorkbookDraftStore.Ticket ticket
                &&ticket.getToken().equals(token))session.removeAttribute(WorkbookDraftStore.SESSION_TICKET);
    }
    private static String catalogRedirect(WorkbookDraftStore.Module module){return "redirect:"+module.getCatalogPath();}
    private static String previewRedirect(WorkbookDraftStore.Module module,String token,int page){
        return "redirect:"+CatalogUi.PATH+"/"+module.getPath()+"/import/preview?token="+token+"&page="+Math.max(0,page);
    }
}
