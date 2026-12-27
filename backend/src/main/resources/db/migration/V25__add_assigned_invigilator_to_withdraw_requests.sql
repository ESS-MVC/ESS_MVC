-- ESS-56: Tách giảng viên đề xuất đổi chéo khỏi giảng viên thực tế được Khảo thí phân công thay thế.
ALTER TABLE withdraw_requests
    ADD COLUMN assigned_invigilator_id BIGINT NULL;
