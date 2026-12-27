-- V19: ESS-57 - Bổ sung cột ngày sinh cho bảng student_registrations để sắp xếp tie-break [Tên -> Họ & Đệm -> Ngày sinh -> MSSV]
ALTER TABLE student_registrations
    ADD COLUMN date_of_birth DATE NULL AFTER full_name;

