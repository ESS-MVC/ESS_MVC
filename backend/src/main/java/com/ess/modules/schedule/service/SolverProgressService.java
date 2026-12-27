package com.ess.modules.schedule.service;

import com.ess.modules.schedule.dto.SolverProgressEvent;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public interface SolverProgressService {

    SolverProgressEvent getProgressSnapshot(String jobId);

    void publishProgress(SolverProgressEvent event);

    SseEmitter subscribe(String jobId);
}
