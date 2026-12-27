package com.ess.mvc.people;

import com.ess.common.exception.BusinessException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice(basePackageClasses = PeopleMvcErrors.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class PeopleMvcErrors {
    @ExceptionHandler(BusinessException.class)
    ModelAndView business(BusinessException e) {
        return error(e.getCode(), PeopleViews.message(e));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ModelAndView denied() {
        return error(403, "Bạn không có quyền thực hiện thao tác này.");
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class})
    ModelAndView invalidRequest() {
        return error(400, "Thiếu dữ liệu bắt buộc hoặc tham số không hợp lệ.");
    }

    private ModelAndView error(int status, String message) {
        ModelAndView view = new ModelAndView("mvc/people/error");
        view.setStatus(HttpStatusCode.valueOf(status));
        view.addObject("statusCode", status);
        view.addObject("error", message);
        return view;
    }
}
