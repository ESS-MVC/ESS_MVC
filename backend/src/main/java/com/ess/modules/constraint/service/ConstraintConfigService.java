package com.ess.modules.constraint.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.constraint.entity.ConstraintConfig;
import com.ess.modules.constraint.repository.ConstraintConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class ConstraintConfigService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    public static final int MIN_SOFT_WEIGHT = 1;
    public static final int MAX_SOFT_WEIGHT = 10;
    public static final int MAX_DESCRIPTION_LENGTH = 255;
    private static final String HC04_DESCRIPTION =
            "Thi trắc nghiệm: đúng 1 giám thị/phòng, không phân biệt môn đại cương. Các hình thức còn lại: đúng 2 giám thị khác nhau/phòng.";
    private static final String HC07_DESCRIPTION =
            "Tự luận: hai giám thị khác bộ môn. Thực hành/vấn đáp: cả hai thuộc đúng bộ môn phụ trách môn thi (V32).";

    private static final Set<String> ALLOWED_HARD_CODES = Set.of(
            "HC-01", "HC-02", "HC-03", "HC-04", "HC-05", "HC-06", "HC-07", "HC-08", "HC-09",
            "C1_STUDENT_SAME_SLOT", "C2_ROOM_CONFLICT", "C3_TEACHER_CONFLICT",
            "C4_ROOM_CAPACITY", "C5_ROOM_TYPE_MATCH", "C6_INVIGILATOR_COUNT",
            "C7_GENERAL_SUBJECT_SYNC", "C8_MAX_EXAMS_PER_DAY", "C9_MAX_DUTY_PER_TEACHER"
    );

    private static final Set<String> ALLOWED_SOFT_CODES = Set.of(
            "SC-01", "SC-02", "SC-03", "SC-04", "SC-05", "SC-06",
            "S1_SPREAD_EXAM_DAYS", "S2_MINIMIZE_TRAVEL"
    );

    private static final Set<String> CANONICAL_HARD_CODES = Set.of(
            "HC-01", "HC-02", "HC-03", "HC-04", "HC-05", "HC-06", "HC-07", "HC-08", "HC-09"
    );

    private static final Set<String> CANONICAL_SOFT_CODES = Set.of(
            "SC-01", "SC-02", "SC-03", "SC-04", "SC-05", "SC-06"
    );

    private final ConstraintConfigRepository constraintConfigRepository;

    @Transactional(readOnly = true)
    public List<ConstraintDTO> getHardConstraints() {
        List<ConstraintConfig> allHard = constraintConfigRepository.findByIsHardTrueOrderByConstraintCodeAsc();
        boolean hasCanonical = allHard.stream().anyMatch(c -> isCanonicalHardCode(c.getConstraintCode()));
        return allHard.stream()
                .filter(c -> !hasCanonical || isCanonicalHardCode(c.getConstraintCode()))
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean isHardConstraintEnabled(String code) {
        if (code == null || constraintConfigRepository == null) {
            return true;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        if (isCanonicalHardCode(normalized)) {
            return true;
        }
        return constraintConfigRepository.findByConstraintCode(normalized)
                .map(ConstraintConfig::isEnabled)
                .orElse(true);
    }

    @Transactional(readOnly = true)
    public List<ConstraintDTO> getSoftConstraints() {
        List<ConstraintConfig> allSoft = constraintConfigRepository.findByIsHardFalseOrderByConstraintCodeAsc();
        boolean hasCanonical = allSoft.stream().anyMatch(c -> CANONICAL_SOFT_CODES.contains(c.getConstraintCode()));
        var result = new ArrayList<>(allSoft.stream()
                .filter(c -> !hasCanonical || CANONICAL_SOFT_CODES.contains(c.getConstraintCode()))
                .map(this::toDto)
                .toList());
        // A fresh/legacy DB need not have the optional new row: read a default without any write.
        if (result.stream().noneMatch(rule -> "SC-06".equals(rule.getConstraintCode()))) {
            result.add(ConstraintDTO.builder().constraintCode("SC-06").description(DailySubjectLoad.DESCRIPTION)
                    .isHard(false).isEnabled(true).penaltyWeight(DailySubjectLoad.DEFAULT_WEIGHT).build());
        }
        return List.copyOf(result);
    }

    static Map<String, Integer> defaultSoftWeights() {
        return Map.of("SC-01", 10, "SC-02", 8, "SC-03", 6, "SC-04", 7, "SC-05", 5, "SC-06", DailySubjectLoad.DEFAULT_WEIGHT);
    }

    @Transactional(readOnly = true)
    public Map<String, Integer> getSoftWeightsMap() {
        Map<String, Integer> weights = new TreeMap<>(defaultSoftWeights());
        for (ConstraintConfig cfg : constraintConfigRepository.findByIsHardFalseOrderByConstraintCodeAsc()) {
            if (cfg.isEnabled()) {
                weights.put(cfg.getConstraintCode(), cfg.getPenaltyWeight());
            } else {
                weights.put(cfg.getConstraintCode(), 0);
            }
        }
        return weights;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<ConstraintDTO> saveHardConstraints(List<ConstraintDTO> rules) {
        lockSchedulingPolicy();
        if (rules == null || rules.isEmpty()) {
            throw new BusinessException("Danh sách cấu hình ràng buộc cứng không được để trống.");
        }
        List<ConstraintConfig> saved = new ArrayList<>();
        for (ConstraintDTO dto : rules) {
            if (dto == null || dto.getConstraintCode() == null || dto.getConstraintCode().isBlank()) {
                throw new BusinessException("Mã ràng buộc không được để trống.");
            }
            String code = dto.getConstraintCode().trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_HARD_CODES.contains(code)) {
                throw new BusinessException("Mã ràng buộc cứng không hợp lệ: " + code);
            }
            if (!dto.isEnabled()) {
                throw new BusinessException("Không thể tắt ràng buộc cứng bất khả xâm phạm: " + code);
            }
            if (dto.getPenaltyWeight() < 0) {
                throw new BusinessException("Trọng số phạt của ràng buộc " + code + " không được là số âm.");
            }
            String desc = dto.getDescription() != null && !dto.getDescription().isBlank()
                    ? dto.getDescription().trim()
                    : code;
            if (desc.length() > MAX_DESCRIPTION_LENGTH) {
                throw new BusinessException("Mô tả ràng buộc " + code + " không được vượt quá " + MAX_DESCRIPTION_LENGTH + " ký tự.");
            }
            ConstraintConfig entity = constraintConfigRepository.findByConstraintCode(code)
                    .orElseGet(() -> ConstraintConfig.builder()
                            .constraintCode(code)
                            .isHard(true)
                            .build());
            entity.setDescription(desc);
            entity.setHard(true);
            entity.setPenaltyWeight(dto.getPenaltyWeight() > 0 ? dto.getPenaltyWeight() : 100);
            entity.setEnabled(true);
            saved.add(constraintConfigRepository.save(entity));
        }
        return saved.stream().map(this::toDto).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Integer> saveSoftWeights(Map<String, Integer> weights) {
        lockSchedulingPolicy();
        if (weights == null || weights.isEmpty()) {
            throw new BusinessException("Danh sách trọng số ràng buộc mềm không được để trống.");
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : weights.entrySet()) {
            String rawKey = entry.getKey();
            Integer weight = entry.getValue();
            if (rawKey == null || rawKey.isBlank()) {
                throw new BusinessException("Mã ràng buộc mềm không hợp lệ.");
            }
            if (weight == null || weight < MIN_SOFT_WEIGHT || weight > MAX_SOFT_WEIGHT) {
                throw new BusinessException("Trọng số ràng buộc mềm " + rawKey + " phải nằm trong khoảng 1 đến 10.");
            }
            String code = rawKey.trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_SOFT_CODES.contains(code)) {
                throw new BusinessException("Mã ràng buộc mềm không hợp lệ: " + code);
            }
            ConstraintConfig entity = constraintConfigRepository.findByConstraintCode(code)
                    .orElseGet(() -> ConstraintConfig.builder()
                            .constraintCode(code)
                            .description("SC-06".equals(code) ? DailySubjectLoad.DESCRIPTION : "Ràng buộc mềm " + code)
                            .isHard(false)
                            .build());
            entity.setHard(false);
            entity.setPenaltyWeight(weight);
            entity.setEnabled(true);
            constraintConfigRepository.save(entity);
            result.put(code, weight);
        }
        return result;
    }

    private static boolean isCanonicalHardCode(String code) {
        return code != null && CANONICAL_HARD_CODES.contains(code.strip().toUpperCase(Locale.ROOT));
    }

    private ConstraintDTO toDto(ConstraintConfig entity) {
        // Historical admin builds could persist false. Expose the effective setting without
        // rewriting legacy rows, so all readers enforce the same existing mandatory policy.
        boolean enabled = entity.isEnabled() || (entity.isHard() && isCanonicalHardCode(entity.getConstraintCode()));
        return ConstraintDTO.builder()
                .constraintCode(entity.getConstraintCode())
                .description(entity.isHard() && ("HC-04".equalsIgnoreCase(entity.getConstraintCode())
                        || "C6_INVIGILATOR_COUNT".equalsIgnoreCase(entity.getConstraintCode()))
                        ? HC04_DESCRIPTION
                        : entity.isHard() && "HC-07".equalsIgnoreCase(entity.getConstraintCode())
                                ? HC07_DESCRIPTION : !entity.isHard() && "SC-06".equalsIgnoreCase(entity.getConstraintCode()) ? DailySubjectLoad.DESCRIPTION : entity.getDescription())
                .isHard(entity.isHard())
                .penaltyWeight(entity.getPenaltyWeight())
                .isEnabled(enabled)
                .hc07Mode(entity.isHard() && "HC-07".equalsIgnoreCase(entity.getConstraintCode()) ? Hc07DepartmentPolicy.API_MODE : null)
                .build();
    }
}

