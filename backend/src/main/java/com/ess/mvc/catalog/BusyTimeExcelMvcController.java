package com.ess.mvc.catalog;

import com.ess.modules.lecturer.service.BusyTimeExcelImportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@RequiredArgsConstructor
public class BusyTimeExcelMvcController {
    private final BusyTimeExcelImportService busyTimes;

    @GetMapping(CatalogUi.PATH + "/busy-times/template")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<byte[]> template() {
        return CatalogUi.download("lich_ban_mau.xlsx", busyTimes.generateTemplate());
    }
}
