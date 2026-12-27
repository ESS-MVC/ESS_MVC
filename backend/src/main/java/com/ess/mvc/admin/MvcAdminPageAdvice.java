package com.ess.mvc.admin;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice(assignableTypes={MvcBackupController.class,MvcAuditLogController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MvcAdminPageAdvice {
    @ExceptionHandler(AccessDeniedException.class)
    public ModelAndView forbidden() {
        ModelAndView page=new ModelAndView("mvc/admin/operation-result");
        page.setStatus(HttpStatus.FORBIDDEN);
        page.addObject("success",false);
        page.addObject("accessDenied",true);
        page.addObject("message","Bạn không có quyền truy cập chức năng này.");
        return page;
    }
}
