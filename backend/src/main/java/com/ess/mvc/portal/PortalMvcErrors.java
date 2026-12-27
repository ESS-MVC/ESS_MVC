package com.ess.mvc.portal;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@ControllerAdvice(basePackageClasses = PortalMvcErrors.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PortalMvcErrors {
    @ExceptionHandler(BusinessException.class)
    public String business(BusinessException error, HttpServletResponse response, Model model) {
        return render(error.getCode(), error.getMessage(), response, model);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public String missing(ResourceNotFoundException error, HttpServletResponse response, Model model) {
        return render(404, error.getMessage(), response, model);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public String forbidden(HttpServletResponse response, Model model) {
        return render(403, "Bạn không có quyền thao tác trên màn hình này.", response, model);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestPartException.class})
    public String invalid(HttpServletResponse response, Model model) {
        return render(400, "Thông tin nhập chưa đầy đủ hoặc sai định dạng.", response, model);
    }

    private String render(int status, String message, HttpServletResponse response, Model model) {
        PortalResponses.privatePage(response);
        response.setStatus(status);
        model.addAttribute("message", message);
        model.addAttribute("status", status);
        return "mvc/portal/error";
    }
}
