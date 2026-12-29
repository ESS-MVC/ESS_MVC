package com.ess.mvc.catalog;

import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.service.LecturerService;
import com.ess.modules.lecturer.service.TeacherDutyPortalService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LecturerBusyTimeControllerTest {
    private final LecturerService lecturer = mock(LecturerService.class);
    private final TeacherDutyPortalService portal = mock(TeacherDutyPortalService.class);
    private final LecturerBusyTimeController controller = new LecturerBusyTimeController(lecturer, portal);

    @Test
    void teacherIsDeniedAnotherTeachersBusyTimesAndCannotDeleteThem() {
        when(lecturer.getLecturerById(4L)).thenReturn(LecturerDTO.builder().id(4L).teacherCode("GV004").build());
        var other = principal("gv005", "TEACHER");
        assertThrows(AccessDeniedException.class, () -> controller.list(4L, other, new ExtendedModelMap()));
        assertThrows(AccessDeniedException.class, () -> controller.remove(4L, 8L, other, new RedirectAttributesModelMap()));
        verify(lecturer, never()).getBusyTimes(anyLong());
        verify(lecturer, never()).deleteBusyTime(anyLong(), anyLong());
    }

    @Test
    void teacherHomeResolvesOwnLecturerAndAdminCanViewWithoutMutationControls() {
        when(portal.getMySummary("gv004")).thenReturn(TeacherPortalSummaryDTO.builder().teacherId(4L).build());
        assertEquals("redirect:/mvc/catalog/lecturers/4/busy-times", controller.own(principal("gv004", "TEACHER")));
        when(lecturer.getLecturerById(4L)).thenReturn(LecturerDTO.builder().id(4L).teacherCode("GV004").build());
        when(lecturer.getBusyTimes(4L)).thenReturn(List.of());
        var model = new ExtendedModelMap();
        assertEquals("mvc/catalog/busy-times", controller.list(4L, principal("admin", "ADMIN"), model));
        assertEquals(false, model.getAttribute("canManageBusy"));
    }

    @Test
    void missingSlotAndOverlongReasonFailValidationAndCannotSave() {
        when(lecturer.getLecturerById(4L)).thenReturn(LecturerDTO.builder().id(4L).teacherCode("GV004").build());
        when(lecturer.getBusyTimes(4L)).thenReturn(List.of());
        var form = new LecturerBusyTimeController.BusyForm();
        form.setBusyDate(java.time.LocalDate.of(2030, 1, 15));
        form.setReason("a".repeat(256));
        var errors = new org.springframework.validation.BeanPropertyBindingResult(form, "busyForm");
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            new org.springframework.validation.beanvalidation.SpringValidatorAdapter(factory.getValidator())
                    .validate(form, errors);
        }
        assertTrue(errors.hasFieldErrors("busySlot"));
        assertTrue(errors.hasFieldErrors("reason"));
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        assertEquals("mvc/catalog/busy-times", controller.register(4L, form, errors,
                principal("gv004", "TEACHER"), new ExtendedModelMap(), response, new RedirectAttributesModelMap()));
        assertEquals(400, response.getStatus());
        verify(lecturer, never()).registerBusyTime(any());
    }

    private UsernamePasswordAuthenticationToken principal(String name, String role) {
        return new UsernamePasswordAuthenticationToken(name, null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }
}
