-- ==============================================================================
-- FLYWAY MIGRATION V2: SEED INITIAL DATA
-- Hệ thống: Exam Scheduling System (ESS)
-- DBMS: MySQL 8.0+ / MariaDB 10.4+
-- Description: Dữ liệu mẫu chuẩn hóa phục vụ kiểm thử và vận hành hệ thống
-- ==============================================================================

SET FOREIGN_KEY_CHECKS = 0;

-- Seed danh mục phòng thi ĐH Quy Nhơn
INSERT INTO `rooms` (`id`, `room_code`, `capacity`, `room_type`, `building`, `floor`) VALUES
(1, 'A1.101', 25, 'STANDARD', 'Giảng đường A1', 1),
(2, 'A2.110', 25, 'STANDARD', 'Giảng đường A2', 1),
(3, '4T.201', 50, 'COMPUTER_ROOM', 'Nhà 4 tầng (4T)', 2),
(4, '4T.301', 50, 'COMPUTER_ROOM', 'Nhà 4 tầng (4T)', 3),
(5, 'A8.101', 140, 'AUDITORIUM', 'Giảng đường A8', 1),
(6, 'A6.201', 40, 'LAB', 'Khu thực hành A6', 2),
(7, 'A3.102', 25, 'STANDARD', 'Giảng đường A3', 1),
(8, 'A4.101', 100, 'LAB', 'Giảng đường A4', 1),
(9, 'A5.101', 25, 'LAB', 'Giảng đường A5', 1),
(10, 'A7.201', 25, 'LAB', 'Khu thực hành A7', 2)
ON DUPLICATE KEY UPDATE `capacity` = VALUES(`capacity`), `room_type` = VALUES(`room_type`);

-- ------------------------------------------------------------------------------
-- 2. SEED MÔN THI / HỌC PHẦN (subjects)
-- ------------------------------------------------------------------------------
INSERT INTO `subjects` (`id`, `subject_code`, `subject_name`, `is_general`, `default_duration`) VALUES
(1, 'MATH101', 'Giải tích 1', TRUE, 90),
(2, 'MATH102', 'Đại số tuyến tính', TRUE, 90),
(3, 'IT001', 'Nhập môn lập trình', FALSE, 120),
(4, 'IT002', 'Cấu trúc dữ liệu & Giải thuật', FALSE, 90),
(5, 'CS201', 'Cơ sở dữ liệu & SQL', FALSE, 90),
(6, 'ENG101', 'Tiếng Anh chuyên ngành CNTT', TRUE, 60)
ON DUPLICATE KEY UPDATE `subject_name` = VALUES(`subject_name`);

-- ------------------------------------------------------------------------------
-- 3. SEED CÁN BỘ COI THI (invigilators)
-- ------------------------------------------------------------------------------
INSERT INTO `invigilators` (`id`, `teacher_code`, `full_name`, `email`, `phone`, `max_duty_slots`, `faculty_id`) VALUES
(1, 'GV001', 'Nguyễn Văn Hùng', 'hung.nv@university.edu.vn', '0901234567', 8, 1),
(2, 'GV002', 'Trần Thị Thu Thảo', 'thao.ttt@university.edu.vn', '0912345678', 8, 1),
(3, 'GV003', 'Lê Hoàng Nam', 'nam.lh@university.edu.vn', '0923456789', 6, 2),
(4, 'GV004', 'Phạm Minh Đức', 'duc.pm@university.edu.vn', '0934567890', 8, 2),
(5, 'GV005', 'Võ Thị Kim Oanh', 'oanh.vtk@university.edu.vn', '0945678901', 6, 1),
(6, 'GV006', 'Đặng Quốc Bảo', 'bao.dq@university.edu.vn', '0956789012', 10, 3),
(7, 'GV007', 'Hoàng Gia Huy', 'huy.hg@university.edu.vn', '0967890123', 8, 3),
(8, 'GV008', 'Bùi Mỹ Linh', 'linh.bm@university.edu.vn', '0978901234', 6, 1)
ON DUPLICATE KEY UPDATE `full_name` = VALUES(`full_name`);

