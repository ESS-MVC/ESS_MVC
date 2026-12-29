package com.ess.modules.lecturer.repository;

import com.ess.modules.lecturer.entity.LecturerBusyTime;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface LecturerBusyTimeRepository extends JpaRepository<LecturerBusyTime, Long> {

    boolean existsByTeacherIdAndBusyDateAndBusySlot(Long teacherId, LocalDate busyDate, int busySlot);

    List<LecturerBusyTime> findByTeacherIdOrderByBusyDateAscBusySlotAsc(Long teacherId);

    Optional<LecturerBusyTime> findByIdAndTeacherId(Long id, Long teacherId);

    List<LecturerBusyTime> findByBusyDateBetween(LocalDate start, LocalDate end);
}
