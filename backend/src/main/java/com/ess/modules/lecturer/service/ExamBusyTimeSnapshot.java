package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;

import java.util.List;

/** Shared source of busy-time inputs for the solver, drag/drop and publication checks. */
public final class ExamBusyTimeSnapshot {
    private ExamBusyTimeSnapshot() {}

    public static List<BusyTimeDTO> read(LecturerBusyTimeRepository repository) {
        if (repository == null) return List.of();
        return repository.findAll().stream()
                .map(b -> BusyTimeDTO.builder()
                        .id(b.getId()).teacherId(b.getTeacherId())
                        .busyDate(b.getBusyDate()).busySlot(b.getBusySlot())
                        .reason(b.getReason()).build())
                .toList();
    }
}