-- ------------------------------------------------------------------------------
-- 4. SEED ĐỢT LỊCH THI TỔNG THỂ (exam_schedules)
-- ------------------------------------------------------------------------------
INSERT INTO `exam_schedules` (`id`, `academic_term`, `status`, `fitness_score`, `is_locked`, `start_date`, `end_date`, `approved_by`, `approved_at`) VALUES
(1, 'HK1_2026-2027', 'APPROVED', 98.65, FALSE, '2026-12-01', '2026-12-15', 'Trưởng Ban Khảo Thí', '2026-11-20 14:30:00')
ON DUPLICATE KEY UPDATE `status` = VALUES(`status`);

-- ------------------------------------------------------------------------------
-- 5. SEED CA THI (exam_sessions)
-- ------------------------------------------------------------------------------
INSERT INTO `exam_sessions` (`id`, `exam_schedule_id`, `room_id`, `subject_id`, `exam_date`, `time_slot`, `duration_minutes`, `status`) VALUES
(1, 1, 1, 1, '2026-12-01', 1, 90, 'SCHEDULED'), -- Giải tích 1 @ A1-101 (Slot 1: 07h30)
(2, 1, 2, 2, '2026-12-01', 1, 90, 'SCHEDULED'), -- Đại số @ A1-202 (Slot 1: 07h30)
(3, 1, 3, 3, '2026-12-01', 3, 120, 'SCHEDULED'), -- Lập trình @ B2-301 (Slot 3: 13h30)
(4, 1, 5, 5, '2026-12-02', 2, 90, 'SCHEDULED'), -- CSDL @ C3-H1 (Slot 2: 09h30)
(5, 1, 4, 4, '2026-12-03', 1, 90, 'SCHEDULED')  -- CTDL @ B2-302 (Slot 1: 07h30)
ON DUPLICATE KEY UPDATE `status` = VALUES(`status`);

-- ------------------------------------------------------------------------------
-- 6. SEED PHÂN CÔNG GIÁM THỊ COI THI (session_invigilators - 2 GV / ca)
-- ------------------------------------------------------------------------------
INSERT INTO `session_invigilators` (`session_id`, `invigilator_id`, `duty_role`, `is_confirmed`) VALUES
(1, 1, 'MAIN_INVIGILATOR', TRUE),       -- Thầy Hùng (GT 1)
(1, 2, 'ASSISTANT_INVIGILATOR', TRUE),  -- Cô Thảo (GT 2)
(2, 3, 'MAIN_INVIGILATOR', TRUE),       -- Thầy Nam (GT 1)
(2, 4, 'ASSISTANT_INVIGILATOR', FALSE), -- Thầy Đức (GT 2)
(3, 5, 'MAIN_INVIGILATOR', TRUE),       -- Cô Oanh (GT 1)
(3, 6, 'ASSISTANT_INVIGILATOR', TRUE),  -- Thầy Bảo (GT 2)
(4, 7, 'MAIN_INVIGILATOR', TRUE),       -- Thầy Huy (GT 1)
(4, 8, 'ASSISTANT_INVIGILATOR', TRUE),  -- Cô Linh (GT 2)
(5, 1, 'MAIN_INVIGILATOR', TRUE),       -- Thầy Hùng (GT 1)
(5, 3, 'ASSISTANT_INVIGILATOR', FALSE)  -- Thầy Nam (GT 2)
ON DUPLICATE KEY UPDATE `duty_role` = VALUES(`duty_role`);

