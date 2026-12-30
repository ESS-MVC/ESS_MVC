package com.ess.modules.room.service;

import com.ess.common.dto.ErrorDetail;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.RoomType;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.common.util.StrictExcelHelper;
import com.ess.common.util.CampusCatalogPolicy;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ss.usermodel.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class RoomService {
    // Shared Design C scheduling policy lock. Lazy proxy avoids the timeframe-service cycle.
    // Spring injection is required; null is only possible in a plain constructor-based test.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.constraint.timeblock.ScheduleTimeBlockService schedulingPolicyGate;

    private void lockSchedulingPolicy() {
        if (schedulingPolicyGate != null) schedulingPolicyGate.lockForMutation();
    }


    private static final int MAX_PAGE_SIZE = 100;
    private static final Sort BY_ROOM_CODE = Sort.by("roomCode").ascending();
    private static final String ACTIVE_COLUMN = "Đang hoạt động";
    private static final List<String> EXPORT_HEADERS =
            List.of("Mã phòng", "Sức chứa", "Loại phòng", "Tòa nhà", "Tầng", ACTIVE_COLUMN);

    private final RoomRepository roomRepository;
    private final RoomValidator roomValidator;

    public List<RoomDTO> getAllRooms() {
        return roomRepository.findAll().stream().map(this::mapToDTO).toList();
    }

    /** Danh sách có phân trang, lọc theo tòa nhà / loại phòng (tham số null thì bỏ qua). */
    @Transactional(readOnly = true)
    public PageResponse<RoomDTO> searchRooms(String building, RoomType roomType, int page, int size) {
        return searchRooms(building, roomType, null, page, size);
    }

    @Transactional(readOnly = true)
    public PageResponse<RoomDTO> searchRooms(String building, RoomType roomType, String keyword, int page, int size) {
        PageRequest pageable = PageRequest.of(
                Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE), BY_ROOM_CODE);
        Page<RoomDTO> result = roomRepository
                .findAll(buildSpecification(building, roomType, keyword), pageable)
                .map(this::mapToDTO);
        return PageResponse.<RoomDTO>builder()
                .items(result.getContent())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    /** Danh sách KHÔNG phân trang, cùng bộ lọc (client không truyền page/size thì nhận mảng). */
    @Transactional(readOnly = true)
    public List<RoomDTO> searchAllRooms(String building, RoomType roomType) {
        return roomRepository.findAll(buildSpecification(building, roomType), BY_ROOM_CODE)
                .stream().map(this::mapToDTO).toList();
    }

    public RoomDTO getRoomById(Long id) {
        Room room = roomRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phòng thi với ID: " + id));
        return mapToDTO(room);
    }

    @Transactional
    public RoomDTO createRoom(RoomDTO dto) {
        lockSchedulingPolicy();
        roomValidator.validateRoomCapacity(dto);
        String roomCode = dto.getRoomCode().trim().toUpperCase(Locale.ROOT);

        if (roomRepository.existsByRoomCode(roomCode)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Mã phòng '" + roomCode + "' đã tồn tại");
        }

        RoomType type = dto.getRoomType() != null ? dto.getRoomType() : RoomType.STANDARD;
        if (!CampusCatalogPolicy.validNewRoomType(type)) {
            throw new BusinessException(CampusCatalogPolicy.ROOM_TYPE_ERROR);
        }
        Room room = Room.builder()
                .roomCode(roomCode)
                .capacity(dto.getCapacity())
                .roomType(type.name())
                .building(dto.getBuilding() != null ? dto.getBuilding().trim() : "A")
                .floor(dto.getFloor() != null ? dto.getFloor() : 1)
                .isActive(dto.getIsActive() != null ? dto.getIsActive() : true)
                .build();

        Room saved = roomRepository.save(room);
        log.info("Tạo mới thành công phòng thi: {}", saved.getRoomCode());
        return mapToDTO(saved);
    }

    @Transactional
    public RoomDTO updateRoom(Long id, RoomDTO dto) {
        lockSchedulingPolicy();
        roomValidator.validateRoomCapacity(dto);

        Room room = roomRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phòng thi với ID: " + id));

        String roomCode = dto.getRoomCode().trim().toUpperCase(Locale.ROOT);
        if (!roomCode.equalsIgnoreCase(room.getRoomCode())) {
            roomRepository.findByRoomCode(roomCode)
                    .filter(existingRoom -> !existingRoom.getId().equals(room.getId()))
                    .ifPresent(existingRoom -> {
                        throw new BusinessException(HttpStatus.CONFLICT.value(),
                                "Mã phòng '" + roomCode + "' đã tồn tại");
                    });
        }

        if (dto.getRoomType() != null
                && !CampusCatalogPolicy.validRoomTypeChange(room.getRoomType(), dto.getRoomType().name())) {
            throw new BusinessException(CampusCatalogPolicy.ROOM_TYPE_ERROR);
        }
        room.setRoomCode(roomCode);
        room.setCapacity(dto.getCapacity());
        if (dto.getRoomType() != null) {
            room.setRoomType(dto.getRoomType().name());
        }
        if (dto.getBuilding() != null) {
            room.setBuilding(dto.getBuilding().trim());
        }
        if (dto.getFloor() != null) {
            room.setFloor(dto.getFloor());
        }
        if (dto.getIsActive() != null) {
            room.setActive(dto.getIsActive());
        }

        return mapToDTO(roomRepository.save(room));
    }

    @Transactional
    public void deleteRoom(Long id) {
        lockSchedulingPolicy();
        if (!roomRepository.existsById(id)) {
            throw new ResourceNotFoundException("Không tìm thấy phòng thi với ID: " + id);
        }
        roomRepository.deleteById(id);
    }

    @Transactional(readOnly = true)
    public byte[] exportRoomsExcel(String building, RoomType roomType) {
        List<List<String>> rows = searchAllRooms(building, roomType).stream()
                .map(room -> List.of(room.getRoomCode(), room.getCapacity().toString(), room.getRoomType().name(),
                        room.getBuilding() == null ? "" : room.getBuilding(), room.getFloor().toString(),
                        Boolean.TRUE.equals(room.getIsActive()) ? "TRUE" : "FALSE"))
                .toList();
        return StrictExcelHelper.buildWorkbookBytes("PhongThi", EXPORT_HEADERS, rows);
    }

    @Transactional(rollbackFor = Exception.class)
    public int importRoomsExcel(MultipartFile file) {
        lockSchedulingPolicy();
        RoomWorkbookPlan plan = parseRoomsExcel(file);
        if (!plan.validation().issues().isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Dữ liệu Excel không hợp lệ tại " + plan.validation().failedRows() + " dòng", plan.validation().errors());
        }
        List<Room> roomsToSave = plan.rows().stream().map(RoomWorkbookRow::entity).toList();
        if (!roomsToSave.isEmpty()) roomRepository.saveAll(roomsToSave);
        return roomsToSave.size();
    }

    @Transactional(readOnly = true)
    public WorkbookValidation previewRoomsExcel(MultipartFile file) {
        return parseRoomsExcel(file).validation();
    }

    private record RoomWorkbookRow(String code, int capacity, RoomType type, String building, int floor, boolean active) {
        Room entity() {
            return Room.builder().roomCode(code).capacity(capacity).roomType(type.name())
                    .building(building).floor(floor).isActive(active).build();
        }
    }
    private record RoomWorkbookPlan(List<RoomWorkbookRow> rows, WorkbookValidation validation) {
        RoomWorkbookPlan { rows = List.copyOf(rows); }
    }

    private RoomWorkbookPlan parseRoomsExcel(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("Tệp Excel tải lên rỗng");
        }

        List<RoomWorkbookRow> roomsToSave = new ArrayList<>();
        List<ErrorDetail> errors = new ArrayList<>();
        Map<String,Integer> columns = new LinkedHashMap<>();
        columns.put("roomCode",0); columns.put("capacity",1); columns.put("roomType",2);
        columns.put("building",3); columns.put("floor",4);
        int totalRows = 0;
        try (InputStream is = file.getInputStream();
             Workbook workbook = WorkbookFactory.create(is)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new BusinessException("Tệp Excel không có trang tính");
            }

            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Set<String> importedRoomCodes = new HashSet<>();
            Row header = sheet.getRow(0);
            boolean includesActive = header != null && ACTIVE_COLUMN.equalsIgnoreCase(
                    getCellValue(header, 5, formatter, evaluator));
            if (includesActive) columns.put("isActive",5);

            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;

                String code = getCellValue(row, 0, formatter, evaluator);
                String capacityValue = getCellValue(row, 1, formatter, evaluator);
                String roomTypeValue = getCellValue(row, 2, formatter, evaluator);
                String building = getCellValue(row, 3, formatter, evaluator);
                String floorValue = getCellValue(row, 4, formatter, evaluator);
                String activeValue = includesActive ? getCellValue(row, 5, formatter, evaluator) : "";
                if (code.isBlank() && capacityValue.isBlank() && roomTypeValue.isBlank()
                        && building.isBlank() && floorValue.isBlank() && activeValue.isBlank()) {
                    continue;
                }
                totalRows++;

                int rowErrorCount = errors.size();
                int excelRow = r + 1; // số dòng hiển thị trong Excel (bắt đầu từ 1)
                String normalizedCode = code.toUpperCase(Locale.ROOT);
                if (code.isBlank()) {
                    addImportError(errors, excelRow, "roomCode", code, "không được để trống");
                } else if (code.length() > 50) {
                    addImportError(errors, excelRow, "roomCode", code, "không được vượt quá 50 ký tự");
                } else if (!importedRoomCodes.add(normalizedCode)) {
                    addImportError(errors, excelRow, "roomCode", code, "bị trùng trong tệp");
                } else if (roomRepository.existsByRoomCode(normalizedCode)) {
                    addImportError(errors, excelRow, "roomCode", code, "đã tồn tại trong hệ thống");
                }

                Integer capacity = parseInteger(capacityValue);
                if (capacity == null) {
                    addImportError(errors, excelRow, "capacity", capacityValue, "phải là số nguyên");
                } else if (capacity <= 0) {
                    addImportError(errors, excelRow, "capacity", capacityValue, "phải lớn hơn 0");
                } else if (capacity > 500) {
                    addImportError(errors, excelRow, "capacity", capacityValue, "không được vượt quá 500 chỗ");
                }

                RoomType roomType = parseRoomType(roomTypeValue);
                if (roomType == null) {
                    addImportError(errors, excelRow, "roomType", roomTypeValue, "không hợp lệ");
                }

                if (roomType != null && !CampusCatalogPolicy.validNewRoomType(roomType)) {
                    addImportError(errors, excelRow, "roomType", roomTypeValue, CampusCatalogPolicy.ROOM_TYPE_ERROR);
                }

                Integer floor;
                if (floorValue.isBlank()) {
                    floor = 1;
                } else {
                    floor = parseInteger(floorValue);
                    if (floor == null) {
                        addImportError(errors, excelRow, "floor", floorValue, "phải là số nguyên");
                    } else if (floor < 1) {
                        addImportError(errors, excelRow, "floor", floorValue, "phải lớn hơn hoặc bằng 1");
                    }
                }

                Boolean isActive = parseActive(activeValue);
                if (isActive == null) {
                    addImportError(errors, excelRow, "isActive", activeValue, "phải là TRUE hoặc FALSE");
                }
                if (errors.size() == rowErrorCount) {
                    roomsToSave.add(new RoomWorkbookRow(normalizedCode,capacity,roomType,
                            building.isBlank() ? null : building,floor,isActive));
                }
            }

        } catch (IOException | EncryptedDocumentException e) {
            log.error("Lỗi khi đọc file Excel phòng thi", e);
            throw new BusinessException("Không thể đọc tệp Excel phòng thi");
        }

        return new RoomWorkbookPlan(roomsToSave,WorkbookValidation.from(totalRows,columns,errors));
    }

    private Specification<Room> buildSpecification(String building, RoomType roomType) {
        return buildSpecification(building, roomType, null);
    }

    private Specification<Room> buildSpecification(String building, RoomType roomType, String keyword) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (building != null && !building.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("building")),
                        building.trim().toLowerCase(Locale.ROOT)));
            }
            if (roomType != null) {
                predicates.add(cb.equal(root.get("roomType"), roomType.name()));
            }
            if (keyword != null && !keyword.isBlank()) {
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT)
                        .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                predicates.add(cb.like(cb.lower(root.get("roomCode")), pattern, '!'));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private RoomDTO mapToDTO(Room room) {
        return RoomDTO.builder()
                .id(room.getId())
                .roomCode(room.getRoomCode())
                .capacity(room.getCapacity())
                .roomType(RoomType.valueOf(room.getRoomType()))
                .building(room.getBuilding())
                .floor(room.getFloor())
                .isActive(room.isActive())
                .build();
    }

    private String getCellValue(Row row, int columnIndex, DataFormatter formatter, FormulaEvaluator evaluator) {
        Cell cell = row.getCell(columnIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        return cell == null ? "" : formatter.formatCellValue(cell, evaluator).trim();
    }

    private Integer parseInteger(String value) {
        if (value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value).intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    private Boolean parseActive(String value) {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "", "TRUE" -> true;
            case "FALSE" -> false;
            default -> null;
        };
    }

    private RoomType parseRoomType(String value) {
        if (value.isBlank()) {
            return RoomType.STANDARD;
        }

        String normalized = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]", "");
        return switch (normalized) {
            case "STANDARD", "LYTHUYET", "THEORY" -> RoomType.STANDARD;
            case "LAB" -> RoomType.LAB;
            case "AUDITORIUM" -> RoomType.AUDITORIUM;
            case "DRAWING", "PHONGVE" -> RoomType.DRAWING;
            case "COMPUTERROOM", "PHONGMAY", "PHONGMAYTINH" -> RoomType.COMPUTER_ROOM;
            default -> null;
        };
    }

    private void addImportError(List<ErrorDetail> errors, int row, String field,
                                String rejectedValue, String reason) {
        errors.add(ErrorDetail.builder()
                .row(row)
                .field(field)
                .rejectedValue(rejectedValue)
                .reason(reason)
                .build());
    }
}
