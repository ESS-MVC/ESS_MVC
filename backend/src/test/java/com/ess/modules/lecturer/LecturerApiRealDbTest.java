package com.ess.modules.lecturer;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.common.dto.PageResponse;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Native MVC + real SQL on an explicitly selected isolated QA database only.
 * All catalogue and busy-time mutations roll back with each test. The one committed
 * synthetic officer is created and authenticated before test transactions, then removed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LecturerApiRealDbTest {
    private static final String BASE = "/mvc/catalog/lecturers";
    private static final Set<String> QA_SCHEMAS = Set.of("ess_mvc_scale_qa", "ess_mvc_test");
    private final String prefix = "QA" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    private MockHttpSession officerSession;
    private Long officerId;
    private String officerCode;

    @Autowired MockMvc mockMvc;
    @Autowired InvigilatorRepository repository;
    @Autowired EntityManager em;
    @Autowired ExamTimeframeConfigRepository timeframes;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void explicitQaOnly(DynamicPropertyRegistry registry) {
        String expected = System.getProperty("ess.mvc.qa.schema", System.getenv("ESS_MVC_QA_SCHEMA"));
        String url = System.getProperty("spring.datasource.url", System.getenv("SPRING_DATASOURCE_URL"));
        if (expected == null || !QA_SCHEMAS.contains(expected) || url == null
                || !(url.startsWith("jdbc:mysql://") || url.startsWith("jdbc:mariadb://"))) {
            throw new IllegalStateException("Specify explicit ESS MVC QA schema and loopback JDBC URL.");
        }
        URI target = URI.create(url.substring("jdbc:".length()));
        if (!Set.of("127.0.0.1", "localhost", "[::1]", "::1").contains(Objects.toString(target.getHost(), ""))
                || target.getUserInfo() != null || !("/" + expected).equals(target.getPath())) {
            throw new IllegalStateException("Refusing a non-isolated JDBC target.");
        }
        registry.add("spring.datasource.url", () -> url);
    }

    @BeforeAll
    void createAndLoginQaOfficer() throws Exception {
        String expected = System.getProperty("ess.mvc.qa.schema", System.getenv("ESS_MVC_QA_SCHEMA"));
        assertEquals(expected, jdbc.queryForObject("SELECT DATABASE()", String.class));
        officerCode = prefix + "OFF";
        String password = UUID.randomUUID().toString();
        assertFalse(users.existsByUsername(officerCode));
        var role = roles.findByRoleName("ROLE_EXAM_OFFICER").orElseThrow();
        var officer = users.saveAndFlush(User.builder().username(officerCode)
                .email(officerCode.toLowerCase(Locale.ROOT) + "@qnu.edu.vn").fullName("Synthetic QA officer")
                .role(role).passwordHash(encoder.encode(password)).build());
        officerId = officer.getId();
        var login = mockMvc.perform(post("/mvc/login").with(csrf()).param("username", officerCode)
                        .param("password", password)).andExpect(redirectedUrl("/mvc/dashboard")).andReturn();
        officerSession = (MockHttpSession) login.getRequest().getSession(false);
        assertNotNull(officerSession);
        assertTrue(com.ess.mvc.MvcSessionAuthenticationFilter.currentAccessToken(officerSession).isPresent());
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Long.class, officerId) > 0);
    }

    @AfterAll
    void removeOnlyOwnedOfficer() {
        if (officerId == null) return;
        var existing = users.findById(officerId).orElseThrow();
        assertEquals(officerCode, existing.getUsername());
        assertEquals("ROLE_EXAM_OFFICER", existing.getRole().getRoleName());
        users.deleteById(officerId);
        assertFalse(users.existsById(officerId));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM auth_sessions WHERE user_id=?", Long.class, officerId));
    }

    private String code(String suffix) { return prefix + suffix; }
    private String email(String suffix) { return (prefix + suffix).toLowerCase(Locale.ROOT) + "@qnu.edu.vn"; }

    private MockHttpServletRequestBuilder form(String path, String code, String email, String quota, long facultyId, long departmentId) {
        var request = post(path).session(officerSession).with(csrf())
                .param("teacherCode", code).param("fullName", "GV Kiem Thu").param("email", email)
                .param("phone", "0901234567").param("facultyId", String.valueOf(facultyId))
                .param("departmentId", String.valueOf(departmentId)).param("active", "true");
        if (quota != null) request.param("maxDutySlots", quota);
        return request;
    }
    private ResultActions create(String code, String email, String quota, long facultyId, long departmentId) throws Exception {
        return mockMvc.perform(form(BASE, code, email, quota, facultyId, departmentId));
    }

    private Invigilator saveLecturer(String suffix, int slots) {
        Invigilator inv = Invigilator.builder().teacherCode(code(suffix)).fullName("Cu")
                .email(email(suffix)).maxDutySlots(slots).facultyId(9001L).departmentId(9101L).build();
        Invigilator saved = repository.saveAndFlush(inv);
        em.clear();
        return saved;
    }

    @SuppressWarnings("unchecked")
    private PageResponse<LecturerDTO> rows(ResultActions result) throws Exception {
        var mav = result.andExpect(status().isOk()).andExpect(view().name("mvc/catalog/lecturers"))
                .andReturn().getModelAndView();
        assertNotNull(mav);
        return (PageResponse<LecturerDTO>) mav.getModel().get("rows");
    }

    @SuppressWarnings("unchecked")
    private List<BusyTimeDTO> busyRows(String base) throws Exception {
        var mav = mockMvc.perform(get(base).session(officerSession)).andExpect(status().isOk())
                .andExpect(view().name("mvc/catalog/busy-times")).andReturn().getModelAndView();
        assertNotNull(mav);
        return (List<BusyTimeDTO>) mav.getModel().get("busyRows");
    }

    @Test
    void create_Valid_PersistsToMySql() throws Exception {
        long before = repository.count();
        create(code("T001"), email("T001").toUpperCase(Locale.ROOT), "5", 9001, 9101)
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        assertEquals(before + 1, repository.count());
        em.flush();
        em.clear();
        Invigilator saved = repository.findByTeacherCode(code("T001")).orElseThrow();
        assertEquals(code("T001"), saved.getTeacherCode());
        assertEquals(email("T001"), saved.getEmail());
        assertEquals(5, saved.getMaxDutySlots());
        assertEquals(9001L, saved.getFacultyId());
        assertEquals(9101L, saved.getDepartmentId());
        assertTrue(saved.isActive());
        mockMvc.perform(get(BASE + "/" + saved.getId()).session(officerSession))
                .andExpect(status().isOk()).andExpect(model().attribute("readOnly", true))
                .andExpect(model().attribute("form", org.hamcrest.Matchers.hasProperty("teacherCode",
                        org.hamcrest.Matchers.is(code("T001")))));
    }

    @Test
    void update_Valid_PersistsQuota() throws Exception {
        Invigilator inv = saveLecturer("T002", 5);
        mockMvc.perform(form(BASE + "/" + inv.getId(), code("T002"), email("MOI002"), "12", 9002, 9102))
                .andExpect(redirectedUrl(BASE)).andExpect(flash().attributeExists("notice"));
        em.flush();
        em.clear();
        Invigilator reloaded = repository.findById(inv.getId()).orElseThrow();
        assertEquals(12, reloaded.getMaxDutySlots());
        assertEquals(email("MOI002"), reloaded.getEmail());
        assertEquals(9002L, reloaded.getFacultyId());
        assertEquals(9102L, reloaded.getDepartmentId());
    }

    @Test
    void delete_DeactivatesInMySql() throws Exception {
        Invigilator inv = saveLecturer("T003", 5);
        mockMvc.perform(post(BASE + "/" + inv.getId() + "/deactivate").session(officerSession).with(csrf()))
                .andExpect(redirectedUrl(BASE));
        em.flush();
        em.clear();
        assertFalse(repository.findById(inv.getId()).orElseThrow().isActive());
    }

    @Test
    void notFound_Returns404() throws Exception {
        assertFalse(repository.existsById(Long.MAX_VALUE));
        mockMvc.perform(post(BASE + "/" + Long.MAX_VALUE + "/deactivate").session(officerSession).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(form(BASE + "/" + Long.MAX_VALUE, code("NF"), email("NF"), "5", 1, 1))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(BASE + "/" + Long.MAX_VALUE).session(officerSession)).andExpect(status().isNotFound());
    }

    @Test
    void list_PagingAndFilterByFacultyAndDepartment() throws Exception {
        create(code("F01"), email("F01"), "5", 9001, 9101).andExpect(redirectedUrl(BASE));
        create(code("F02"), email("F02"), "5", 9001, 9102).andExpect(redirectedUrl(BASE));
        create(code("F03"), email("F03"), "5", 9002, 9101).andExpect(redirectedUrl(BASE));
        assertEquals(2, rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F")
                .param("facultyId", "9001").param("page", "0"))).getTotalElements());
        var defaultPage = rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F").param("facultyId", "9001")));
        assertEquals(2, defaultPage.getItems().size());
        assertTrue(defaultPage.getItems().getFirst().isActive());
        assertEquals(2, rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F")
                .param("departmentId", "9101"))).getTotalElements());
        var combined = rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F")
                .param("facultyId", "9001").param("departmentId", "9101")));
        assertEquals(1, combined.getTotalElements());
        assertEquals(code("F01"), combined.getItems().getFirst().getTeacherCode());
        // Real MVC fixes page size at 20; add 19 matching records to test an actual second page.
        // Keep all three filter assertions above against the original three-row dataset.
        for (int i = 0; i < 19; i++) {
            var suffix = "FP" + String.format("%02d", i);
            repository.save(Invigilator.builder().teacherCode(code(suffix)).fullName("Pagination QA")
                    .email(email(suffix)).facultyId(9001L).departmentId(9102L).maxDutySlots(5).build());
        }
        em.flush();
        var first = rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F")
                .param("facultyId", "9001").param("page", "0")));
        var second = rows(mockMvc.perform(get(BASE).session(officerSession).param("keyword", prefix + "F")
                .param("facultyId", "9001").param("page", "1")));
        assertEquals(21, first.getTotalElements());
        assertEquals(2, first.getTotalPages());
        assertEquals(20, first.getItems().size());
        assertEquals(1, second.getItems().size());
        assertTrue(first.getItems().stream().noneMatch(row -> row.getId().equals(second.getItems().getFirst().getId())));
    }

    @Test
    void create_InvalidQuota_RejectedAndNotSaved() throws Exception {
        long before = repository.count();
        int i = 0;
        for (String slots : new String[]{"0", "-1", "-100", "2.5", "abc", null}) {
            create(code("BAD" + i), email("BAD" + i++), slots, 9001, 9101)
                    .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("form", "maxDutySlots"));
        }
        assertEquals(before, repository.count());
    }

    @Test
    void create_InvalidEmail_RejectedAndNotSaved() throws Exception {
        long before = repository.count();
        int i = 0;
        for (String invalid : new String[]{"a@gmail.com", "a@qnu.edu", "a@qnu.edu.vn.fake.com", "a@@qnu.edu.vn", "abc", ""}) {
            create(code("EM" + i++), invalid, "5", 9001, 9101)
                    .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("form", "email"));
        }
        assertEquals(before, repository.count());
    }

    @Test
    void update_Invalid_RejectedAndKeepsOldData() throws Exception {
        Invigilator inv = saveLecturer("T004", 5);
        mockMvc.perform(form(BASE + "/" + inv.getId(), code("T004"), email("NEW004"), "0", 9001, 9101))
                .andExpect(status().isBadRequest());
        mockMvc.perform(form(BASE + "/" + inv.getId(), code("T004"), "moi@gmail.com", "7", 9001, 9101))
                .andExpect(status().isBadRequest());
        em.flush();
        em.clear();
        Invigilator reloaded = repository.findById(inv.getId()).orElseThrow();
        assertEquals(5, reloaded.getMaxDutySlots());
        assertEquals(email("T004"), reloaded.getEmail());
    }

    @Test
    void create_DuplicateCode_Rejected() throws Exception {
        saveLecturer("DUP", 5);
        long before = repository.count();
        create(code("DUP").toLowerCase(Locale.ROOT), email("DUP_NEW"), "5", 9001, 9101)
                .andExpect(status().isBadRequest()).andExpect(model().attributeExists("problem"));
        assertEquals(before, repository.count());
    }

    private MockHttpServletRequestBuilder busy(String path, String date, String slot) {
        return post(path).session(officerSession).with(csrf())
                .param("busyDate", date).param("busySlot", slot).param("reason", "Kiem thu");
    }

    @Test
    void busyTime_RegisterDuplicateListDelete() throws Exception {
        var timeframe = ExamTimeframeConfig.builder().startDate(LocalDate.of(2030, 1, 1))
                .endDate(LocalDate.of(2030, 1, 31)).requiredSlots(4).build();
        for (int slot = 1; slot <= 4; slot++) {
            timeframe.getSlots().add(ExamSlotConfig.builder().timeframeConfig(timeframe).slotNumber(slot)
                    .label("Test slot " + slot).startTime(LocalTime.of(7 + (slot - 1) * 3, 0))
                    .durationMinutes(120).bufferMinutes(15).enabled(true).build());
        }
        timeframes.saveAndFlush(timeframe);
        Invigilator inv = saveLecturer("BUSY", 5);
        String base = BASE + "/" + inv.getId() + "/busy-times";
        mockMvc.perform(busy(base, "2030-01-15", "2")).andExpect(redirectedUrl(base));
        em.flush();
        em.clear();
        assertEquals(1, busyRows(base).size());
        assertEquals(2, busyRows(base).getFirst().getBusySlot());
        assertEquals(LocalDate.of(2030, 1, 15), busyRows(base).getFirst().getBusyDate());
        assertNotNull(busyRows(base).getFirst().getCreatedAt(), "V7 DB timestamp must be mapped");
        mockMvc.perform(busy(base, "2030-01-15", "2")).andExpect(status().isBadRequest());
        mockMvc.perform(busy(base, "2030-01-15", "3")).andExpect(redirectedUrl(base));
        mockMvc.perform(busy(base, "2030-01-16", "5")).andExpect(status().isBadRequest());
        em.flush();
        em.clear();
        var rows = busyRows(base);
        assertEquals(2, rows.size());
        assertEquals(2, rows.get(0).getBusySlot());
        assertEquals(3, rows.get(1).getBusySlot());
        long firstId = rows.get(0).getId();
        mockMvc.perform(post(base + "/" + firstId + "/delete").session(officerSession).with(csrf()))
                .andExpect(redirectedUrl(base));
        em.flush();
        em.clear();
        var remaining = busyRows(base);
        assertEquals(1, remaining.size());
        assertEquals(3, remaining.getFirst().getBusySlot());
        mockMvc.perform(post(base + "/" + firstId + "/delete").session(officerSession).with(csrf()))
                .andExpect(status().isNotFound());

        // A conflict in the second slot must not insert the first slot.
        mockMvc.perform(post(base).session(officerSession).with(csrf())
                        .param("busyDate", "2030-01-15").param("busySlots", "1", "3"))
                .andExpect(status().isBadRequest());
        em.flush();
        em.clear();
        assertEquals(List.of(3), busyRows(base).stream().map(BusyTimeDTO::getBusySlot).toList());

        mockMvc.perform(post(base).session(officerSession).with(csrf())
                        .param("busyDate", "2030-01-15").param("busySlots", "1", "4")
                        .param("createdAt", "2000-01-01T00:00:00"))
                .andExpect(redirectedUrl(base));
        em.flush();
        em.clear();
        var booked = busyRows(base);
        assertEquals(List.of(1, 3, 4), booked.stream().map(BusyTimeDTO::getBusySlot).toList());
        for (var row : booked) {
            assertNotNull(row.getCreatedAt());
            assertNotEquals(java.time.LocalDateTime.of(2000, 1, 1, 0, 0), row.getCreatedAt());
        }
    }

    @Test
    void busyTime_TeacherNotFound_Returns404() throws Exception {
        assertFalse(repository.existsById(Long.MAX_VALUE));
        String base = BASE + "/" + Long.MAX_VALUE + "/busy-times";
        mockMvc.perform(busy(base, "2030-01-15", "1")).andExpect(status().isNotFound());
        mockMvc.perform(get(base).session(officerSession)).andExpect(status().isNotFound());
    }
}
