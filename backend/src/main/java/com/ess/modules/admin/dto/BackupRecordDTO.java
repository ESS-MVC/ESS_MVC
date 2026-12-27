package com.ess.modules.admin.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BackupRecordDTO {
    private Long id;
    private String fileName;
    private String createdAt;
    private String sizeLabel;
    private String backupType;
    private String createdBy;
    private String sha256;
    private String note;
}

