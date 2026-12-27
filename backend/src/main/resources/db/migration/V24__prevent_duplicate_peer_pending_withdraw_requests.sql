-- ESS-56: Mở rộng pending_key sang cả PENDING_PEER để chặn gửi trùng đơn đổi ca đang chờ
-- giảng viên thay thế xác nhận (V22 chỉ áp dụng cho PENDING).
-- Dữ liệu cũ: các đơn PENDING có proposed_substitute_id nhưng chưa có peer_confirmed_at
-- được giữ nguyên trạng thái PENDING để Khảo thí tiếp tục phê duyệt (không bị chặn bởi V24).
ALTER TABLE withdraw_requests
    DROP INDEX uk_withdraw_pending;

ALTER TABLE withdraw_requests
    DROP COLUMN pending_key;

ALTER TABLE withdraw_requests
    ADD COLUMN pending_key VARCHAR(64)
        GENERATED ALWAYS AS (
            CASE
                WHEN status IN ('PENDING', 'PENDING_PEER')
                    THEN CONCAT(teacher_id, ':', session_id)
                ELSE NULL
            END
        ) VIRTUAL;

ALTER TABLE withdraw_requests
    ADD UNIQUE KEY uk_withdraw_pending (pending_key);
