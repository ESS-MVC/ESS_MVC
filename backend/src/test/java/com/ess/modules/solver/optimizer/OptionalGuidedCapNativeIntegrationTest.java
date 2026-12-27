package com.ess.modules.solver.optimizer;

import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Explicitly opt-in, instrumented real DB + HTTP integration test.
 * This is a controlled real scheduling stall, NOT an uninstrumented workload benchmark.
 * No fake candidate, fake time, replacement algorithm, or shorter production deadline.
 * Requires the isolated v04 QA database; leaves only a uniquely named synthetic fixture/draft.
 */
@EnabledIfSystemProperty(named = "ess.qa.optional-cap", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "app.mvc.scale-qa=true",
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33382/ess_mvc_scale_qa?useSSL=false&serverTimezone=Asia/Ho_Chi_Minh&allowPublicKeyRetrieval=true&characterEncoding=UTF-8",
        "spring.datasource.username=ess_mvc_scale_qa",
        "spring.datasource.password=${ESS_MVC_DB_PASSWORD}",
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=none",
        "app.backup.db-name=ess_mvc_scale_qa", "app.file.upload-dir=./uploads",
        "app.section-policy.enabled=true", "app.section-policy.mutation-ready=true",
        "spring.mail.host=127.0.0.1", "spring.mail.port=33383",
        "spring.mail.username=", "spring.mail.password=",
        "server.address=127.0.0.1", "server.port=15267"
})
@Import(OptionalGuidedCapNativeIntegrationTest.Instrumentation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class OptionalGuidedCapNativeIntegrationTest {
    private static final String SCHEMA = "ess_mvc_scale_qa";
    private static final String SOURCE_TERM = "2051-2052_HK1";
    private static final String BASE = "http://127.0.0.1:15267/api/v1";

    @Autowired JdbcTemplate db;
    @Autowired PlatformTransactionManager tx;
    @Autowired ExamSessionRepository sessions;
    @Autowired StallProbe probe;

    record SessionKey(Long subject, Long faculty, Long section, Long directTeacher, LocalDate date,
                      int slot, int duration, Long room, List<Long> teachers, List<String> students) {}
    record Pair(long firstEnrollment, long secondEnrollment, long firstSection, long secondSection,
                long firstSubject, long secondSubject, int maxDuration) {}
    record Fixture(String term, LocalDate day, long room, List<Long> subjects) {}

    static Map<SessionKey, Long> layout(List<ExamSession> list) {
        return list.stream().map(s -> new SessionKey(s.getSubject().getId(), s.getOrganizingFacultyIdSnapshot(),
                s.getCourseSectionId(), s.getDirectTeacherIdSnapshot(), s.getExamDate(), s.getTimeSlot(),
                s.getDurationMinutes(), s.getRoom().getId(),
                s.getInvigilators().stream().map(i -> i.getId()).sorted().toList(),
                s.getRegistrations().stream().map(r -> SectionDemandCompiler.norm(r.getMssv())).sorted().toList()))
                .collect(Collectors.groupingBy(k -> k, Collectors.counting()));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Instrumentation {
        @Bean StallProbe nativeOptionalCapProbe() { return new StallProbe(); }
    }

    @Aspect
    static class StallProbe {
        volatile String term;
        volatile Map<SessionKey, Long> baseline;
        volatile double baselinePenalty;
        volatile int baselineCalls;
        volatile int guidedCalls;
        volatile int actualRows;
        volatile boolean transactionActive;
        volatile boolean guidedEmpty;
        volatile long capAtEntryNanos;
        volatile long remainingAtStallNanos;
        volatile long elapsedStallNanos;
        volatile long exceededByNanos;
        private final ThreadLocal<Long> cap = new ThreadLocal<>();

        @Around("execution(* com.ess.modules.solver.optimizer.SectionAwarePlanningService.plan(..))")
        public Object observeBaseline(ProceedingJoinPoint call) throws Throwable {
            var request = (ScheduleRequestDTO) call.getArgs()[0];
            Object value = call.proceed();
            if (Objects.equals(term, request.getAcademicTerm())) {
                baselineCalls++;
                var candidate = ((java.util.Optional<?>) value).orElse(null);
                if (candidate instanceof SectionAwarePlanningService.Candidate real) {
                    baseline = layout(real.sessions());
                    baselinePenalty = real.softPenalty();
                }
            }
            return value;
        }

        @Around("execution(* com.ess.modules.solver.optimizer.SectionAwarePlanningService.planGuided(..))")
        public Object observeActualGuided(ProceedingJoinPoint call) throws Throwable {
            var request = (ScheduleRequestDTO) call.getArgs()[0];
            if (!Objects.equals(term, request.getAcademicTerm())) return call.proceed();
            guidedCalls++;
            long originalDeadline = (Long) call.getArgs()[1];
            capAtEntryNanos = originalDeadline - System.nanoTime();
            cap.set(originalDeadline);
            try {
                Object value = call.proceed(); // Original deadline and global budget unchanged.
                guidedEmpty = ((java.util.Optional<?>) value).isEmpty();
                return value;
            } finally {
                cap.remove();
            }
        }

        @Around("execution(* com.ess.modules.section.CourseSectionService.listForTerm(..))")
        public Object controlledStallAfterRealDbRead(ProceedingJoinPoint call) throws Throwable {
            Object realRows = call.proceed(); // Return actual data; no mock/replacement.
            Long deadline = cap.get();
            if (deadline == null || !Objects.equals(term, call.getArgs()[0]) || actualRows != 0)
                return realRows;
            actualRows = ((List<?>) realRows).size();
            transactionActive = TransactionSynchronizationManager.isActualTransactionActive();
            long start = System.nanoTime();
            remainingAtStallNanos = deadline - start;
            // Intentionally delay only this real read response during the optional search,
            // to cross the unchanged wall-clock deadline. Do not alter application time or budget.
            long target = deadline + TimeUnit.MILLISECONDS.toNanos(20);
            while (target - System.nanoTime() > 0L) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("QA stall cancelled");
                LockSupport.parkNanos(Math.min(TimeUnit.MILLISECONDS.toNanos(50), target - System.nanoTime()));
            }
            long end = System.nanoTime();
            elapsedStallNanos = end - start;
            exceededByNanos = end - deadline;
            return realRows;
        }
    }

    @Test
    @Timeout(180)
    void actualOptionalEightSecondExpiryPersistsTheExactCompletedBaseline(CapturedOutput output) throws Exception {
        checkExactDatabase();
        String password = System.getenv("ESS_QA_OFFICER_PASSWORD");
        assertTrue(password != null && !password.isBlank(), "QA officer password must be supplied by environment");
        var fixture = createFixture();
        probe.term = fixture.term();
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
        long oldSessions = authCount();
        String loginPage = getHtml(client, "/mvc/login");
        var login = postForm(client, "/mvc/login", Map.of("username","khaothi","password",password,
                "_csrf",csrfToken(loginPage)));
        assertTrue(login.statusCode()>=300 && login.statusCode()<400,"Native officer login must redirect");
        assertTrue(URI.create(login.headers().firstValue("Location").orElseThrow()).getPath().endsWith("/mvc/dashboard"),
                "Native login should reach the dashboard, not the error form");
        assertTrue(authCount() > oldSessions, "HTTP app must authenticate against the guarded QA schema");
        String generatePage = getHtml(client, "/mvc/schedules/generate");
        Map<String,Object> form = new LinkedHashMap<>();
        form.put("_csrf",csrfToken(generatePage));
        form.put("academicTerm",fixture.term());
        form.put("startDate",fixture.day().toString());
        form.put("endDate",fixture.day().toString());
        form.put("solutionCount",1);
        form.put("organizingFacultyId",1);
        form.put("subjectIds",fixture.subjects());
        form.put("availableRoomIds",List.of(fixture.room()));
        var queued = postForm(client,"/mvc/schedules/generate",form);
        assertTrue(queued.statusCode()>=300 && queued.statusCode()<400,"Native generate form must redirect to actual job");
        String jobLocation=URI.create(queued.headers().firstValue("Location").orElseThrow()).getPath();
        var jobPath=Pattern.compile("^/(?:api/v1/)?mvc/schedules/jobs/([A-Za-z0-9_-]+)$").matcher(jobLocation);
        assertTrue(jobPath.matches(),"Unexpected native job redirect "+jobLocation);
        String job=jobPath.group(1);
        Map<String, Object> terminal = waitTerminal(job);

        assertEquals("COMPLETED", terminal.get("status"), "Durable job must complete, not roll back");
        assertEquals(0, ((Number) terminal.get("hard_violations")).intValue());
        assertEquals(1, probe.baselineCalls);
        assertNotNull(probe.baseline, "Real baseline search must produce a candidate");
        assertTrue(probe.baselinePenalty > 0.0, "Baseline must genuinely warrant optional improvement");
        assertEquals(1, probe.guidedCalls);
        assertEquals(2, probe.actualRows, "Optional search did a genuine section read of cloned pair");
        assertTrue(probe.transactionActive, "Delay is inside actual search transaction");
        assertTrue(probe.capAtEntryNanos > TimeUnit.SECONDS.toNanos(7)
                && probe.capAtEntryNanos <= TimeUnit.SECONDS.toNanos(8),
                "Original production cap must be ~8s, not a test-shortened deadline");
        assertTrue(probe.remainingAtStallNanos > 0, "Stall began before the real deadline");
        assertTrue(probe.elapsedStallNanos >= probe.remainingAtStallNanos);
        assertTrue(probe.exceededByNanos >= 0, "Actual wall-clock deadline crossed");
        assertTrue(probe.guidedEmpty, "Original optional search must return empty");
        assertTrue(output.getOut().contains("GUIDED_OPTIONAL_CAP_EXHAUSTED")
                || output.getErr().contains("GUIDED_OPTIONAL_CAP_EXHAUSTED"),
                "Require original catch marker, not an unrelated empty candidate");

        long sid = ((Number) terminal.get("schedule_id")).longValue();
        assertTrue(sid > 0);
        assertEquals(1L, number("SELECT COUNT(*) FROM exam_schedules WHERE academic_term=? AND status='DRAFT'", fixture.term()));
        assertEquals(1L, number("SELECT COUNT(*) FROM exam_schedules WHERE academic_term=?", fixture.term()));
        var storedLayout = new TransactionTemplate(tx).execute(s ->
                layout(sessions.findByExamScheduleId(sid)));
        assertEquals(probe.baseline, storedLayout, "Persisted exact room/day/slot/subject/staff/roster is the baseline");
        assertEquals(2L, number("SELECT COUNT(*) FROM student_registrations r JOIN exam_sessions s ON r.exam_session_id=s.id WHERE s.exam_schedule_id=?", sid));
        String jobPage = getHtml(client,"/mvc/schedules/jobs/"+job);
        assertTrue(jobPage.contains(job) && jobPage.contains("COMPLETED")
                && jobPage.contains("/mvc/schedules/"+sid+"/matrix"),"Native job page must match durable result");
        String report = getHtml(client,"/mvc/schedules/"+sid+"/soft-penalties");
        String scoreTag = findTagWithAttr(report,"div","data-schedule-id",Long.toString(sid));
        double penalty = ((Number) terminal.get("soft_penalties")).doubleValue();
        double fitness = ((Number) terminal.get("fitness_score")).doubleValue();
        assertTrue(penalty > 0);
        assertEquals(probe.baselinePenalty, penalty, .001);
        assertEquals(penalty, Double.parseDouble(attribute(scoreTag,"data-current-total-penalty")), .001);
        assertEquals(fitness, Double.parseDouble(attribute(scoreTag,"data-saved-fitness")), .001);
        assertEquals(fitness, Double.parseDouble(attribute(scoreTag,"data-current-fitness")), .001);
        assertEquals(fitness, Objects.requireNonNull(db.queryForObject("SELECT fitness_score FROM exam_schedules WHERE id=?", Double.class, sid)), .001);
        assertEquals(6, Pattern.compile("<tr\\b[^>]*\\bdata-sc-code=").matcher(report).results().count());
        for (int i=1;i<=6;i++) findTagWithAttr(report,"tr","data-sc-code","SC-0"+i);
        System.out.printf("GUIDED_CAP_INSTRUMENTED_RECEIPT term=%s job=%s schedule=%d baselinePenalty=%.4f capAtEntryMs=%d actualStallMs=%d overDeadlineMs=%d rows=%d layouts=1 HC=0 savedCurrentParity=true%n",
                fixture.term(), job, sid, penalty, TimeUnit.NANOSECONDS.toMillis(probe.capAtEntryNanos),
                TimeUnit.NANOSECONDS.toMillis(probe.elapsedStallNanos), TimeUnit.NANOSECONDS.toMillis(probe.exceededByNanos),
                probe.actualRows);
    }

    private void checkExactDatabase() {
        assertEquals(33382L, number("SELECT @@port"));
        assertEquals(SCHEMA, db.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(SCHEMA, db.queryForObject("SELECT SUBSTRING_INDEX(CURRENT_USER(),'@',1)", String.class));
        Path expected = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize().getParent().resolve("db");
        Path actual = Path.of(Objects.requireNonNull(db.queryForObject("SELECT @@datadir", String.class))).toAbsolutePath().normalize();
        assertEquals(expected, actual);
        assertEquals(1L, number("SELECT COUNT(*) FROM flyway_schema_history WHERE version='33' AND success=1"));
        assertEquals(31L, number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history'"));
        assertEquals(0L, number("SELECT COUNT(*) FROM solver_jobs WHERE status IN ('QUEUED','RUNNING','PROCESSING')"));
        assertEquals(6416L, number("SELECT COUNT(*) FROM student_enrollments WHERE semester_id=?", SOURCE_TERM));
        assertEquals("2052-01-08:2052-04-06", db.queryForObject("SELECT CONCAT(start_date,':',end_date) FROM exam_timeframe_configs ORDER BY id DESC LIMIT 1", String.class));
    }

    private long number(String sql, Object... args) {
        return Objects.requireNonNull(db.queryForObject(sql, Long.class, args));
    }
    private long authCount() {
        return number("SELECT COUNT(*) FROM auth_sessions a JOIN users u ON u.id=a.user_id WHERE u.username='khaothi'");
    }

    private Fixture createFixture() {
        var pairs = db.query("""
                SELECT e1.id,e2.id,e1.course_section_id,e2.course_section_id,m1.id,m2.id,
                       GREATEST(m1.default_duration,m2.default_duration)
                FROM student_enrollments e1 JOIN student_enrollments e2
                  ON e2.semester_id=e1.semester_id AND e2.student_id=e1.student_id AND e2.id>e1.id
                JOIN students st ON st.id=e1.student_id
                JOIN subjects m1 ON m1.subject_code=e1.subject_code
                JOIN subjects m2 ON m2.subject_code=e2.subject_code
                JOIN course_sections c1 ON c1.id=e1.course_section_id
                JOIN course_sections c2 ON c2.id=e2.course_section_id
                WHERE e1.semester_id=? AND e1.enrollment_type='REGULAR' AND e2.enrollment_type='REGULAR'
                  AND e1.is_eligible=1 AND e2.is_eligible=1
                  AND m1.exam_format='MULTIPLE_CHOICE' AND m2.exam_format='MULTIPLE_CHOICE' AND m1.id<>m2.id
                  AND m1.default_duration IN (60,90) AND m2.default_duration IN (60,90)
                  AND c1.active=1 AND c2.active=1 AND c1.organizing_faculty_id=1 AND c2.organizing_faculty_id=1
                  AND st.faculty IS NOT NULL AND st.class_name IS NOT NULL
                  AND UPPER(TRIM(st.faculty)) NOT IN ('','N/A','UNKNOWN')
                  AND UPPER(TRIM(st.class_name)) NOT IN ('','N/A','UNKNOWN')
                  AND LENGTH(e1.student_code)<20 ORDER BY e1.id,e2.id LIMIT 1
                """, (r, n) -> new Pair(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4),
                r.getLong(5), r.getLong(6), r.getInt(7)), SOURCE_TERM);
        assertEquals(1, pairs.size(), "v04 must contain a known regular same-student MCQ pair");
        Pair pair = pairs.getFirst();
        long frame = number("SELECT id FROM exam_timeframe_configs ORDER BY id DESC LIMIT 1");
        assertTrue(number("SELECT COUNT(*) FROM exam_slot_configs WHERE timeframe_id=? AND enabled=1 AND duration_minutes>=?", frame, pair.maxDuration()) >= 3);
        LocalDate day = null;
        for (LocalDate d = LocalDate.of(2052,1,8); !d.isAfter(LocalDate.of(2052,4,6)); d=d.plusDays(1)) {
            if (d.getDayOfWeek()==DayOfWeek.SUNDAY) continue;
            if (number("SELECT COUNT(*) FROM exam_excluded_dates WHERE timeframe_id=? AND excluded_date=?", frame, d)>0) continue;
            if (number("SELECT COUNT(*) FROM schedule_time_blocks WHERE cleared_at IS NULL AND starts_at<? AND ends_at>?", d.plusDays(1).atStartOfDay(), d.atStartOfDay())>0) continue;
            if (number("SELECT COUNT(*) FROM exam_schedules WHERE (is_locked=1 OR status IN ('PUBLISHED','LOCKED','ADJUSTED')) AND start_date<=? AND end_date>=?", d,d)>0) continue;
            day=d; break;
        }
        assertNotNull(day, "No clean v04 day");
        long room = number("SELECT id FROM rooms WHERE room_type='COMPUTER_ROOM' AND capacity>=1 AND is_active=1 ORDER BY id LIMIT 1");
        String term = "QA8CAP"+UUID.randomUUID().toString().replace("-", "").substring(0,10);
        assertEquals(0L, number("SELECT COUNT(*) FROM student_enrollments WHERE semester_id=?", term));
        new TransactionTemplate(tx).executeWithoutResult(s -> {
            cloneEnrollment(term, term+"1", pair.firstSection(), pair.firstEnrollment());
            cloneEnrollment(term, term+"2", pair.secondSection(), pair.secondEnrollment());
        });
        assertEquals(2L, number("SELECT COUNT(*) FROM student_enrollments WHERE semester_id=? AND enrollment_type='REGULAR' AND is_eligible=1", term));
        return new Fixture(term, day, room, List.of(pair.firstSubject(), pair.secondSubject()));
    }

    private void cloneEnrollment(String term, String code, long fromSection, long fromEnrollment) {
        assertEquals(1, db.update("""
                INSERT INTO course_sections(term_code,subject_id,course_class_code,organizing_faculty_id,teaching_revision,active)
                SELECT ?,subject_id,?,organizing_faculty_id,teaching_revision,active FROM course_sections WHERE id=?
                """, term, code, fromSection));
        long id = number("SELECT LAST_INSERT_ID()");
        db.update("""
                INSERT INTO course_teaching_assignments(section_id,invigilator_id)
                SELECT ?,invigilator_id FROM course_teaching_assignments WHERE section_id=?
                """, id, fromSection);
        assertEquals(1, db.update("""
                INSERT INTO student_enrollments(student_id,student_code,subject_code,subject_name,subject_faculty,
                    course_class_code,semester_id,enrollment_type,flag_reason,is_manually_overridden,is_eligible,course_section_id)
                SELECT student_id,student_code,subject_code,subject_name,subject_faculty,?,?,'REGULAR',NULL,0,1,?
                FROM student_enrollments WHERE id=?
                """, code,term,id,fromEnrollment));
    }

    private Map<String,Object> waitTerminal(String job) throws InterruptedException {
        long stop = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < stop) {
            var rows = db.queryForList("SELECT status,schedule_id,hard_violations,soft_penalties,fitness_score FROM solver_jobs WHERE job_id=?", job);
            if (rows.size()==1 && !List.of("PROCESSING","RUNNING","QUEUED").contains(rows.getFirst().get("status")))
                return rows.getFirst();
            Thread.sleep(200);
        }
        fail("No durable terminal Solver job in 90s: "+job);
        return Map.of();
    }

    private String getHtml(HttpClient client,String route) throws Exception {
        var response=client.send(HttpRequest.newBuilder(URI.create(BASE+route))
                .timeout(Duration.ofSeconds(30)).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,response.statusCode(),"Native GET "+route);
        return response.body();
    }

    private HttpResponse<String> postForm(HttpClient client,String route,Map<String,?> fields) throws Exception {
        StringBuilder data=new StringBuilder();
        fields.forEach((key,value)->{
            if(value instanceof Iterable<?> values) {
                for(Object v:values) appendFormField(data,key,v);
            } else appendFormField(data,key,value);
        });
        return client.send(HttpRequest.newBuilder(URI.create(BASE+route)).timeout(Duration.ofSeconds(30))
                .header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(data.toString())).build(),HttpResponse.BodyHandlers.ofString());
    }

    private static void appendFormField(StringBuilder data,String key,Object value) {
        if(!data.isEmpty())data.append('&');
        data.append(URLEncoder.encode(key,StandardCharsets.UTF_8)).append('=')
                .append(URLEncoder.encode(Objects.toString(value,""),StandardCharsets.UTF_8));
    }

    private static String csrfToken(String html) {
        return attribute(findTagWithAttr(html,"input","name","_csrf"),"value");
    }

    private static String findTagWithAttr(String html,String tagName,String key,String value) {
        var tags=Pattern.compile("<"+tagName+"\\b[^>]*>",Pattern.CASE_INSENSITIVE).matcher(html);
        while(tags.find()) {
            String tag=tags.group();
            if(value.equals(optionalAttribute(tag,key)))return tag;
        }
        fail("Missing native HTML "+tagName+" ["+key+"="+value+"]");
        return "";
    }

    private static String optionalAttribute(String tag,String key) {
        var attr=Pattern.compile("(?:^|\\s)"+Pattern.quote(key)+"\\s*=\\s*([\"'])(.*?)\\1",
                Pattern.CASE_INSENSITIVE).matcher(tag);
        return attr.find()?attr.group(2):null;
    }

    private static String attribute(String tag,String key) {
        String value=optionalAttribute(tag,key);
        assertNotNull(value,"Missing native HTML attribute "+key);
        assertFalse(value.isBlank(),"Empty native HTML attribute "+key);
        return value;
    }
}
