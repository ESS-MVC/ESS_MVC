package com.ess.modules.lecturer;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiem chung Definition of Done tren MySQL THAT (qua Flyway + Spring Boot):
 *  (1) Cac API hoat dong chinh xac voi co so du lieu.
 *  (2) Bat loi va tu choi luu khi maxSlots <= 0 hoac email sai dinh dang.
 * Moi test tu rollback nen khong de lai du lieu.
 * Chay: .\mvnw.cmd test -Dtest=LecturerApiRealDbTest   (hoac run_lecturer_tests.bat)
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@WithMockUser(roles = "EXAM_OFFICER")
class LecturerApiRealDbTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InvigilatorRepository repository;

    @Autowired
    private EntityManager em;

    @Autowired
    private ExamTimeframeConfigRepository timeframes;

    private static String json(String code, String email, String maxSlots, long facultyId, long departmentId) {
        return """
                {"teacherCode":"%s","fullName":"GV Kiem Thu","email":"%s","phone":"0901234567",
                 "maxDutySlots":%s,"facultyId":%d,"departmentId":%d,"isActive":true}
                """.formatted(code, email, maxSlots, facultyId, departmentId);
    }

    private ResultActions create(String body) throws Exception {
        return mockMvc.perform(post("/lecturers").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Invigilator saveLecturer(String code, int slots) {
        Invigilator inv = Invigilator.builder().teacherCode(code).fullName("Cu")
                .email("cu@qnu.edu.vn").maxDutySlots(slots).facultyId(9001L).departmentId(9101L).build();
        Invigilator saved = repository.saveAndFlush(inv);
        em.clear();
        return saved;
    }

    // ===================== Tieu chi 1: API hoat dong voi MySQL =====================

    @Test
    @DisplayName("[DoD-1] POST hợp lệ -> 201 và bản ghi được lưu vào MySQL")
    void create_Valid_PersistsToMySql() throws Exception {
        long before = repository.count();

        create(json("ZZ_T001", "ZZ.T001@QNU.EDU.VN", "5", 9001, 9101))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.teacherCode").value("ZZ_T001"))
                .andExpect(jsonPath("$.data.email").value("zz.t001@qnu.edu.vn"))
                .andExpect(jsonPath("$.data.maxDutySlots").value(5));

        assertEquals(before + 1, repository.count());
        em.flush();
        em.clear();
        Invigilator saved = repository.findByTeacherCode("ZZ_T001").orElseThrow();
        assertEquals(5, saved.getMaxDutySlots());
        assertEquals(9001L, saved.getFacultyId());
        assertEquals(9101L, saved.getDepartmentId());
        assertTrue(saved.isActive());
    }

    @Test
    @DisplayName("[DoD-1] PUT hợp lệ -> cập nhật định mức maxSlots trong MySQL")
    void update_Valid_PersistsQuota() throws Exception {
        Invigilator inv = saveLecturer("ZZ_T002", 5);

        mockMvc.perform(put("/lecturers/" + inv.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content(json("ZZ_T002", "moi@qnu.edu.vn", "12", 9002, 9102)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxDutySlots").value(12));

        em.flush();
        em.clear();
        Invigilator reloaded = repository.findById(inv.getId()).orElseThrow();
        assertEquals(12, reloaded.getMaxDutySlots());
        assertEquals("moi@qnu.edu.vn", reloaded.getEmail());
        assertEquals(9002L, reloaded.getFacultyId());
        assertEquals(9102L, reloaded.getDepartmentId());
    }

    @Test
    @DisplayName("[DoD-1] DELETE -> ngừng phân công (is_active = false) trong MySQL")
    void delete_DeactivatesInMySql() throws Exception {
        Invigilator inv = saveLecturer("ZZ_T003", 5);

        mockMvc.perform(delete("/lecturers/" + inv.getId())).andExpect(status().isOk());

        em.flush();
        em.clear();
        assertFalse(repository.findById(inv.getId()).orElseThrow().isActive());
    }

    @Test
    @DisplayName("[DoD-1] DELETE/PUT giảng viên không tồn tại -> 404")
    void notFound_Returns404() throws Exception {
        mockMvc.perform(delete("/lecturers/999999999")).andExpect(status().isNotFound());
        mockMvc.perform(put("/lecturers/999999999").contentType(MediaType.APPLICATION_JSON)
                        .content(json("X", "x@qnu.edu.vn", "5", 1, 1)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("[DoD-1] GET phân trang + lọc theo Khoa và Bộ môn")
    void list_PagingAndFilterByFacultyAndDepartment() throws Exception {
        create(json("ZZ_F01", "f01@qnu.edu.vn", "5", 9001, 9101)).andExpect(status().isCreated());
        create(json("ZZ_F02", "f02@qnu.edu.vn", "5", 9001, 9102)).andExpect(status().isCreated());
        create(json("ZZ_F03", "f03@qnu.edu.vn", "5", 9002, 9101)).andExpect(status().isCreated());

        // Theo Khoa 9001 -> 2 nguoi
        mockMvc.perform(get("/lecturers").param("facultyId", "9001").param("page", "0").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(2));

        // Khong truyen page/size -> tra ve MANG (tuong thich giao dien hien tai)
        mockMvc.perform(get("/lecturers").param("facultyId", "9001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].isActive").value(true));

        // Theo Bo mon 9101 -> 2 nguoi
        mockMvc.perform(get("/lecturers").param("departmentId", "9101").param("page", "0").param("size", "50"))
                .andExpect(jsonPath("$.data.totalElements").value(2));

        // Khoa 9001 + Bo mon 9101 -> 1 nguoi
        mockMvc.perform(get("/lecturers").param("facultyId", "9001").param("departmentId", "9101").param("page", "0").param("size", "50"))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].teacherCode").value("ZZ_F01"));

        // Phan trang: moi trang 1 ban ghi -> 2 trang
        mockMvc.perform(get("/lecturers").param("facultyId", "9001").param("size", "1"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.totalPages").value(2));
    }

    // ===================== Tieu chi 2: tu choi luu khi du lieu sai =====================

    @Test
    @DisplayName("[DoD-2] POST maxSlots <= 0 / sai kiểu -> 400 và KHÔNG có bản ghi mới")
    void create_InvalidQuota_RejectedAndNotSaved() throws Exception {
        long before = repository.count();
        String[] badValues = {"0", "-1", "-100", "2.5", "\"abc\"", "null"};

        int i = 0;
        for (String slots : badValues) {
            create(json("ZZ_BAD" + i++, "ok@qnu.edu.vn", slots, 9001, 9101))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        assertEquals(before, repository.count());
    }

    @Test
    @DisplayName("[DoD-2] POST email sai định dạng -> 400 và KHÔNG có bản ghi mới")
    void create_InvalidEmail_RejectedAndNotSaved() throws Exception {
        long before = repository.count();
        String[] badEmails = {"a@gmail.com", "a@qnu.edu", "a@qnu.edu.vn.fake.com", "a@@qnu.edu.vn", "abc", ""};

        int i = 0;
        for (String email : badEmails) {
            create(json("ZZ_EM" + i++, email, "5", 9001, 9101))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        assertEquals(before, repository.count());
    }

    @Test
    @DisplayName("[DoD-2] PUT dữ liệu sai -> 400 và dữ liệu cũ trong MySQL giữ nguyên")
    void update_Invalid_RejectedAndKeepsOldData() throws Exception {
        Invigilator inv = saveLecturer("ZZ_T004", 5);

        mockMvc.perform(put("/lecturers/" + inv.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content(json("ZZ_T004", "moi@qnu.edu.vn", "0", 9001, 9101)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/lecturers/" + inv.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content(json("ZZ_T004", "moi@gmail.com", "7", 9001, 9101)))
                .andExpect(status().isBadRequest());

        em.flush();
        em.clear();
        Invigilator reloaded = repository.findById(inv.getId()).orElseThrow();
        assertEquals(5, reloaded.getMaxDutySlots());
        assertEquals("cu@qnu.edu.vn", reloaded.getEmail());
    }

    @Test
    @DisplayName("[DoD-2] Trùng mã giảng viên -> 400 và không thêm bản ghi")
    void create_DuplicateCode_Rejected() throws Exception {
        saveLecturer("ZZ_DUP", 5);
        long before = repository.count();

        create(json("zz_dup", "dup@qnu.edu.vn", "5", 9001, 9101)).andExpect(status().isBadRequest());

        assertEquals(before, repository.count());
    }

    // ===================== Lich ban tren MySQL that =====================

    private static String busyJson(String date, String slot) {
        return "{\"busyDate\":\"" + date + "\",\"busySlot\":" + slot + ",\"reason\":\"Kiem thu\"}";
    }

    @Test
    @DisplayName("[Lịch bận] Khai báo, trùng ca bị chặn, xem danh sách và hủy ca bận trong MySQL")
    void busyTime_RegisterDuplicateListDelete() throws Exception {
        // Restore V30's valid calendar fixture, scoped only to its busy-time case.
        var timeframe = ExamTimeframeConfig.builder().startDate(LocalDate.of(2030, 1, 1))
                .endDate(LocalDate.of(2030, 1, 31)).requiredSlots(4).build();
        for (int slot = 1; slot <= 4; slot++) {
            timeframe.getSlots().add(ExamSlotConfig.builder().timeframeConfig(timeframe).slotNumber(slot)
                    .label("Test slot " + slot).startTime(LocalTime.of(7 + (slot - 1) * 3, 0))
                    .durationMinutes(120).bufferMinutes(15).enabled(true).build());
        }
        timeframes.saveAndFlush(timeframe);
        Invigilator inv = saveLecturer("ZZ_BUSY", 5);
        String base = "/lecturers/" + inv.getId() + "/busy-times";

        // khai bao thanh cong -> 201
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(busyJson("2030-01-15", "2")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.busySlot").value(2))
                .andExpect(jsonPath("$.data.busyDate").value("2030-01-15"));

        // cung ngay + cung ca -> 400 (trung)
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(busyJson("2030-01-15", "2")))
                .andExpect(status().isBadRequest());

        // cung ngay, khac ca -> 201
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(busyJson("2030-01-15", "3")))
                .andExpect(status().isCreated());

        // ca ngoai khoang 1-4 -> 400
        mockMvc.perform(post(base).contentType(MediaType.APPLICATION_JSON).content(busyJson("2030-01-16", "5")))
                .andExpect(status().isBadRequest());

        // danh sach: 2 ca ban
        mockMvc.perform(get(base))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].busySlot").value(2))
                .andExpect(jsonPath("$.data[1].busySlot").value(3));

        // huy ca ban dau tien -> con 1 ca
        long firstId = ((Number) com.jayway.jsonpath.JsonPath.read(
                mockMvc.perform(get(base)).andReturn().getResponse().getContentAsString(),
                "$.data[0].id")).longValue();
        mockMvc.perform(delete(base + "/" + firstId)).andExpect(status().isOk());

        mockMvc.perform(get(base))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].busySlot").value(3));

        // huy lai ca da xoa -> 404
        mockMvc.perform(delete(base + "/" + firstId)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("[Lịch bận] Giảng viên không tồn tại -> 404")
    void busyTime_TeacherNotFound_Returns404() throws Exception {
        mockMvc.perform(post("/lecturers/999999999/busy-times").contentType(MediaType.APPLICATION_JSON)
                        .content(busyJson("2030-01-15", "1")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/lecturers/999999999/busy-times")).andExpect(status().isNotFound());
    }
}