-- ------------------------------------------------------------------------------
-- 7. SEED DANH SÁCH THÍ SINH (student_registrations)
-- ------------------------------------------------------------------------------
INSERT INTO `student_registrations` (`id`, `exam_session_id`, `mssv`, `full_name`, `sbd`, `seat_number`, `is_attended`) VALUES
-- Ca thi 1 (Giải tích 1)
(1, 1, '22110001', 'Nguyễn Anh Tuấn', 'SBD-001', 1, FALSE),
(2, 1, '22110002', 'Trần Bảo Ngọc', 'SBD-002', 2, FALSE),
(3, 1, '22110003', 'Lê Cẩm Tú', 'SBD-003', 3, FALSE),
(4, 1, '22110004', 'Phạm Đình Duy', 'SBD-004', 4, FALSE),
(5, 1, '22110005', 'Vũ Đức Thịnh', 'SBD-005', 5, FALSE),
(6, 1, '22110006', 'Đoàn Gia Bảo', 'SBD-006', 6, FALSE),
(7, 1, '22110007', 'Hoàng Hải Yến', 'SBD-007', 7, FALSE),
(8, 1, '22110008', 'Ngô Khánh Linh', 'SBD-008', 8, FALSE),

-- Ca thi 2 (Đại số tuyến tính)
(9, 2, '22110009', 'Đỗ Minh Quân', 'SBD-001', 1, FALSE),
(10, 2, '22110010', 'Bùi Nhật Minh', 'SBD-002', 2, FALSE),
(11, 2, '22110011', 'Lý Phương Thảo', 'SBD-003', 3, FALSE),
(12, 2, '22110012', 'Trịnh Quốc Thái', 'SBD-004', 4, FALSE),

-- Ca thi 3 (Nhập môn lập trình)
(13, 3, '22110001', 'Nguyễn Anh Tuấn', 'SBD-001', 1, FALSE),
(14, 3, '22110002', 'Trần Bảo Ngọc', 'SBD-002', 2, FALSE),
(15, 3, '22110005', 'Vũ Đức Thịnh', 'SBD-003', 3, FALSE),
(16, 3, '22110013', 'Hồ Tấn Tài', 'SBD-004', 4, FALSE),

-- Ca thi 4 (Cơ sở dữ liệu)
(17, 4, '22110003', 'Lê Cẩm Tú', 'SBD-001', 1, FALSE),
(18, 4, '22110004', 'Phạm Đình Duy', 'SBD-002', 2, FALSE),
(19, 4, '22110007', 'Hoàng Hải Yến', 'SBD-003', 3, FALSE),
(20, 4, '22110008', 'Ngô Khánh Linh', 'SBD-004', 4, FALSE),
(21, 4, '22110009', 'Đỗ Minh Quân', 'SBD-005', 5, FALSE),
(22, 4, '22110010', 'Bùi Nhật Minh', 'SBD-006', 6, FALSE)
ON DUPLICATE KEY UPDATE `full_name` = VALUES(`full_name`);

-- ------------------------------------------------------------------------------
-- 8. SEED CẤU HÌNH 9 RÀNG BUỘC CỨNG & RÀNG BUỘC MỀM (constraint_configs)
-- ------------------------------------------------------------------------------
INSERT INTO `constraint_configs` (`id`, `constraint_code`, `description`, `is_hard`, `penalty_weight`, `is_enabled`) VALUES
(1, 'C1_STUDENT_SAME_SLOT', 'Một sinh viên không thể thi 2 môn trong cùng một ca thi', TRUE, 1000, TRUE),
(2, 'C2_ROOM_CONFLICT', 'Một phòng thi không thể tổ chức nhiều hơn 1 ca thi trong cùng thời điểm', TRUE, 1000, TRUE),
(3, 'C3_TEACHER_CONFLICT', 'Một giảng viên không thể coi thi 2 phòng trong cùng một ca thi', TRUE, 1000, TRUE),
(4, 'C4_ROOM_CAPACITY', 'Số lượng thí sinh không vượt quá sức chứa tối đa của phòng thi', TRUE, 800, TRUE),
(5, 'C5_ROOM_TYPE_MATCH', 'Môn thi thực hành phải được xếp vào phòng máy tính (COMPUTER_ROOM/LAB)', TRUE, 900, TRUE),
(6, 'C6_INVIGILATOR_COUNT', 'Mỗi phòng thi phải được bố trí đúng 2 cán bộ coi thi', TRUE, 700, TRUE),
(7, 'C7_GENERAL_SUBJECT_SYNC', 'Các lớp của môn đại cương phải thi cùng ca và cùng đề thi', TRUE, 600, TRUE),
(8, 'C8_MAX_EXAMS_PER_DAY', 'Sinh viên không được thi quá 2 môn trong cùng 1 ngày', TRUE, 500, TRUE),
(9, 'C9_MAX_DUTY_PER_TEACHER', 'Giảng viên không vượt quá số ca coi thi tối đa được giao', TRUE, 400, TRUE),
(10, 'S1_SPREAD_EXAM_DAYS', 'Phân bố khoảng cách giữa các môn thi cho sinh viên tối thiểu 1-2 ngày', FALSE, 50, TRUE),
(11, 'S2_MINIMIZE_TRAVEL', 'Hạn chế giảng viên phải di chuyển giữa các tòa nhà trong cùng ngày', FALSE, 30, TRUE)
ON DUPLICATE KEY UPDATE `description` = VALUES(`description`);

