package com.ess.modules.schedule.proposal;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.ReplacementCandidateService;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.*;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CoProposalSelectionServiceTest {
    private final CoInvigilationProposalService workflow=mock(CoInvigilationProposalService.class);
    private final ExamSessionRepository sessions=mock(ExamSessionRepository.class);
    private final CoInvigilationProposalRepository proposals=mock(CoInvigilationProposalRepository.class);
    private final InvigilatorRepository people=mock(InvigilatorRepository.class);
    private final ReplacementCandidateService availability=mock(ReplacementCandidateService.class);
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final CoProposalSelectionService service=new CoProposalSelectionService(workflow,sessions,proposals,people,availability,jdbc);

    private final Invigilator me=teacher(5L,7L,true);
    private final Invigilator old=teacher(6L,7L,true);
    private final Invigilator candidate=teacher(8L,7L,true);

    private static Invigilator teacher(long id,long department,boolean active) {
        return Invigilator.builder().id(id).departmentId(department).isActive(active)
                .teacherCode("GV"+id).fullName("Giảng viên "+id).build();
    }

    private ExamSession exam(long id,long anchor,String status,boolean locked) {
        return ExamSession.builder().id(id).directTeacherIdSnapshot(anchor)
                .examSchedule(ExamSchedule.builder().id(77L).policyVersion(2).academicTerm("2026-HK1")
                        .status(status).isLocked(locked).build())
                .subject(Subject.builder().id(20L).subjectCode("IT001").subjectName("Java").examFormat("ORAL").build())
                .examDate(LocalDate.now().plusDays(2)).timeSlot(1)
                .room(Room.builder().id(33L).roomCode("LAB1").build())
                .invigilators(List.of(me,old)).build();
    }
    private void own(ExamSession eligible,ExamSession... others) {
        when(workflow.myInvigilatorId()).thenReturn(5L);
        when(workflow.approvalHookPresent()).thenReturn(true);
        var all=new java.util.ArrayList<ExamSession>();all.add(eligible);all.addAll(List.of(others));
        when(sessions.findByInvigilatorId(5L)).thenReturn(all);
        when(workflow.readFactsForSelection(eligible)).thenReturn(new CoProposalFacts(40L,5L,7L,1L));
        when(jdbc.queryForObject(anyString(),eq(String.class),eq(40L))).thenReturn("IT001-A");
    }

    @Test void refusesTamperedSessionAndDoesNotExposeOtherTeacherOrNonDraft(){
        var ok=exam(11L,5L,"DRAFT",false);
        var otherAnchor=exam(12L,6L,"DRAFT",false);
        var locked=exam(13L,5L,"DRAFT",true);
        var published=exam(14L,5L,"PUBLISHED",false);
        own(ok,otherAnchor,locked,published);
        var result=service.mySelection(12L);
        assertEquals(List.of(11L),result.sessions().stream().map(CoProposalSelectionService.SessionChoice::id).toList());
        assertTrue(result.staleSelection());assertNull(result.selected());assertTrue(result.nominees().isEmpty());
        verify(workflow,never()).readFactsForSelection(otherAnchor);
        verify(workflow,never()).readFactsForSelection(locked);
        verify(workflow,never()).readFactsForSelection(published);
        verifyNoInteractions(people,availability);
    }

    @Test void includesOnlyAvailableActiveSameDepartmentAndExcludesCurrentTeam(){
        var ok=exam(11L,5L,"DRAFT",false);own(ok);
        var busy=teacher(9L,7L,true);var inactive=teacher(10L,7L,false);var wrongDepartment=teacher(12L,99L,true);
        when(people.findByDepartmentIdAndIsActiveTrue(7L)).thenReturn(List.of(me,old,candidate,busy,inactive,wrongDepartment));
        when(availability.isEligibleForSession(candidate,ok,old)).thenReturn(true);
        var result=service.mySelection(11L);
        assertEquals(11L,result.selected().id());
        assertEquals(List.of(new CoProposalSelectionService.NomineeChoice(8L,"GV8","Giảng viên 8")),result.nominees());
        verify(availability,never()).isEligibleForSession(me,ok,old);
        verify(availability,never()).isEligibleForSession(inactive,ok,old);
        verify(availability,never()).isEligibleForSession(wrongDepartment,ok,old);
    }

    @Test void openProposalSuppressesSession(){
        var ok=exam(11L,5L,"DRAFT",false);own(ok);
        when(proposals.existsByExamSessionIdAndStatusIn(eq(11L),anyList())).thenReturn(true);
        var result=service.mySelection(null);
        assertTrue(result.sessions().isEmpty());assertNull(result.selected());assertTrue(result.nominees().isEmpty());
    }
}
