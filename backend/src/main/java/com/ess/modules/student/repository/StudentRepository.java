package com.ess.modules.student.repository;

import com.ess.modules.student.entity.Student;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StudentRepository extends JpaRepository<Student, Long> {

    Optional<Student> findByStudentCode(String studentCode);

    List<Student> findByStudentCodeIn(Collection<String> studentCodes);
}
