package com.ess.mvc.catalog;

import com.ess.common.exception.BusinessException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@ControllerAdvice(basePackageClasses = CatalogMvcAdvice.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CatalogMvcAdvice {
    @ModelAttribute("canEdit")
    boolean canEdit(Authentication principal) { return CatalogUi.hasRole(principal, "EXAM_OFFICER"); }

    @ModelAttribute("staff")
    boolean staff(Authentication principal) { return canEdit(principal) || CatalogUi.hasRole(principal, "ADMIN"); }

    @ModelAttribute("teacher")
    boolean teacher(Authentication principal) { return CatalogUi.hasRole(principal, "TEACHER"); }

    @ExceptionHandler(BusinessException.class)
    ModelAndView business(BusinessException error) { return error(error.getCode(), error.getMessage()); }

    @ExceptionHandler(AccessDeniedException.class)
    ModelAndView forbidden() { return error(403, "Bạn không có quyền thực hiện thao tác này."); }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ModelAndView invalid() { return error(400, "Tham số lọc hoặc mã định danh không hợp lệ."); }

    private ModelAndView error(int status, String message) {
        ModelAndView view = new ModelAndView(CatalogUi.VIEW + "error");
        view.setStatus(HttpStatusCode.valueOf(status));
        view.addObject("problem", message);
        return view;
    }
}
