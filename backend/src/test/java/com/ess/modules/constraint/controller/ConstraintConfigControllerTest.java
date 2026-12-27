package com.ess.modules.constraint.controller;

import com.ess.modules.constraint.dto.SubjectClusterItemDTO;
import com.ess.modules.constraint.dto.SubjectClusterTreeDTO;
import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.solver.optimizer.BottleneckAnalysisService;
import com.ess.modules.solver.optimizer.BottleneckItemDTO;
import com.ess.modules.solver.optimizer.SubjectClusteringService;
import com.ess.mvc.schedule.ScheduleConstraintMvcController;
import com.ess.mvc.schedule.ScheduleWorkbenchController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConstraintConfigControllerTest {
    @Mock private ConstraintConfigService constraints;
    @Mock private ExamTimeframeService timeframe;
    @Mock private SubjectClusteringService clustering;
    @Mock private ExamScheduleService schedules;
    @Mock private BottleneckAnalysisService bottlenecks;
    @InjectMocks private ScheduleConstraintMvcController controller;
    @InjectMocks private ScheduleWorkbenchController workbench;

    @Test
    void nativeSubjectClustersViewContainsTreeAndHasRbac() {
        var tree = SubjectClusterTreeDTO.builder().items(List.of()).generalSubjects(List.of())
                .specializedByFaculty(Map.of()).parallelSlotGroups(List.of())
                .totalSubjects(0).generalCount(0).specializedCount(0).build();
        when(clustering.getSubjectClusters()).thenReturn(tree);
        var model = new ExtendedModelMap();
        assertEquals("mvc/schedule/clusters", controller.clusters(model, null));
        assertEquals(tree, model.get("clusters"));
        assertFalse((Boolean)model.get("officer"));
        verify(clustering).getSubjectClusters();
        assertEquals("hasAnyRole('ADMIN','EXAM_OFFICER')",
                ScheduleConstraintMvcController.class.getAnnotation(PreAuthorize.class).value());
    }

    @Test
    void nativeClusterFormPersistsAndRequiresExamOfficerRole() throws NoSuchMethodException {
        var payload = List.of(SubjectClusterItemDTO.builder().id(1L).cluster("GENERAL").targetWeek(1).build());
        var updated = SubjectClusterTreeDTO.builder().items(payload).generalSubjects(payload)
                .specializedByFaculty(Map.of()).parallelSlotGroups(List.of())
                .totalSubjects(1).generalCount(1).specializedCount(0).build();
        when(clustering.updateSubjectClusters(anyList())).thenReturn(updated);
        when(clustering.getSubjectClusters()).thenReturn(updated);
        var flash = new RedirectAttributesModelMap();
        assertEquals("redirect:/mvc/constraints/clusters", controller.saveCluster(1L,"GENERAL",1,flash));
        assertNotNull(flash.getFlashAttributes().get("notice"));
        verify(clustering).updateSubjectClusters(argThat(items -> items.size()==1
                && items.getFirst().getId().equals(1L) && items.getFirst().getCluster().equals("GENERAL")
                && items.getFirst().getTargetWeek()==1));
        var model = new ExtendedModelMap();
        controller.clusters(model,null);
        assertEquals(1,((SubjectClusterTreeDTO)model.get("clusters")).getGeneralCount());
        var auth = ScheduleConstraintMvcController.class.getMethod("saveCluster",Long.class,String.class,int.class,
                org.springframework.web.servlet.mvc.support.RedirectAttributes.class).getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertEquals("hasRole('EXAM_OFFICER')",auth.value());
    }

    @Test
    void nativeScheduleBottleneckViewDelegatesToTheSameAnalysisService() {
        var item = BottleneckItemDTO.builder().severity("WARNING").subjectCode("IT3011").deficitCount(40)
                .recommendation(BottleneckAnalysisService.SECURITY_SPLIT_SHIFT_WARNING).build();
        when(bottlenecks.analyzeBottlenecksForSchedule(7L)).thenReturn(List.of(item));
        var model = new ExtendedModelMap();
        assertEquals("mvc/schedule/warnings", workbench.warnings(7L, model));
        assertEquals(7L, model.get("scheduleId"));
        assertEquals(List.of(item), model.get("warnings"));
        verify(schedules).getScheduleMatrix(7L);
        verify(bottlenecks).analyzeBottlenecksForSchedule(7L);
    }
}
