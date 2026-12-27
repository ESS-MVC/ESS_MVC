-- ESS_MVC independent Design C additive migration; no legacy backfill.

-- Staged only: combine with unified V33 after baseline verification. No destructive backfill.
CREATE TABLE course_sections (
  id BIGINT NOT NULL AUTO_INCREMENT,
  term_code VARCHAR(20) NOT NULL,
  subject_id BIGINT NOT NULL,
  course_class_code VARCHAR(50) NOT NULL,
  organizing_faculty_id BIGINT NOT NULL,
  teaching_revision INT UNSIGNED NOT NULL DEFAULT 1,
  active BOOLEAN NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  UNIQUE KEY uk_course_section_scope (term_code, subject_id, organizing_faculty_id, course_class_code),
  KEY idx_course_sections_subject (subject_id),
  KEY idx_course_sections_faculty (organizing_faculty_id),
  CONSTRAINT fk_course_sections_subject FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE RESTRICT,
  CONSTRAINT fk_course_sections_faculty FOREIGN KEY (organizing_faculty_id) REFERENCES faculties(id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE course_teaching_assignments (
  section_id BIGINT NOT NULL,
  invigilator_id BIGINT NOT NULL,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY(section_id, invigilator_id),
  KEY idx_course_teaching_invigilator(invigilator_id, section_id),
  CONSTRAINT fk_course_teaching_section FOREIGN KEY (section_id) REFERENCES course_sections(id) ON DELETE RESTRICT,
  CONSTRAINT fk_course_teaching_invigilator FOREIGN KEY (invigilator_id) REFERENCES invigilators(id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE students ADD COLUMN program_code VARCHAR(30) NULL, ADD COLUMN track_code VARCHAR(30) NULL;
ALTER TABLE student_enrollments ADD COLUMN course_section_id BIGINT NULL,
  ADD KEY idx_enrollment_course_section(course_section_id),
  ADD CONSTRAINT fk_enrollment_course_section FOREIGN KEY (course_section_id) REFERENCES course_sections(id) ON DELETE RESTRICT;


-- Staged additive migration fragment; append ONCE to the approved Design C V33 migration.
CREATE TABLE schedule_time_blocks (
    id BIGINT NOT NULL AUTO_INCREMENT,
    faculty_id BIGINT NULL,
    room_id BIGINT NULL,
    invigilator_id BIGINT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    created_by_user_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    cleared_by_user_id BIGINT NULL,
    cleared_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_time_block_faculty FOREIGN KEY (faculty_id) REFERENCES faculties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_time_block_room FOREIGN KEY (room_id) REFERENCES rooms(id) ON DELETE RESTRICT,
    CONSTRAINT fk_time_block_teacher FOREIGN KEY (invigilator_id) REFERENCES invigilators(id) ON DELETE RESTRICT,
    CONSTRAINT fk_time_block_creator FOREIGN KEY (created_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_time_block_clearer FOREIGN KEY (cleared_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT chk_time_block_interval CHECK (starts_at < ends_at),
    CONSTRAINT chk_time_block_target CHECK ((faculty_id IS NOT NULL) + (room_id IS NOT NULL) + (invigilator_id IS NOT NULL) <= 1),
    CONSTRAINT chk_time_block_clear CHECK ((cleared_by_user_id IS NULL AND cleared_at IS NULL)
        OR (cleared_by_user_id IS NOT NULL AND cleared_at IS NOT NULL AND cleared_at >= created_at)),
    INDEX ix_time_block_active (cleared_at, starts_at, ends_at),
    INDEX ix_time_block_faculty (faculty_id, cleared_at, starts_at, ends_at),
    INDEX ix_time_block_room (room_id, cleared_at, starts_at, ends_at),
    INDEX ix_time_block_teacher (invigilator_id, cleared_at, starts_at, ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;


-- Design C stage only; concatenate after course_sections DDL in the approved additive V33 migration.
-- Keep V32/base data unchanged; no backfill/guessing of historic scope or teachers.
ALTER TABLE exam_schedules
    ADD COLUMN organizing_faculty_id BIGINT NULL,
    ADD COLUMN policy_version INT UNSIGNED NOT NULL DEFAULT 1,
    ADD CONSTRAINT fk_exam_schedule_organizer FOREIGN KEY (organizing_faculty_id) REFERENCES faculties(id) ON DELETE RESTRICT;

ALTER TABLE exam_sessions
    ADD COLUMN course_section_id BIGINT NULL,
    ADD COLUMN direct_teacher_id_snapshot BIGINT NULL,
    ADD COLUMN responsible_department_id_snapshot BIGINT NULL,
    ADD COLUMN teaching_revision_snapshot INT UNSIGNED NULL,
    ADD COLUMN organizing_faculty_id_snapshot BIGINT NULL,
    ADD CONSTRAINT fk_exam_session_section FOREIGN KEY (course_section_id) REFERENCES course_sections(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_exam_session_direct_teacher FOREIGN KEY (direct_teacher_id_snapshot) REFERENCES invigilators(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_exam_session_organizer FOREIGN KEY (organizing_faculty_id_snapshot) REFERENCES faculties(id) ON DELETE RESTRICT;



-- DESIGN C staged DDL fragment; NOT an active Flyway migration.
CREATE TABLE co_invigilation_proposals (
 id BIGINT NOT NULL AUTO_INCREMENT,
 exam_session_id BIGINT NOT NULL,
 requested_by_invigilator_id BIGINT NOT NULL,
 proposed_invigilator_id BIGINT NOT NULL,
 session_state_hash CHAR(64) NOT NULL,
 status VARCHAR(24) NOT NULL,
 reason VARCHAR(500) NOT NULL,
 peer_confirmed_at DATETIME(6) NULL,
 reviewed_by_user_id BIGINT NULL,
 reviewed_at DATETIME(6) NULL,
 applied_at DATETIME(6) NULL,
 created_at DATETIME(6) NOT NULL,
 decision_note VARCHAR(500) NULL,
 PRIMARY KEY (id),
 CONSTRAINT fk_co_prop_session FOREIGN KEY (exam_session_id) REFERENCES exam_sessions(id) ON DELETE RESTRICT,
 CONSTRAINT fk_co_prop_requester FOREIGN KEY (requested_by_invigilator_id) REFERENCES invigilators(id) ON DELETE RESTRICT,
 CONSTRAINT fk_co_prop_nominee FOREIGN KEY (proposed_invigilator_id) REFERENCES invigilators(id) ON DELETE RESTRICT,
 CONSTRAINT fk_co_prop_reviewer FOREIGN KEY (reviewed_by_user_id) REFERENCES users(id) ON DELETE RESTRICT,
 CONSTRAINT chk_co_prop_distinct CHECK (requested_by_invigilator_id <> proposed_invigilator_id),
 CONSTRAINT chk_co_prop_status CHECK (status IN ('PENDING_PEER','PENDING_OFFICER','APPLIED','REJECTED','CANCELLED','STALE')),
 INDEX ix_co_prop_session_status (exam_session_id,status),
 INDEX ix_co_prop_nominee_status (proposed_invigilator_id,status),
 INDEX ix_co_prop_requester_created (requested_by_invigilator_id,created_at),
 INDEX ix_co_prop_reviewer (reviewed_by_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
