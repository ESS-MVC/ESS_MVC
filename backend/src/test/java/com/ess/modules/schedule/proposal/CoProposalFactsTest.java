package com.ess.modules.schedule.proposal;

import com.ess.common.exception.BusinessException;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoProposalFactsTest {
    private CoProposalFacts facts=new CoProposalFacts(100,1,20,1);
    private ExamSession session() {
        return ExamSession.builder().id(5L)
            .examSchedule(ExamSchedule.builder().id(6L).academicTerm("HK1").status("DRAFT").isLocked(false).build())
            .subject(Subject.builder().id(7L).examFormat("PRACTICAL").responsibleDepartmentId(20L).build())
            .room(Room.builder().id(8L).build()).examDate(LocalDate.of(2027,1,10)).timeSlot(1).durationMinutes(60)
            .invigilators(new ArrayList<>(List.of(
                Invigilator.builder().id(1L).departmentId(20L).isActive(true).build(),
                Invigilator.builder().id(2L).departmentId(20L).isActive(true).build()))).build();
    }

    @Test void validFingerprintIsStableAndRosterOrderIndependent() {
        var s=session();String h=facts.fingerprint(s);
        assertEquals(64,h.length());java.util.Collections.reverse(s.getInvigilators());
        assertEquals(h,facts.fingerprint(s));
    }
    @Test void scheduleTransferAndNewRevisionInvalidateFingerprint() {
        var s=session();String initial=facts.fingerprint(s);
        s.setTimeSlot(2);assertNotEquals(initial,facts.fingerprint(s));
        assertNotEquals(facts.fingerprint(s),new CoProposalFacts(100,1,20,2).fingerprint(s));
    }
    @Test void sameSlotClockChangeInvalidatesPriorConsent() {
        var s=session();
        String before=new CoProposalFacts(100,1,20,1,"2035-01-04T08:00|2035-01-04T09:15").fingerprint(s);
        String after=new CoProposalFacts(100,1,20,1,"2035-01-04T10:00|2035-01-04T11:15").fingerprint(s);
        assertNotEquals(before,after);
    }
    @Test void bothQualifiedRosterAndDirectTeacherRequired() {
        var s=session();s.getInvigilators().get(1).setDepartmentId(99L);
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
        s.getInvigilators().get(1).setDepartmentId(20L);
        s.getInvigilators().getFirst().setId(3L);
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
    }
    @Test void nullOrDuplicateRosterRejected() {
        var s=session();s.getInvigilators().get(1).setId(1L);
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
    }
    @Test void publishedLockedAndNonPracticalRejected() {
        var s=session();s.getExamSchedule().setStatus("PUBLISHED");
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
        s.getExamSchedule().setStatus("DRAFT");s.getExamSchedule().setLocked(true);
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
        s.getExamSchedule().setLocked(false);s.getSubject().setExamFormat("MULTIPLE_CHOICE");
        assertThrows(BusinessException.class,()->facts.requireRoster(s));
    }
}
