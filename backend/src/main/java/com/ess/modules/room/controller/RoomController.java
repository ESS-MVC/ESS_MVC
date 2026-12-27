package com.ess.modules.room.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.common.dto.PageResponse;
import com.ess.common.enums.RoomType;
import com.ess.modules.room.service.RoomService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/rooms")
@RequiredArgsConstructor
public class RoomController {

    private final RoomService roomService;
    private static final int DEFAULT_PAGE_SIZE = 20;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Object>> getAllRooms(
            @RequestParam(required = false) String building,
            @RequestParam(required = false) RoomType roomType,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        if (page == null && size == null) {
            return ResponseEntity.ok(ApiResponse.<Object>ok(
                    roomService.searchAllRooms(building, roomType), "Lấy danh sách phòng thi thành công"));
        }
        PageResponse<RoomDTO> paged = roomService.searchRooms(building, roomType,
                page != null ? page : 0, size != null ? size : DEFAULT_PAGE_SIZE);
        return ResponseEntity.ok(ApiResponse.<Object>ok(paged, "Lấy danh sách phòng thi thành công"));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<RoomDTO>> getRoomById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(roomService.getRoomById(id)));
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<RoomDTO>> createRoom(@Valid @RequestBody RoomDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(roomService.createRoom(dto), "Tạo mới phòng thi thành công"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<RoomDTO>> updateRoom(@PathVariable Long id, @Valid @RequestBody RoomDTO dto) {
        return ResponseEntity.ok(ApiResponse.ok(roomService.updateRoom(id, dto), "Cập nhật phòng thi thành công"));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Void>> deleteRoom(@PathVariable Long id) {
        roomService.deleteRoom(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Xóa phòng thi thành công"));
    }

    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('ADMIN', 'EXAM_OFFICER')")
    public ResponseEntity<byte[]> exportRoomsExcel(@RequestParam(required = false) String building,
                                                   @RequestParam(required = false) RoomType roomType) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("danh_sach_phong_thi.xlsx").build().toString())
                .body(roomService.exportRoomsExcel(building, roomType));
    }

    @PostMapping("/import")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ResponseEntity<ApiResponse<Integer>> importRoomsExcel(@RequestParam("file") MultipartFile file) {
        int count = roomService.importRoomsExcel(file);
        return ResponseEntity.ok(ApiResponse.ok(count, "Đã import thành công " + count + " phòng thi từ Excel"));
    }
}
