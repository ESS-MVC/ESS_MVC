package com.ess.mvc.schedule;

import com.ess.common.exception.BusinessException;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice(basePackageClasses = ScheduleWorkbenchController.class)
public class ScheduleMvcExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    public ModelAndView business(BusinessException error) {
        var view = new ModelAndView("mvc/schedule/error");
        view.setStatus(HttpStatusCode.valueOf(error.getCode()));
        view.addObject("error", error.getMessage());
        return view;
    }
}
