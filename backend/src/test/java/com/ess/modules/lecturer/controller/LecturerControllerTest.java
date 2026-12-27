package com.ess.modules.lecturer.controller;

import com.ess.common.dto.PageResponse;
import com.ess.common.exception.BusinessException;
import com.ess.common.exception.GlobalExceptionHandler;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.service.LecturerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Test tang Controller (khong can database, khong can dang nhap):
 * kiem tra API tu choi du lieu sai va khong goi xuong Service.
 */
@ExtendWith(MockitoExtension.class)
class LecturerControllerTest {

    @Mock
    private LecturerService lecturerService;

    @InjectMocks
    private LecturerController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static String body(String email, String maxDutySlots) {
        return """
                {"teacherCode":"GV100","fullName":"Nguyen Van A","email":"%s",
                 "phone":"0901234567","maxDutySlots":%s,"facultyId":1,"departmentId":10}
                """.formatted(email, maxDutySlots);
    }

    @Test
    @DisplayName("POST hợp lệ -> 201 Created")
    void create_Valid_Returns201() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).teacherCode("GV100").maxDutySlots(5).build());

        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "5")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(1));
    }

    @Test
    void createAcceptsExactDepartmentStringAndRetainsLegacyNumericResponse() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class))).thenAnswer(call -> call.getArgument(0));

        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "5").replace(":10", ":\"9223372036854775807\"")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.departmentId").isNumber())
                .andExpect(jsonPath("$.data.departmentIdExact").value("9223372036854775807"));
        verify(lecturerService).createLecturer(org.mockito.ArgumentMatchers.argThat(
                dto -> Long.valueOf(Long.MAX_VALUE).equals(dto.getDepartmentId())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "9223372036854775808", "\"1.5\""})
    void createRejectsInvalidDepartmentIds(String id) throws Exception {
        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "5").replace(":10", ":" + id)))
                .andExpect(status().isBadRequest());
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    @DisplayName("POST nhận cả tên trường theo ticket: lecturerCode, maxSlots")
    void create_AcceptsTicketFieldNames() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).build());

        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"lecturerCode":"GV200","fullName":"B","email":"b@qnu.edu.vn","maxSlots":7}
                        """))
                .andExpect(status().isCreated());

        ArgumentCaptor<LecturerDTO> captor = ArgumentCaptor.forClass(LecturerDTO.class);
        verify(lecturerService).createLecturer(captor.capture());
        assertEquals("GV200", captor.getValue().getTeacherCode());
        assertEquals(7, captor.getValue().getMaxDutySlots());
    }

    @Test
    @DisplayName("POST maxSlots <= 0 -> 400 và KHÔNG lưu")
    void create_NonPositiveQuota_Returns400() throws Exception {
        for (String slots : new String[]{"0", "-1", "-50"}) {
            mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                            .content(body("a@qnu.edu.vn", slots)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errors.maxDutySlots").exists());
        }
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    @DisplayName("POST thiếu maxSlots -> 400 và KHÔNG lưu")
    void create_MissingQuota_Returns400() throws Exception {
        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"teacherCode":"GV100","fullName":"A","email":"a@qnu.edu.vn"}
                        """))
                .andExpect(status().isBadRequest());
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    @DisplayName("POST email sai định dạng/đuôi -> 400 và KHÔNG lưu")
    void create_InvalidEmail_Returns400() throws Exception {
        String[] badEmails = {"a@gmail.com", "a@qnu.edu", "a@qnu.edu.vn.fake.com", "a@@qnu.edu.vn", "abc", ""};
        for (String email : badEmails) {
            mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                            .content(body(email, "5")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errors.email").exists());
        }
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    @DisplayName("POST maxSlots sai kiểu (chữ) -> 400 thay vì 500")
    void create_QuotaWrongType_Returns400() throws Exception {
        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "\"abc\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
        verify(lecturerService, never()).createLecturer(any());
    }

    @Test
    @DisplayName("PUT maxSlots <= 0 hoặc email sai -> 400 và KHÔNG cập nhật")
    void update_Invalid_Returns400() throws Exception {
        mockMvc.perform(put("/lecturers/1").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "0")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/lecturers/1").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@gmail.com", "5")))
                .andExpect(status().isBadRequest());

        verify(lecturerService, never()).updateLecturer(any(), any());
    }

    @Test
    @DisplayName("PUT hợp lệ -> 200 OK")
    void update_Valid_Returns200() throws Exception {
        when(lecturerService.updateLecturer(eq(1L), any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).maxDutySlots(9).build());

        mockMvc.perform(put("/lecturers/1").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "9")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxDutySlots").value(9));
    }

    @Test
    @DisplayName("Service ném BusinessException -> 400 kèm thông báo")
    void create_ServiceBusinessError_Returns400() throws Exception {
        when(lecturerService.createLecturer(any(LecturerDTO.class)))
                .thenThrow(new BusinessException("Mã giảng viên 'GV100' đã tồn tại"));

        mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON)
                        .content(body("a@qnu.edu.vn", "5")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Mã giảng viên 'GV100' đã tồn tại"));
    }

    @Test
    @DisplayName("GET chuyển đủ tham số lọc Khoa/Bộ môn và phân trang xuống Service")
    void list_PassesFiltersAndPaging() throws Exception {
        PageResponse<LecturerDTO> page = PageResponse.<LecturerDTO>builder()
                .items(List.of()).page(0).size(5).totalElements(0).totalPages(0).build();
        when(lecturerService.searchLecturers(eq(1L), eq(10L), eq(true), eq("an"), eq(0), eq(5)))
                .thenReturn(page);

        mockMvc.perform(get("/lecturers")
                        .param("facultyId", "1").param("departmentId", "10")
                        .param("active", "true").param("keyword", "an")
                        .param("page", "0").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.size").value(5));
    }

    @Test
    @DisplayName("GET không có page/size -> trả về MẢNG (tương thích giao diện), kèm khóa isActive")
    void list_WithoutPaging_ReturnsArrayWithIsActiveKey() throws Exception {
        when(lecturerService.searchAllLecturers(eq(1L), isNull(), isNull(), isNull()))
                .thenReturn(List.of(LecturerDTO.builder().id(1L).teacherCode("GV001").isActive(true).build()));

        mockMvc.perform(get("/lecturers").param("facultyId", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].teacherCode").value("GV001"))
                .andExpect(jsonPath("$.data[0].isActive").value(true));
    }

    @Test
    @DisplayName("PUT nhận khóa isActive từ giao diện (và alias active), không tự đổi thành false")
    void update_AcceptsIsActiveKey() throws Exception {
        when(lecturerService.updateLecturer(eq(1L), any(LecturerDTO.class)))
                .thenReturn(LecturerDTO.builder().id(1L).isActive(true).build());

        mockMvc.perform(put("/lecturers/1").contentType(MediaType.APPLICATION_JSON).content(
                        "{\"teacherCode\":\"GV001\",\"fullName\":\"A\",\"email\":\"a@qnu.edu.vn\",\"maxDutySlots\":5,\"isActive\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/lecturers/1").contentType(MediaType.APPLICATION_JSON).content(
                        "{\"teacherCode\":\"GV001\",\"fullName\":\"A\",\"email\":\"a@qnu.edu.vn\",\"maxDutySlots\":5,\"active\":true}"))
                .andExpect(status().isOk());

        ArgumentCaptor<LecturerDTO> captor = ArgumentCaptor.forClass(LecturerDTO.class);
        verify(lecturerService, org.mockito.Mockito.times(2)).updateLecturer(eq(1L), captor.capture());
        assertTrue(captor.getAllValues().get(0).isActive());
        assertTrue(captor.getAllValues().get(1).isActive());
    }

    @Test
    @DisplayName("GET tham số page sai kiểu -> 400")
    void list_BadPageParam_Returns400() throws Exception {
        mockMvc.perform(get("/lecturers").param("page", "abc"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("DELETE -> 200 và gọi ngừng phân công")
    void delete_DeactivatesLecturer() throws Exception {
        mockMvc.perform(delete("/lecturers/5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(lecturerService).deactivateLecturer(5L);
    }

    // ===================== Lich ban =====================

    @Test
    @DisplayName("POST /lecturers/{id}/busy-times hợp lệ -> 201, teacherId lấy từ đường dẫn")
    void registerBusyTime_ForLecturer_Returns201() throws Exception {
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenReturn(BusyTimeDTO.builder().id(7L).teacherId(3L).busySlot(2).build());

        mockMvc.perform(post("/lecturers/3/busy-times").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"busyDate\":\"2030-01-15\",\"busySlot\":2,\"reason\":\"Hop khoa\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(7));

        ArgumentCaptor<BusyTimeDTO> captor = ArgumentCaptor.forClass(BusyTimeDTO.class);
        verify(lecturerService).registerBusyTime(captor.capture());
        assertEquals(3L, captor.getValue().getTeacherId());
        assertEquals(2, captor.getValue().getBusySlot());
    }

    @Test
    @DisplayName("POST /lecturers/busy-time (đường dẫn cũ, teacherId trong body) -> 201")
    void registerBusyTime_LegacyPath_Returns201() throws Exception {
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenReturn(BusyTimeDTO.builder().id(8L).build());

        mockMvc.perform(post("/lecturers/busy-time").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherId\":3,\"busyDate\":\"2030-01-15\",\"busySlot\":1}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("Đăng ký trùng ca bận -> Service ném BusinessException -> 400")
    void registerBusyTime_Duplicate_Returns400() throws Exception {
        when(lecturerService.registerBusyTime(any(BusyTimeDTO.class)))
                .thenThrow(new BusinessException("Giảng viên đã đăng ký ca bận này"));

        mockMvc.perform(post("/lecturers/3/busy-times").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"busyDate\":\"2030-01-15\",\"busySlot\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("GET /lecturers/{id}/busy-times -> 200 và danh sách ca bận")
    void getBusyTimes_Returns200() throws Exception {
        when(lecturerService.getBusyTimes(3L)).thenReturn(List.of(
                BusyTimeDTO.builder().id(1L).teacherId(3L).busySlot(1).build(),
                BusyTimeDTO.builder().id(2L).teacherId(3L).busySlot(4).build()));

        mockMvc.perform(get("/lecturers/3/busy-times"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[1].busySlot").value(4));
    }

    @Test
    @DisplayName("DELETE /lecturers/{id}/busy-times/{busyTimeId} -> 200 và gọi hủy ca bận")
    void deleteBusyTime_Returns200() throws Exception {
        mockMvc.perform(delete("/lecturers/3/busy-times/9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(lecturerService).deleteBusyTime(3L, 9L);
    }
}
