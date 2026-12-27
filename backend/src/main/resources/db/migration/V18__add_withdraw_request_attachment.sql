-- V18: ESS-58 - Lưu thông tin tệp minh chứng đính kèm (PDF/PNG/JPG) cho đơn xin đổi ca coi thi
ALTER TABLE withdraw_requests
    ADD COLUMN attachment_path VARCHAR(500) NULL AFTER review_note,
    ADD COLUMN attachment_name VARCHAR(255) NULL AFTER attachment_path,
    ADD COLUMN attachment_mime_type VARCHAR(100) NULL AFTER attachment_name;

