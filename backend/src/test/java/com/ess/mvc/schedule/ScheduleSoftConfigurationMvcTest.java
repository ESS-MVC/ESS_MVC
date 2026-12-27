package com.ess.mvc.schedule;

import com.ess.modules.constraint.service.ConstraintConfigService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.solver.optimizer.SubjectClusteringService;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScheduleSoftConfigurationMvcTest {
    @Test void legacyWeightsDoNotBlockOrGetOverwrittenByCanonicalForm() {
        var constraints=mock(ConstraintConfigService.class);
        var weights=Map.of("SC-01",8,"SC-02",7,"SC-03",5,"SC-04",6,"SC-05",6,"SC-06",5,
                "S1_SPREAD_EXAM_DAYS",50,"S2_MINIMIZE_TRAVEL",30);
        when(constraints.getSoftWeightsMap()).thenReturn(weights);
        var c=new ScheduleConstraintMvcController(constraints,mock(ExamTimeframeService.class),mock(SubjectClusteringService.class));
        var m=new ExtendedModelMap();
        assertEquals("mvc/schedule/constraints",c.configuration(m,null));
        var canonical=Map.of("SC-01",8,"SC-02",7,"SC-03",5,"SC-04",6,"SC-05",6,"SC-06",5);
        assertEquals(canonical,m.get("softWeights"));
        var form=new LinkedMultiValueMap<String,String>();
        canonical.forEach((k,v)->form.add(k,v.toString()));
        form.set("SC-01","7");
        form.set("SC-06","9");
        assertEquals("redirect:/mvc/constraints",c.saveSoft(form,new RedirectAttributesModelMap()));
        verify(constraints).saveSoftWeights(Map.of("SC-01",7,"SC-02",7,"SC-03",5,"SC-04",6,"SC-05",6,"SC-06",9));
    }
}