-- ------------------------------------------------------------------------------
-- 9. SEED ĐƠN XIN RÚT CA COI THI (withdraw_requests)
-- ------------------------------------------------------------------------------
INSERT INTO `withdraw_requests` (`id`, `teacher_id`, `session_id`, `proposed_substitute_id`, `reason`, `status`, `reviewed_by`, `review_note`) VALUES
(1, 4, 2, 7, 'Bận lịch bảo vệ đề tài NCKH cấp Bộ vào sáng ngày 01/12', 'PENDING', NULL, NULL)
ON DUPLICATE KEY UPDATE `status` = VALUES(`status`);

-- ------------------------------------------------------------------------------
-- 10. SEED VAI TRÒ NGƯỜI DÙNG (roles)
-- ------------------------------------------------------------------------------
INSERT INTO `roles` (`id`, `role_name`) VALUES
(1, 'ROLE_ADMIN'),
(2, 'ROLE_EXAM_OFFICER'),
(3, 'ROLE_TEACHER'),
(4, 'ROLE_STUDENT')
ON DUPLICATE KEY UPDATE `role_name` = VALUES(`role_name`);

-- ------------------------------------------------------------------------------
-- 11. SEED TÀI KHOẢN NGƯỜI DÙNG (users - Mật khẩu mẫu: 123456)
-- ------------------------------------------------------------------------------
INSERT INTO `users` (`id`, `username`, `password_hash`, `full_name`, `email`, `role_id`) VALUES
(1, 'admin', '$2a$10$Nv4ZZtMqxIF9o61aFkm1Ce8tC2fGUyYuMVRTnlRPIhXYE1tN6OyUe', 'Quản trị viên Hệ thống', 'admin@qnu.edu.vn', 1),
(2, 'khaothi', '$2a$10$Nv4ZZtMqxIF9o61aFkm1Ce8tC2fGUyYuMVRTnlRPIhXYE1tN6OyUe', 'Cán bộ Khảo thí', 'khaothi@qnu.edu.vn', 2),
(3, 'GV001', '$2a$10$Nv4ZZtMqxIF9o61aFkm1Ce8tC2fGUyYuMVRTnlRPIhXYE1tN6OyUe', 'Nguyễn Văn Hùng', 'hung.nv@qnu.edu.vn', 3),
(4, '22110001', '$2a$10$Nv4ZZtMqxIF9o61aFkm1Ce8tC2fGUyYuMVRTnlRPIhXYE1tN6OyUe', 'Nguyễn Anh Tuấn', '22110001@qnu.edu.vn', 4)
ON DUPLICATE KEY UPDATE `full_name` = VALUES(`full_name`);

SET FOREIGN_KEY_CHECKS = 1;

