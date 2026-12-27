package com.ess.mvc.catalog;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.exception.BusinessException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

final class CatalogUi {
    static final int PAGE_SIZE = 20;
    static final String VIEW = "mvc/catalog/";
    static final String PATH = "/mvc/catalog";
    private static final MediaType EXCEL = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private CatalogUi() {}

    static ResponseEntity<byte[]> download(String file, byte[] bytes) {
        return ResponseEntity.ok().contentType(EXCEL)
                .headers(h -> h.setContentDisposition(ContentDisposition.attachment().filename(file).build()))
                .body(bytes);
    }

    static Long optionalId(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        if (text.matches("[0-9]{1,19}")) {
            try {
                long id = Long.parseLong(text);
                if (id > 0) return id;
            } catch (NumberFormatException ignored) {
                // Outside signed BIGINT.
            }
        }
        throw new BusinessException("ID bộ môn phải là số nguyên dương trong phạm vi BIGINT.");
    }

    static boolean hasRole(Authentication principal, String role) {
        return principal != null && principal.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }

    static void flashImport(RedirectAttributes flash, ExcelImportResultDTO result) {
        if (result.getFailedRows() == 0) {
            flash.addFlashAttribute("notice", "Đã nhập " + result.getImportedRows() + " dòng từ Excel.");
        } else {
            flash.addFlashAttribute("problem", "Không nhập được: " + result.getFailedRows() + " dòng không hợp lệ.");
            if (result.getErrors() != null) flash.addFlashAttribute("rowErrors", importErrors(result.getErrors()));
        }
    }

    static void flashBusinessError(RedirectAttributes flash, BusinessException error) {
        flash.addFlashAttribute("problem", error.getMessage());
        if (error.getErrors() instanceof List<?> rows) flash.addFlashAttribute("rowErrors", importErrors(rows));
    }

    private static List<String> importErrors(List<?> errors) {
        return errors.stream().filter(ErrorDetail.class::isInstance).map(ErrorDetail.class::cast).limit(20)
                .map(e -> "Dòng " + e.getRow() + " · " + e.getField() + ": " + e.getReason()).toList();
    }
}
