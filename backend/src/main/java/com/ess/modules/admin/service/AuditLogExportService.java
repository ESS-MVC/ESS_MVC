package com.ess.modules.admin.service;

import com.ess.modules.admin.dto.AuditFilterDTO;

public interface AuditLogExportService {

    byte[] exportToExcel(AuditFilterDTO filter);

    byte[] exportToPdf(AuditFilterDTO filter);
}
