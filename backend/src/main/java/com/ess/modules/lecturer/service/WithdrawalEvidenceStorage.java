package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Lưu trữ và kiểm tra nội dung tệp minh chứng của đơn rút/đổi ca.
 * Tách khỏi luồng chuyển trạng thái đơn để dùng chung cho portal và API đính kèm.
 */
@Component
public class WithdrawalEvidenceStorage {

    private static final Set<String> ALLOWED_EVIDENCE_EXTENSIONS = Set.of(".pdf", ".png", ".jpg", ".jpeg");
    private static final long MAX_EVIDENCE_BYTES = 5L * 1024L * 1024L;

    @Value("${app.file.upload-dir:./uploads}")
    private String uploadDir = "./uploads";

    public void setUploadDir(String uploadDir) {
        this.uploadDir = uploadDir;
    }

    public Path uploadRoot() {
        String baseDir = (uploadDir == null || uploadDir.isBlank()) ? "./uploads" : uploadDir;
        return Path.of(baseDir).toAbsolutePath().normalize();
    }

    /** Lưu minh chứng do giảng viên gửi qua portal (FR-11: bắt buộc, PDF/PNG/JPG, tối đa 5MB). */
    public String savePortalEvidence(MultipartFile evidence) {
        if (evidence == null || evidence.isEmpty()) {
            throw new BusinessException("Tệp minh chứng là bắt buộc theo FR-11. Vui lòng tải lên tệp PDF, PNG hoặc JPG.");
        }
        if (evidence.getSize() > MAX_EVIDENCE_BYTES) {
            throw new BusinessException("Tệp minh chứng vượt quá dung lượng tối đa 5MB");
        }
        String extension = extractExtension(evidence.getOriginalFilename());
        if (!ALLOWED_EVIDENCE_EXTENSIONS.contains(extension)) {
            throw new BusinessException("Chỉ chấp nhận tệp minh chứng định dạng PDF, PNG hoặc JPG");
        }
        byte[] contentBytes = readBytes(evidence);
        if (contentBytes.length > MAX_EVIDENCE_BYTES) {
            throw new BusinessException("Tệp minh chứng vượt quá dung lượng tối đa 5MB");
        }
        if (!hasValidEvidenceMagicBytes(contentBytes, extension)) {
            throw new BusinessException("Nội dung tệp minh chứng không khớp định dạng MIME hợp lệ (PDF, PNG hoặc JPG)");
        }

        Path targetDir = uploadRoot().resolve("withdrawals").normalize();
        String fileName = UUID.randomUUID() + extension;
        Path targetFile = targetDir.resolve(fileName).normalize();
        if (!targetFile.startsWith(targetDir)) {
            throw new BusinessException("Đường dẫn tệp minh chứng không hợp lệ");
        }
        try {
            Files.createDirectories(targetDir);
            Files.write(targetFile, contentBytes);
            return "withdrawals/" + fileName;
        } catch (IOException e) {
            throw new BusinessException("Không thể lưu tệp minh chứng. Vui lòng thử lại");
        }
    }

    /** Xoá minh chứng portal khi giao dịch rollback (tránh để lại file rác). */
    public void deleteEvidence(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return;
        }
        Path root = uploadRoot();
        Path target = root.resolve(relativePath).normalize();
        if (!target.startsWith(root)) {
            return;
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException ignored) {
            // Không làm ảnh hưởng giao dịch đã rollback/log lỗi dọn dẹp.
        }
    }

    /** Lưu tệp đính kèm cho API withdrawal-attachment, trả đường dẫn tuyệt đối đã chuẩn hóa. */
    public Path saveAttachmentFile(Long requestId, byte[] bytes, String extension) {
        try {
            Path baseDir = uploadRoot().resolve("withdraw-attachments").normalize();
            Files.createDirectories(baseDir);
            String storedName = "withdraw_" + requestId + "_" + UUID.randomUUID() + extension;
            Path targetPath = baseDir.resolve(storedName).normalize();
            if (!targetPath.startsWith(baseDir)) {
                throw new BusinessException(400, "Đường dẫn lưu trữ tệp không hợp lệ.");
            }
            Files.write(targetPath, bytes);
            return targetPath;
        } catch (IOException ioe) {
            throw new BusinessException("Không thể lưu tệp minh chứng: " + ioe.getMessage());
        }
    }

    public String detectRealMimeType(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            return null;
        }
        if (bytes.length >= 5
                && bytes[0] == 0x25 && bytes[1] == 0x50 && bytes[2] == 0x44
                && bytes[3] == 0x46 && bytes[4] == 0x2D) {
            return "application/pdf";
        }
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "image/png";
        }
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        return null;
    }

    public String extensionForMime(String mimeType) {
        return switch (mimeType) {
            case "application/pdf" -> ".pdf";
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            default -> throw new BusinessException(400, "Định dạng MIME không được hỗ trợ.");
        };
    }

    private byte[] readBytes(MultipartFile evidence) {
        try {
            return evidence.getBytes();
        } catch (IOException e) {
            throw new BusinessException("Không thể đọc nội dung tệp minh chứng. Vui lòng thử lại");
        }
    }

    private String extractExtension(String originalName) {
        if (originalName == null) {
            return "";
        }
        int dotIndex = originalName.lastIndexOf('.');
        return dotIndex >= 0 ? originalName.substring(dotIndex).toLowerCase(Locale.ROOT) : "";
    }

    private boolean hasValidEvidenceMagicBytes(byte[] bytes, String extension) {
        String detectedMime = detectRealMimeType(bytes);
        if (detectedMime == null) {
            return false;
        }
        return switch (extension) {
            case ".pdf" -> "application/pdf".equals(detectedMime);
            case ".png" -> "image/png".equals(detectedMime);
            case ".jpg", ".jpeg" -> "image/jpeg".equals(detectedMime);
            default -> false;
        };
    }
}
