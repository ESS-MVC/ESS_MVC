package com.ess.modules.student.dto;

import com.ess.modules.room.dto.WorkbookValidation;

/** Captures the previewed quick-import destination, never inferred again at apply. */
public record StudentScopedPreview(WorkbookValidation validation, Long scheduleId, String semesterId) {}
