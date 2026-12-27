package com.ess.modules.solver.optimizer;
import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SectionAwarePreflightTest {
    @Test void missingSectionIsActionableWarningRatherThanUnexpectedRollback() {
        SectionAwarePlanningService planning=mock(SectionAwarePlanningService.class);
        var request=ScheduleRequestDTO.builder().academicTerm("2028-2029_HK1").organizingFacultyId(1L).build();
        when(planning.demand(request)).thenThrow(new BusinessException(409,"Sinh viên chưa liên kết lớp học phần"));
        var preflight=new SectionAwarePreflight(planning,mock(InvigilatorRepository.class),mock(RoomRepository.class),mock(HardConstraintValidator.class));
        var alerts=preflight.inspect(request);
        assertEquals(1,alerts.size());
        assertEquals("SECTION_DATA",alerts.getFirst().getCategory());
        assertEquals("/dashboard/course-sections",alerts.getFirst().getTargetRoute());
    }
}
