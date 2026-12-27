package com.ess.modules.schedule.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MatrixSessionDTO {
    private Long sessionId;
    private LocalDate examDate;
    private int timeSlot;
    private int durationMinutes;
    private Long roomId;
    private String roomCode;
    private String building;
    private Long subjectId;
    private String subjectCode;
    private String subjectName;
    private boolean generalSubject;
    private int studentCount;
    private int roomCapacity;
    private String status;
    private List<MatrixInvigilatorDTO> invigilators;
}
