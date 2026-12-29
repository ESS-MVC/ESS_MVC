package com.ess.modules.student.service.impl;

import com.ess.common.dto.PageResponse;
import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.student.dto.FlagDetectionSummaryResponse;
import com.ess.modules.student.dto.OverrideFlagRequest;
import com.ess.modules.student.dto.StudentEnrollmentResponse;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.service.StudentFlagDetectionService;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentFlagClassifier.ClassificationResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class StudentFlagDetectionServiceImpl implements StudentFlagDetectionService {
    // This exact C extension must serialize all enrollment mutations with final publication.
    // Field injection preserves legacy direct-constructor unit tests; production injection is required.
    @org.springframework.beans.factory.annotation.Autowired
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService sectionMutationGate;

    private void lockSectionMutation() {
        if (sectionMutationGate != null) sectionMutationGate.lockForMutation();
    }



    private final StudentEnrollmentRepository studentEnrollmentRepository;
    private final StudentFlagClassifier flagClassifier;
    private final StudentMapper studentMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FlagDetectionSummaryResponse detectAndFlagEnrollments(String semesterId) {
        lockSectionMutation();
        List<StudentEnrollment> enrollments = studentEnrollmentRepository.findBySemesterId(semesterId);

        if (enrollments.isEmpty()) {
            return FlagDetectionSummaryResponse.builder()
                    .semesterId(semesterId)
                    .totalProcessed(0)
                    .regularCount(0)
                    .retakeCount(0)
                    .advancedCount(0)
                    .compositeCount(0)
                    .manuallyOverriddenCount(0)
                    .message("Không có dữ liệu đăng ký học phần trong học kỳ " + semesterId)
                    .build();
        }

        Map<EnrollmentType, Long> counts = new EnumMap<>(EnrollmentType.class);
        for (EnrollmentType type : EnrollmentType.values()) {
            counts.put(type, 0L);
        }
        long overriddenCount = 0;

        for (StudentEnrollment enrollment : enrollments) {
            if (Boolean.TRUE.equals(enrollment.getIsManuallyOverridden())) {
                overriddenCount++;
                counts.merge(enrollment.getEnrollmentType(), 1L, Long::sum);
                continue;
            }

            ClassificationResult result = flagClassifier.classifyEnrollment(enrollment);
            enrollment.setEnrollmentType(result.enrollmentType());
            enrollment.setFlagReason(result.flagReason());
            counts.merge(result.enrollmentType(), 1L, Long::sum);
        }

        studentEnrollmentRepository.saveAll(enrollments);

        return FlagDetectionSummaryResponse.builder()
                .semesterId(semesterId)
                .totalProcessed(enrollments.size())
                .regularCount(counts.get(EnrollmentType.REGULAR))
                .retakeCount(counts.get(EnrollmentType.RETAKE))
                .advancedCount(counts.get(EnrollmentType.ADVANCED))
                .compositeCount(counts.get(EnrollmentType.COMPOSITE))
                .manuallyOverriddenCount(overriddenCount)
                .message("Nhận diện và gắn cờ thành công cho học kỳ " + semesterId)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<StudentEnrollmentResponse> getSpecialCases(String semesterId, EnrollmentType type, Pageable pageable) {
        Page<StudentEnrollment> page = (type != null)
                ? studentEnrollmentRepository.findBySemesterIdAndEnrollmentType(semesterId, type, pageable)
                : studentEnrollmentRepository.findBySemesterIdAndEnrollmentTypeNot(semesterId, EnrollmentType.REGULAR, pageable);

        List<StudentEnrollmentResponse> dtoList = page.getContent().stream()
                .map(studentMapper::toEnrollmentResponse)
                .toList();

        return PageResponse.<StudentEnrollmentResponse>builder()
                .items(dtoList)
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StudentEnrollmentResponse overrideFlag(Long enrollmentId, OverrideFlagRequest request) {
        return overrideFlagInternal(enrollmentId, null, request);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StudentEnrollmentResponse overrideFlag(Long enrollmentId, String semesterId, OverrideFlagRequest request) {
        if (semesterId == null || semesterId.isBlank()) {
            throw new BusinessException("Học kỳ không hợp lệ.");
        }
        return overrideFlagInternal(enrollmentId, semesterId.trim(), request);
    }

    private StudentEnrollmentResponse overrideFlagInternal(Long enrollmentId, String semesterId, OverrideFlagRequest request) {
        lockSectionMutation();
        if (request == null || request.getEnrollmentType() == null) {
            throw new BusinessException("Loại cờ đăng ký không được để trống");
        }

        StudentEnrollment enrollment = studentEnrollmentRepository.findById(enrollmentId)
                .orElseThrow(() -> new BusinessException("Không tìm thấy bản ghi đăng ký học phần với ID: " + enrollmentId));

        if (semesterId != null && (enrollment.getSemesterId() == null
                || !semesterId.equalsIgnoreCase(enrollment.getSemesterId().trim()))) {
            throw new BusinessException(409, "Bản ghi đăng ký không thuộc học kỳ đã chọn.");
        }

        enrollment.setEnrollmentType(request.getEnrollmentType());
        enrollment.setFlagReason(request.getReason());
        enrollment.setIsManuallyOverridden(true);

        StudentEnrollment saved = studentEnrollmentRepository.save(enrollment);
        return studentMapper.toEnrollmentResponse(saved);
    }
}
