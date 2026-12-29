package com.ess.modules.portal.service;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.portal.dto.PublishEmailQueueSummaryDTO;
import com.ess.modules.portal.dto.Reminder24hSummaryDTO;
import com.ess.modules.portal.entity.NotificationDispatchLog;
import com.ess.modules.portal.repository.NotificationDispatchLogRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-55][ESS-260][ESS-65][ESS-264] EmailNotificationService Unit Tests")
class EmailNotificationServiceTest {

    @Mock
    private ExamSessionRepository examSessionRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationDispatchLogRepository logRepository;

    @Mock
    private ExamTimeframeConfigRepository timeframeConfigRepository;

    @Mock
    private MailDeliveryClient mailDeliveryClient;

    @Mock
    private JavaMailSender javaMailSender;

    private EmailNotificationService service;

    @BeforeEach
    void setUp() {
        service = new EmailNotificationService();
        service.setExamSessionRepository(examSessionRepository);
        service.setUserRepository(userRepository);
        service.setNotificationDispatchLogRepository(logRepository);
        service.setExamTimeframeConfigRepository(timeframeConfigRepository);
        service.setMailDeliveryClient(mailDeliveryClient);
        service.setRetryBackoffMs(0L);
    }

    private ExamSession buildPublishedSession(Long scheduleId, Long sessionId, LocalDate examDate, int timeSlot) {
        ExamSchedule schedule = ExamSchedule.builder()
                .id(scheduleId)
                .academicTerm("HK1 2026-2027")
                .status("PUBLISHED")
                .isLocked(true)
                .startDate(examDate.minusDays(2))
                .endDate(examDate.plusDays(5))
                .build();
        Room room = Room.builder().id(10L).roomCode("A201").capacity(40).build();
        Subject subject = Subject.builder()
                .id(20L)
                .subjectCode("IT3011")
                .subjectName("Cấu trúc dữ liệu")
                .build();
        Invigilator inv1 = Invigilator.builder()
                .id(1L).teacherCode("GV001").fullName("Nguyễn Văn Nam").email("gv001@qnu.edu.vn").build();
        Invigilator inv2 = Invigilator.builder()
                .id(2L).teacherCode("GV002").fullName("Trần Thị Lan").email("gv002@qnu.edu.vn").build();

        ExamSession session = ExamSession.builder()
                .id(sessionId)
                .examSchedule(schedule)
                .room(room)
                .subject(subject)
                .examDate(examDate)
                .timeSlot(timeSlot)
                .durationMinutes(90)
                .status("SCHEDULED")
                .invigilators(new ArrayList<>(List.of(inv1, inv2)))
                .registrations(new ArrayList<>())
                .build();

        session.getRegistrations().add(StudentRegistration.builder()
                .id(100L)
                .examSession(session)
                .mssv("4651050001")
                .fullName("Lê Hoàng An")
                .classGroup("CNTT46A")
                .sbd("HK126_A201_001")
                .seatNumber(1)
                .build());
        return session;
    }

    @Test
    @DisplayName("[ESS-260] sendPublicationNotification delivers emails via JavaMailSender and persists SENT logs")
    void sendPublicationNotification_WithJavaMailSender_SendsSuccessfullyAndPersistsSentLogs() {
        MailDeliveryClient.DefaultMailDeliveryClient defaultClient = new MailDeliveryClient.DefaultMailDeliveryClient();
        defaultClient.setJavaMailSender(javaMailSender);
        service.setMailDeliveryClient(defaultClient);

        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        ExamSession session = buildPublishedSession(1L, 100L, LocalDate.of(2026, 12, 20), 1);
        when(examSessionRepository.findByExamScheduleId(1L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPublicationNotification(1L);

        verify(javaMailSender, times(3)).send(any(MimeMessage.class));
        ArgumentCaptor<NotificationDispatchLog> captor = ArgumentCaptor.forClass(NotificationDispatchLog.class);
        verify(logRepository, atLeast(3)).save(captor.capture());

        List<NotificationDispatchLog> finalLogs = captor.getAllValues().stream()
                .filter(l -> "SENT".equals(l.getStatus()))
                .distinct()
                .toList();
        assertEquals(3, finalLogs.size());
        assertTrue(finalLogs.stream().allMatch(l -> l.getRetryCount() == 0));
        assertTrue(finalLogs.stream().anyMatch(l -> "4651050001@student.qnu.edu.vn".equals(l.getRecipient())));
        assertTrue(finalLogs.stream().anyMatch(l -> "gv001@qnu.edu.vn".equals(l.getRecipient())));
        assertTrue(finalLogs.stream().anyMatch(l -> "gv002@qnu.edu.vn".equals(l.getRecipient())));
    }

    @Test
    @DisplayName("[ESS-260] Network failure retries automatically up to 3 attempts then marks FAILED with retryCount=3")
    void sendPublicationNotification_WhenNetworkFailsPersistently_Retries3TimesThenMarksFailed() {
        MailDeliveryClient.DefaultMailDeliveryClient defaultClient = new MailDeliveryClient.DefaultMailDeliveryClient();
        defaultClient.setJavaMailSender(javaMailSender);
        service.setMailDeliveryClient(defaultClient);

        when(javaMailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("SMTP timeout")).when(javaMailSender).send(any(MimeMessage.class));

        ExamSession session = buildPublishedSession(2L, 200L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(2L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPublicationNotification(2L);

        verify(javaMailSender, times(3)).send(any(MimeMessage.class));
        ArgumentCaptor<NotificationDispatchLog> captor = ArgumentCaptor.forClass(NotificationDispatchLog.class);
        verify(logRepository, atLeastOnce()).save(captor.capture());

        NotificationDispatchLog failedLog = captor.getAllValues().stream()
                .filter(l -> "FAILED".equals(l.getStatus()))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertEquals("FAILED", failedLog.getStatus());
        assertEquals(3, failedLog.getRetryCount());
        assertNotNull(failedLog.getErrorMessage());
        assertTrue(failedLog.getErrorMessage().contains("SMTP timeout"));
    }

    @Test
    @DisplayName("[ESS-260] Transient failure recovering on 2nd attempt marks SENT with retryCount=1")
    void sendPublicationNotification_WhenSucceedsOnSecondAttempt_MarksSentWithRetryCount1() {
        ExamSession session = buildPublishedSession(3L, 300L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(3L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicInteger attempts = new AtomicInteger();
        doAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) {
                throw new RuntimeException("Temporary connection reset");
            }
            return null;
        }).when(mailDeliveryClient).send(anyString(), anyString(), anyString());

        service.sendPublicationNotification(3L);

        assertEquals(2, attempts.get());
        ArgumentCaptor<NotificationDispatchLog> captor = ArgumentCaptor.forClass(NotificationDispatchLog.class);
        verify(logRepository, atLeastOnce()).save(captor.capture());

        NotificationDispatchLog sentLog = captor.getAllValues().stream()
                .filter(l -> "SENT".equals(l.getStatus()))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertEquals("SENT", sentLog.getStatus());
        assertEquals(1, sentLog.getRetryCount());
        assertNull(sentLog.getErrorMessage());
    }

    @Test
    @DisplayName("[ESS-260] Transient failure recovering on 3rd attempt marks SENT with retryCount=2")
    void sendPublicationNotification_WhenSucceedsOnThirdAttempt_MarksSentWithRetryCount2() {
        ExamSession session = buildPublishedSession(4L, 400L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(4L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicInteger attempts = new AtomicInteger();
        doAnswer(inv -> {
            if (attempts.incrementAndGet() < 3) {
                throw new RuntimeException("421 Try again later");
            }
            return null;
        }).when(mailDeliveryClient).send(anyString(), anyString(), anyString());

        service.sendPublicationNotification(4L);

        assertEquals(3, attempts.get());
        ArgumentCaptor<NotificationDispatchLog> captor = ArgumentCaptor.forClass(NotificationDispatchLog.class);
        verify(logRepository, atLeastOnce()).save(captor.capture());

        NotificationDispatchLog sentLog = captor.getAllValues().stream()
                .filter(l -> "SENT".equals(l.getStatus()))
                .reduce((first, second) -> second)
                .orElseThrow();
        assertEquals("SENT", sentLog.getStatus());
        assertEquals(2, sentLog.getRetryCount());
    }

    @Test
    @DisplayName("[ESS-260] Batch queue processes more than BATCH_SIZE recipients without dropping any email")
    void sendPublicationNotification_WithLargeBatch_DeliversAllRecipientsInBatches() {
        ExamSession session = buildPublishedSession(5L, 500L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        session.getRegistrations().clear();
        for (int i = 1; i <= 65; i++) {
            session.getRegistrations().add(StudentRegistration.builder()
                    .id((long) i)
                    .examSession(session)
                    .mssv(String.format("465105%04d", i))
                    .fullName("Sinh Viên " + i)
                    .classGroup("CNTT46A")
                    .build());
        }
        when(examSessionRepository.findByExamScheduleId(5L)).thenReturn(List.of(session));
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPublicationNotification(5L);

        verify(mailDeliveryClient, times(65)).send(endsWith("@student.qnu.edu.vn"), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-260] Deduplicates emails across multiple sessions and prefers UserRepository email")
    void sendPublicationNotification_DeduplicatesAcrossSessionsAndPrefersUserEmail() {
        ExamSession s1 = buildPublishedSession(6L, 601L, LocalDate.of(2026, 12, 20), 1);
        ExamSession s2 = buildPublishedSession(6L, 602L, LocalDate.of(2026, 12, 21), 2);
        when(examSessionRepository.findByExamScheduleId(6L)).thenReturn(List.of(s1, s2));
        when(userRepository.findByUsername("4651050001"))
                .thenReturn(Optional.of(User.builder().username("4651050001").email("an.le@qnu.edu.vn").build()));
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPublicationNotification(6L);

        verify(mailDeliveryClient, times(1)).send(eq("an.le@qnu.edu.vn"), anyString(), anyString());
        verify(mailDeliveryClient, times(1)).send(eq("gv001@qnu.edu.vn"), anyString(), anyString());
        verify(mailDeliveryClient, times(1)).send(eq("gv002@qnu.edu.vn"), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-260] getPublishQueueSummary returns sent, pending, failed counts and recentLogs matching FE DTO")
    void getPublishQueueSummary_ReturnsAccurateCountsAndRecentLogs() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 8, 30);
        when(logRepository.countByNotificationTypeAndStatus("PUBLISH", "SENT")).thenReturn(120L);
        when(logRepository.countByNotificationTypeAndStatus("PUBLISH", "PENDING")).thenReturn(5L);
        when(logRepository.countByNotificationTypeAndStatus("PUBLISH", "FAILED")).thenReturn(2L);
        when(logRepository.findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc("PUBLISH"))
                .thenReturn(List.of(
                        NotificationDispatchLog.builder()
                                .id(11L)
                                .scheduleId(1L)
                                .notificationType("PUBLISH")
                                .recipient("4651050001@student.qnu.edu.vn")
                                .recipientRole("STUDENT")
                                .subject("[ESS] Thông báo lịch thi chính thức #1")
                                .status("FAILED")
                                .retryCount(3)
                                .errorMessage("SMTP 550")
                                .dispatchedAt(now)
                                .updatedAt(now)
                                .build()
                ));

        PublishEmailQueueSummaryDTO summary = service.getPublishQueueSummary();

        assertEquals(120L, summary.getSentCount());
        assertEquals(5L, summary.getPendingCount());
        assertEquals(2L, summary.getFailedCount());
        assertEquals(1, summary.getRecentLogs().size());
        assertEquals("4651050001@student.qnu.edu.vn", summary.getRecentLogs().get(0).getRecipientEmail());
        assertEquals("FAILED", summary.getRecentLogs().get(0).getStatus());
        assertEquals(3, summary.getRecentLogs().get(0).getRetryCount());
        assertEquals("SMTP 550", summary.getRecentLogs().get(0).getErrorMessage());
    }

    @Test
    @DisplayName("[ESS-260] retryFailedPublishEmails re-enqueues FAILED logs and updates them to SENT on success")
    void retryFailedPublishEmails_RequeuesFailedLogsAndMarksSent() {
        NotificationDispatchLog failedLog = NotificationDispatchLog.builder()
                .id(77L)
                .scheduleId(1L)
                .notificationType("PUBLISH")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .subject("[ESS] Thông báo lịch thi chính thức #1")
                .body("Nội dung lịch thi #1")
                .status("FAILED")
                .retryCount(3)
                .errorMessage("SMTP timeout")
                .dispatchedAt(LocalDateTime.now().minusMinutes(5))
                .updatedAt(LocalDateTime.now().minusMinutes(5))
                .build();

        when(logRepository.findByNotificationTypeAndStatusOrderByIdAsc("PUBLISH", "FAILED"))
                .thenReturn(List.of(failedLog));
        when(logRepository.claimFailedLogForRetry(eq(77L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.claimPendingPublishForDelivery(eq(77L), eq(1L), eq(2L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(77L), eq(2L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);

        int retried = service.retryFailedPublishEmails();
        service.getLastAsyncDispatch().join();

        assertEquals(1, retried);
        verify(logRepository).claimFailedLogForRetry(eq(77L), any(LocalDateTime.class));
        verify(mailDeliveryClient, times(1))
                .send("4651050001@student.qnu.edu.vn", "[ESS] Thông báo lịch thi chính thức #1", "Nội dung lịch thi #1");
        assertEquals("SENT", failedLog.getStatus());
        assertNull(failedLog.getErrorMessage());
    }

    @Test
    @DisplayName("[ESS-260] When MailDeliveryClient is null, records FAILED without throwing")
    void sendPublicationNotification_WhenMailClientNull_MarksFailedWithoutException() {
        service.setMailDeliveryClient(null);
        ExamSession session = buildPublishedSession(8L, 800L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(8L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> service.sendPublicationNotification(8L));
        List<EmailNotificationService.NotificationDispatchRecord> records = service.getDispatchedNotifications(8L);
        assertEquals(1, records.size());
        assertEquals("FAILED", records.get(0).status());
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders has @Scheduled(cron = '0 0 * * * *') annotation")
    void scanAndSend24hReminders_HasHourlyCronAnnotation() throws NoSuchMethodException {
        Method method = EmailNotificationService.class.getMethod("scanAndSend24hReminders");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);
        assertNotNull(scheduled, "scanAndSend24hReminders must be annotated with @Scheduled");
        assertEquals("0 0 * * * *", scheduled.cron());
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders sends summary with SBD for students and co-invigilator for lecturers")
    void scanAndSend24hReminders_In24hWindow_SendsSummaryWithSbdAndCoInvigilator() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(10L, 1001L, LocalDate.of(2026, 12, 20), 1);
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                eq("REMINDER_24H"), eq(1001L), anyString(), eq("SENT"))).thenReturn(false);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(3, sent);

        ArgumentCaptor<String> studentBody = ArgumentCaptor.forClass(String.class);
        verify(mailDeliveryClient).send(eq("4651050001@student.qnu.edu.vn"), contains("Nhắc lịch thi"), studentBody.capture());
        String sBody = studentBody.getValue();
        assertTrue(sBody.contains("Cấu trúc dữ liệu"), "Student reminder must include subject name");
        assertTrue(sBody.contains("20/12/2026"), "Student reminder must include exam date");
        assertTrue(sBody.contains("Ca 1 (07:00-08:30)"), "Student reminder must include time slot");
        assertTrue(sBody.contains("A201"), "Student reminder must include room");
        assertTrue(sBody.contains("HK126_A201_001"), "Student reminder must include SBD");

        ArgumentCaptor<String> inv1Body = ArgumentCaptor.forClass(String.class);
        verify(mailDeliveryClient).send(eq("gv001@qnu.edu.vn"), contains("Nhắc lịch coi thi"), inv1Body.capture());
        String iBody = inv1Body.getValue();
        assertTrue(iBody.contains("Cấu trúc dữ liệu"), "Invigilator reminder must include subject");
        assertTrue(iBody.contains("A201"), "Invigilator reminder must include room");
        assertTrue(iBody.contains("Trần Thị Lan"), "Invigilator reminder must include co-invigilator name");
        assertFalse(iBody.contains("Bạn cùng coi thi: Nguyễn Văn Nam"), "Invigilator must not list self as co-invigilator");
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders skips DRAFT/ARCHIVED schedules and sessions outside 24h window")
    void scanAndSend24hReminders_SkipsNonPublishedAndOutsideWindowSessions() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);

        ExamSession draftSession = buildPublishedSession(11L, 1101L, LocalDate.of(2026, 12, 20), 1);
        draftSession.getExamSchedule().setStatus("DRAFT");

        ExamSession archivedSession = buildPublishedSession(12L, 1102L, LocalDate.of(2026, 12, 20), 1);
        archivedSession.getExamSchedule().setStatus("ARCHIVED");

        ExamSession tooSoon = buildPublishedSession(13L, 1103L, LocalDate.of(2026, 12, 19), 3);
        ExamSession tooFar = buildPublishedSession(14L, 1104L, LocalDate.of(2026, 12, 21), 1);
        ExamSession past = buildPublishedSession(15L, 1105L, LocalDate.of(2026, 12, 18), 1);

        when(examSessionRepository.findAll()).thenReturn(List.of(draftSession, archivedSession, tooSoon, tooFar, past));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(0, sent);
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders called twice for same session prevents duplicate emails")
    void scanAndSend24hReminders_CalledTwice_PreventsDuplicateEmails() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(20L, 2001L, LocalDate.of(2026, 12, 20), 1);
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                eq("REMINDER_24H"), eq(2001L), anyString(), eq("SENT"))).thenReturn(false);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int firstRun = service.scanAndSend24hReminders(referenceNow, null);
        int secondRun = service.scanAndSend24hReminders(referenceNow.plusMinutes(30), null);

        assertEquals(3, firstRun);
        assertEquals(0, secondRun);
        verify(mailDeliveryClient, times(3)).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders respects DB SENT log to prevent duplicates across restarts")
    void scanAndSend24hReminders_WhenDbLogAlreadySent_SkipsDuplicateRecipient() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(21L, 2101L, LocalDate.of(2026, 12, 20), 1);
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 2101L, "4651050001@student.qnu.edu.vn", "SENT")).thenReturn(true);
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 2101L, "gv001@qnu.edu.vn", "SENT")).thenReturn(false);
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 2101L, "gv002@qnu.edu.vn", "SENT")).thenReturn(true);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(1, sent);
        verify(mailDeliveryClient, times(1)).send(eq("gv001@qnu.edu.vn"), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders honors custom ExamSlotConfig startTime for 24h window and email body")
    void scanAndSend24hReminders_WithCustomSlotStartTime_UsesConfiguredStartTime() {
        ExamTimeframeConfig cfg = ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 15))
                .endDate(LocalDate.of(2026, 12, 30))
                .slots(List.of(ExamSlotConfig.builder()
                        .slotNumber(1)
                        .label("Ca 1")
                        .startTime(LocalTime.of(8, 0))
                        .durationMinutes(90)
                        .enabled(true)
                        .build()))
                .build();
        when(timeframeConfigRepository.findAll()).thenReturn(List.of(cfg));

        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 8, 0);
        ExamSession session = buildPublishedSession(22L, 2201L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                eq("REMINDER_24H"), eq(2201L), anyString(), eq("SENT"))).thenReturn(false);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(1, sent);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(mailDeliveryClient).send(eq("4651050001@student.qnu.edu.vn"), anyString(), bodyCaptor.capture());
        assertTrue(bodyCaptor.getValue().contains("Ca 1 (08:00-09:30)"));
    }

    @Test
    @DisplayName("[ESS-264] scanAndSend24hReminders filters by termId (scheduleId) when provided")
    void scanAndSend24hReminders_WithTermFilter_OnlyScansTargetSchedule() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession s1 = buildPublishedSession(30L, 3001L, LocalDate.of(2026, 12, 20), 1);
        s1.setInvigilators(new ArrayList<>());
        ExamSession s2 = buildPublishedSession(31L, 3002L, LocalDate.of(2026, 12, 20), 1);
        s2.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(30L)).thenReturn(List.of(s1));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                eq("REMINDER_24H"), eq(3001L), anyString(), eq("SENT"))).thenReturn(false);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int sent = service.scanAndSend24hReminders(referenceNow, 30L);

        assertEquals(1, sent);
        verify(examSessionRepository, never()).findAll();
    }

    @Test
    @DisplayName("[ESS-264] getReminder24hSummary returns sentTodayCount, lastScanAt and history items matching FE DTO")
    void getReminder24hSummary_ReturnsAccurateStatsAndHistory() {
        LocalDateTime dispatchedAt = LocalDateTime.of(2026, 12, 19, 7, 5);
        when(logRepository.countByNotificationTypeAndStatusAndDispatchedAtGreaterThanEqual(
                eq("REMINDER_24H"), eq("SENT"), any(LocalDateTime.class))).thenReturn(15L);
        when(logRepository.findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc("REMINDER_24H"))
                .thenReturn(List.of(NotificationDispatchLog.builder()
                        .id(90L)
                        .scheduleId(10L)
                        .sessionId(1001L)
                        .notificationType("REMINDER_24H")
                        .recipient("4651050001@student.qnu.edu.vn")
                        .recipientRole("STUDENT")
                        .subject("[ESS] Nhắc lịch thi")
                        .examLabel("IT3011 - Cấu trúc dữ liệu | 20/12/2026 | Ca 1 (07:00-08:30) | Phòng A201")
                        .status("SENT")
                        .dispatchedAt(dispatchedAt)
                        .updatedAt(dispatchedAt)
                        .build()));

        Reminder24hSummaryDTO summary = service.getReminder24hSummary();

        assertEquals(15L, summary.getSentTodayCount());
        assertEquals(1, summary.getHistory().size());
        assertEquals("4651050001@student.qnu.edu.vn", summary.getHistory().get(0).getRecipientEmail());
        assertTrue(summary.getHistory().get(0).getExamLabel().contains("IT3011"));
        assertEquals("SENT", summary.getHistory().get(0).getStatus());
        assertEquals("2026-12-19 07:05:00", summary.getHistory().get(0).getSentAt());
    }

    @Test
    @DisplayName("[ESS-260] Active transaction dispatches publish emails asynchronously after commit without blocking caller")
    void sendPublicationNotification_InsideActiveTransaction_DispatchesAsyncAfterCommit() throws Exception {
        ExamSession session = buildPublishedSession(50L, 5001L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(50L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.sendPublicationNotification(50L);
            verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());

            for (org.springframework.transaction.support.TransactionSynchronization sync :
                    org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            service.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);

            assertTrue(service.getQueuedScheduleNotifications().contains(50L));
            verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("[ESS-260] Edge cases: null scheduleId, empty retry queue, invigilator email fallbacks, DB dispatch lookup")
    void publishQueueEdgeCases_HandledGracefully() {
        service.setRetryBackoffMs(1L);
        service.sendPublicationNotification(null);
        assertTrue(service.getDispatchedNotifications(null).isEmpty());

        when(logRepository.findByNotificationTypeAndStatusOrderByIdAsc("PUBLISH", "FAILED")).thenReturn(List.of());
        assertEquals(0, service.retryFailedPublishEmails());

        ExamSession session = buildPublishedSession(60L, 6001L, LocalDate.of(2026, 12, 20), 1);
        session.setRegistrations(new ArrayList<>());
        Invigilator noEmailFromUser = Invigilator.builder().id(9L).teacherCode("GV009").fullName("GV Chín").email("").build();
        Invigilator noEmailFallback = Invigilator.builder().id(10L).teacherCode("GV010").fullName("GV Mười").email(null).build();
        session.setInvigilators(new ArrayList<>(List.of(noEmailFromUser, noEmailFallback)));
        when(examSessionRepository.findByExamScheduleId(60L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("GV009"))
                .thenReturn(Optional.of(User.builder().username("GV009").email("gv009.custom@qnu.edu.vn").build()));
        when(userRepository.findByUsername("GV010")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        service.sendPublicationNotification(60L);

        verify(mailDeliveryClient).send(eq("gv009.custom@qnu.edu.vn"), anyString(), anyString());
        verify(mailDeliveryClient).send(eq("gv010@qnu.edu.vn"), anyString(), anyString());

        when(logRepository.findByScheduleIdOrderByIdAsc(60L)).thenReturn(List.of(
                NotificationDispatchLog.builder()
                        .scheduleId(60L).recipient("gv009.custom@qnu.edu.vn").recipientRole("INVIGILATOR")
                        .subject("[ESS]").status("SENT").dispatchedAt(LocalDateTime.now()).build()
        ));
        assertEquals(1, service.getDispatchedNotifications(60L).size());
    }

    @Test
    @DisplayName("[ESS-264] Cron entrypoint, manual trigger, solo invigilator label, and failed reminder delivery isolation")
    void reminder24hEdgeCases_CronManualTriggerAndDeliveryFailure() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(70L, 7001L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>(List.of(session.getInvigilators().get(0))));
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                eq("REMINDER_24H"), eq(7001L), anyString(), eq("SENT"))).thenReturn(false);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        doThrow(new RuntimeException("Mailbox full"))
                .when(mailDeliveryClient).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(1, sent, "Failure for student must not block invigilator reminder");
        ArgumentCaptor<String> invBody = ArgumentCaptor.forClass(String.class);
        verify(mailDeliveryClient).send(eq("gv001@qnu.edu.vn"), anyString(), invBody.capture());
        assertTrue(invBody.getValue().contains("Chưa phân công"));

        when(examSessionRepository.findAll()).thenReturn(List.of());
        assertDoesNotThrow(() -> service.scanAndSend24hReminders());
        Reminder24hSummaryDTO triggered = service.triggerManual24hReminderScan(null);
        assertNotNull(triggered.getLastScanAt());
    }

    @ParameterizedTest
    @CsvSource({"1,1,Không yêu cầu", "2,1,Không yêu cầu", "3,1,Chưa phân công", "3,2,GV002"})
    void mcqReminderUsesPublishedSnapshotAndActualPartner(int version, int assigned, String expectedPartner) {
        var referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        var session = buildPublishedSession(71L, 7101L, LocalDate.of(2026, 12, 20), 1);
        session.getExamSchedule().setPolicyVersion(version);
        session.getSubject().setExamFormat("MULTIPLE_CHOICE");
        session.getInvigilators().forEach(i -> i.setDepartmentId(7L));
        if (assigned == 1) session.setInvigilators(new ArrayList<>(List.of(session.getInvigilators().getFirst())));
        session.setRegistrations(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        assertEquals(assigned, service.scanAndSend24hReminders(referenceNow, null));
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mailDeliveryClient).send(eq("gv001@qnu.edu.vn"), anyString(), body.capture());
        assertTrue(body.getValue().contains(expectedPartner));
        if (version == 3) assertFalse(body.getValue().contains("Không yêu cầu"));
        if (assigned == 2) {
            var secondBody = ArgumentCaptor.forClass(String.class);
            verify(mailDeliveryClient).send(eq("gv002@qnu.edu.vn"), anyString(), secondBody.capture());
            assertTrue(secondBody.getValue().contains("GV001"));
        }
    }

    @Test
    void unsupportedPolicyDoesNotDispatchMisleadingReminders() {
        var session = buildPublishedSession(72L, 7201L, LocalDate.of(2026, 12, 20), 1);
        session.getExamSchedule().setPolicyVersion(99);
        session.getSubject().setExamFormat("MULTIPLE_CHOICE");
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        assertEquals(0, service.scanAndSend24hReminders(LocalDateTime.of(2026, 12, 19, 7, 0), null));
        verifyNoInteractions(mailDeliveryClient, logRepository);
    }

    @Test
    @DisplayName("[ESS-260][ESS-264] Summary endpoints safely return defaults when repository is not wired")
    void summaries_WhenRepositoryNull_ReturnEmptyDefaults() {
        EmailNotificationService bare = new EmailNotificationService();
        PublishEmailQueueSummaryDTO queue = bare.getPublishQueueSummary();
        Reminder24hSummaryDTO rem = bare.getReminder24hSummary();
        assertEquals(0, queue.getSentCount());
        assertEquals(0, rem.getSentTodayCount());
        assertEquals(0, bare.retryFailedPublishEmails());
        assertEquals(0, bare.scanAndSend24hReminders(LocalDateTime.now(), null));
    }

    @Test
    @DisplayName("[ESS-264][Review #1] Concurrent 24h reminder scans send strictly once per recipient")
    void scanAndSend24hReminders_ConcurrentScans_SendsOnlyOncePerRecipient() throws Exception {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(80L, 8001L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        AtomicInteger smtpCalls = new AtomicInteger();
        java.util.concurrent.CountDownLatch inSmtp = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseSmtp = new java.util.concurrent.CountDownLatch(1);
        doAnswer(inv -> {
            smtpCalls.incrementAndGet();
            inSmtp.countDown();
            releaseSmtp.await(3, java.util.concurrent.TimeUnit.SECONDS);
            return null;
        }).when(mailDeliveryClient).send(anyString(), anyString(), anyString());

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Integer> first = pool.submit(() -> service.scanAndSend24hReminders(referenceNow, null));
            assertTrue(inSmtp.await(3, java.util.concurrent.TimeUnit.SECONDS), "First thread should enter SMTP delivery");

            java.util.concurrent.Future<Integer> second = pool.submit(() -> service.scanAndSend24hReminders(referenceNow, null));
            assertEquals(0, second.get(3, java.util.concurrent.TimeUnit.SECONDS),
                    "Concurrent scan must skip recipient already claimed in-flight");

            releaseSmtp.countDown();
            assertEquals(1, first.get(3, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1, smtpCalls.get(), "SMTP must be invoked strictly once across concurrent scans");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("[ESS-264][Review #1] Claims PENDING in DB before SMTP and skips sending when DB unique constraint rejects claim")
    void scanAndSend24hReminders_WhenDbUniqueConstraintRejectsClaim_SkipsSmtp() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(81L, 8101L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Duplicate entry for uk_notif_logs_reminder_dedup"));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(0, sent);
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264][Review #1] Persists PENDING claim via saveAndFlush strictly BEFORE invoking SMTP send")
    void scanAndSend24hReminders_ClaimsPendingBeforeInvokingSmtp() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(82L, 8201L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> {
            NotificationDispatchLog logArg = inv.getArgument(0);
            assertEquals("PENDING", logArg.getStatus(), "Atomic claim must persist PENDING status before SMTP");
            return logArg;
        });
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(1, sent);
        org.mockito.InOrder inOrder = inOrder(logRepository, mailDeliveryClient);
        inOrder.verify(logRepository).saveAndFlush(any(NotificationDispatchLog.class));
        inOrder.verify(mailDeliveryClient).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        inOrder.verify(logRepository).save(argThat(l -> "SENT".equals(l.getStatus())));
    }

    @Test
    @DisplayName("[ESS-260][Review #4] retryFailedPublishEmails also requeues stale PENDING logs whose lease expired")
    void retryFailedPublishEmails_AlsoRequeuesStalePendingLogs() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 10, 0);
        NotificationDispatchLog stalePending = NotificationDispatchLog.builder()
                .id(88L)
                .scheduleId(1L)
                .notificationType("PUBLISH")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .subject("[ESS] Thông báo lịch thi chính thức #1")
                .body("Nội dung lịch thi #1")
                .status("PENDING")
                .retryCount(0)
                .dispatchedAt(now.minusMinutes(20))
                .updatedAt(now.minusMinutes(20))
                .build();

        when(logRepository.findByNotificationTypeAndStatusOrderByIdAsc("PUBLISH", "FAILED"))
                .thenReturn(List.of());
        when(logRepository.findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(
                eq("PUBLISH"), eq("PENDING"), any(LocalDateTime.class)))
                .thenReturn(List.of(stalePending));
        when(logRepository.reclaimStalePendingLog(eq(88L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(logRepository.claimPendingPublishForDelivery(eq(88L), eq(1L), eq(2L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(88L), eq(2L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);

        int retried = service.retryFailedPublishEmails(now);
        service.getLastAsyncDispatch().join();

        assertEquals(1, retried);
        verify(mailDeliveryClient, times(1))
                .send("4651050001@student.qnu.edu.vn", "[ESS] Thông báo lịch thi chính thức #1", "Nội dung lịch thi #1");
        assertEquals("SENT", stalePending.getStatus());
    }

    @Test
    @DisplayName("[ESS-260][Review #4] Startup recovery requeues stale PENDING publish emails after crash/restart")
    void recoverStalePendingPublishEmails_RequeuesOrphanedPendingLogs() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 10, 0);
        NotificationDispatchLog orphaned = NotificationDispatchLog.builder()
                .id(89L)
                .scheduleId(2L)
                .notificationType("PUBLISH")
                .recipient("gv001@qnu.edu.vn")
                .recipientRole("INVIGILATOR")
                .subject("[ESS] Thông báo lịch coi thi #2")
                .body("Nội dung coi thi #2")
                .status("PENDING")
                .dispatchedAt(now.minusMinutes(15))
                .updatedAt(now.minusMinutes(15))
                .build();

        when(logRepository.findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(
                eq("PUBLISH"), eq("PENDING"), any(LocalDateTime.class)))
                .thenReturn(List.of(orphaned));
        when(logRepository.reclaimStalePendingLog(eq(89L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(logRepository.claimPendingPublishForDelivery(eq(89L), eq(1L), eq(2L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(89L), eq(2L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);

        int recovered = service.recoverStalePendingPublishEmails(now);

        assertEquals(1, recovered);
        verify(mailDeliveryClient, times(1))
                .send("gv001@qnu.edu.vn", "[ESS] Thông báo lịch coi thi #2", "Nội dung coi thi #2");
        assertEquals("SENT", orphaned.getStatus());
    }

    @Test
    @DisplayName("[ESS-264][Review #4] Active non-expired PENDING reminder is skipped, then reclaimed once lease expires")
    void scanAndSend24hReminders_SkipsActivePendingAndReclaimsExpiredPendingLease() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(85L, 8501L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());

        NotificationDispatchLog activePending = NotificationDispatchLog.builder()
                .id(901L)
                .scheduleId(85L)
                .sessionId(8501L)
                .notificationType("REMINDER_24H")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .status("PENDING")
                .dispatchedAt(referenceNow.minusMinutes(2))
                .updatedAt(referenceNow.minusMinutes(2))
                .build();

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 8501L, "4651050001@student.qnu.edu.vn"))
                .thenReturn(Optional.of(activePending));

        int firstAttempt = service.scanAndSend24hReminders(referenceNow, null);
        assertEquals(0, firstAttempt, "Non-expired PENDING lease must not be reclaimed");
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());

        activePending.setUpdatedAt(referenceNow.minusMinutes(15));
        when(logRepository.reclaimStalePendingLog(eq(901L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(1);
        when(logRepository.completeReminderDelivery(
                eq(901L), eq(1L), eq("SENT"), anyInt(), isNull(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(1);

        int secondAttempt = service.scanAndSend24hReminders(referenceNow, null);
        assertEquals(1, secondAttempt, "Expired PENDING lease must be reclaimed and sent");
        verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        assertEquals("SENT", activePending.getStatus());
    }

    @Test
    @DisplayName("[ESS-264][Review #4] Stale PENDING reminder already reclaimed by another node skips SMTP")
    void scanAndSend24hReminders_WhenStalePendingLostReclaimRace_SkipsSmtp() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(86L, 8601L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());

        NotificationDispatchLog stalePending = NotificationDispatchLog.builder()
                .id(902L)
                .scheduleId(86L)
                .sessionId(8601L)
                .notificationType("REMINDER_24H")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .status("PENDING")
                .dispatchedAt(referenceNow.minusMinutes(20))
                .updatedAt(referenceNow.minusMinutes(20))
                .build();

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 8601L, "4651050001@student.qnu.edu.vn"))
                .thenReturn(Optional.of(stalePending));
        when(logRepository.reclaimStalePendingLog(eq(902L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(0);

        int sent = service.scanAndSend24hReminders(referenceNow, null);
        assertEquals(0, sent);
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264][Review #6] FAILED reminder transitions FAILED->PENDING via atomic CAS and dispatches once")
    void scanAndSend24hReminders_WhenExistingFailedReminderWinsCas_DispatchesOnceAndMarksSent() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(87L, 8701L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());

        NotificationDispatchLog failedReminder = NotificationDispatchLog.builder()
                .id(903L)
                .scheduleId(87L)
                .sessionId(8701L)
                .notificationType("REMINDER_24H")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .status("FAILED")
                .retryCount(3)
                .errorMessage("SMTP 421")
                .dispatchedAt(referenceNow.minusMinutes(10))
                .updatedAt(referenceNow.minusMinutes(10))
                .build();

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 8701L, "4651050001@student.qnu.edu.vn"))
                .thenReturn(Optional.of(failedReminder));
        when(logRepository.claimFailedLogForRetry(eq(903L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completeReminderDelivery(
                eq(903L), eq(1L), eq("SENT"), anyInt(), isNull(), anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(1);

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(1, sent);
        verify(logRepository).claimFailedLogForRetry(eq(903L), any(LocalDateTime.class));
        verify(logRepository).completeReminderDelivery(
                eq(903L), eq(1L), eq("SENT"), eq(0), isNull(),
                argThat(lbl -> lbl != null && lbl.contains("Phòng A201")),
                argThat(subj -> subj != null && subj.contains("Cấu trúc dữ liệu")),
                argThat(body -> body != null && body.contains("Phòng thi: A201")),
                any(), any());
        verify(logRepository, never()).saveAndFlush(any(NotificationDispatchLog.class));
        verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        assertEquals("SENT", failedReminder.getStatus());
        assertTrue(failedReminder.getExamLabel().contains("Phòng A201"));
    }

    @Test
    @DisplayName("[ESS-264][Review #6] FAILED reminder skips SMTP when another node wins FAILED->PENDING CAS")
    void scanAndSend24hReminders_WhenExistingFailedReminderLosesCasRace_SkipsSmtp() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(88L, 8801L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());

        NotificationDispatchLog failedReminder = NotificationDispatchLog.builder()
                .id(904L)
                .scheduleId(88L)
                .sessionId(8801L)
                .notificationType("REMINDER_24H")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .status("FAILED")
                .retryCount(3)
                .dispatchedAt(referenceNow.minusMinutes(10))
                .updatedAt(referenceNow.minusMinutes(10))
                .build();

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 8801L, "4651050001@student.qnu.edu.vn"))
                .thenReturn(Optional.of(failedReminder));
        when(logRepository.claimFailedLogForRetry(eq(904L), any(LocalDateTime.class))).thenReturn(0);

        int sent = service.scanAndSend24hReminders(referenceNow, null);

        assertEquals(0, sent);
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264][Review P2-#5] Non-duplicate DataIntegrityViolationException releases in-memory dedup key so next scan succeeds")
    void scanAndSend24hReminders_WhenDataIntegrityErrorIsNotDuplicateKey_ReleasesLockForNextScan() {
        LocalDateTime referenceNow = LocalDateTime.of(2026, 12, 19, 7, 0);
        ExamSession session = buildPublishedSession(89L, 8901L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        session.getSubject().setSubjectName("M".repeat(255));

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 8901L, "4651050001@student.qnu.edu.vn"))
                .thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 8901L, "4651050001@student.qnu.edu.vn", "SENT"))
                .thenReturn(false);

        AtomicInteger attempts = new AtomicInteger();
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) {
                throw new org.springframework.dao.DataIntegrityViolationException(
                        "Data truncation: Data too long for column 'exam_label' at row 1");
            }
            return inv.getArgument(0);
        });
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int firstScan = service.scanAndSend24hReminders(referenceNow, null);
        assertEquals(0, firstScan);
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());

        session.getSubject().setSubjectName("Môn ngắn");
        int secondScan = service.scanAndSend24hReminders(referenceNow.plusMinutes(5), null);
        assertEquals(1, secondScan, "Same JVM instance must retry after non-duplicate data error is fixed");
        verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-260][Review P1-#2] sendPublicationNotification propagates DB outbox failure instead of falling back to RAM-only")
    void sendPublicationNotification_WhenOutboxPersistFails_PropagatesExceptionAndDoesNotSend() {
        ExamSession session = buildPublishedSession(90L, 9001L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(90L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.save(any(NotificationDispatchLog.class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("DB down"));

        assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,
                () -> service.sendPublicationNotification(90L));
        verify(mailDeliveryClient, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-260][Review P1-#2] Periodic sweep is @Scheduled and does not reclaim an actively delivering publish email")
    void recoverStalePendingPublishEmails_WhileWorkerInFlight_SkipsActiveDelivery() throws Exception {
        Method sweepMethod = EmailNotificationService.class.getMethod("sweepStalePendingPublishEmails");
        Scheduled scheduled = sweepMethod.getAnnotation(Scheduled.class);
        assertNotNull(scheduled, "Periodic publish recovery sweep must have @Scheduled annotation");

        ExamSession session = buildPublishedSession(91L, 9101L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findByExamScheduleId(91L)).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());

        NotificationDispatchLog persisted = NotificationDispatchLog.builder()
                .id(9100L)
                .scheduleId(91L)
                .notificationType("PUBLISH")
                .recipient("4651050001@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .subject("[ESS] Thông báo lịch thi chính thức #91")
                .body("Body")
                .status("PENDING")
                .dispatchedAt(LocalDateTime.now().minusMinutes(5))
                .updatedAt(LocalDateTime.now().minusMinutes(5))
                .build();
        when(logRepository.save(any(NotificationDispatchLog.class))).thenReturn(persisted);
        when(logRepository.claimPendingPublishForDelivery(eq(9100L), eq(0L), eq(1L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(9100L), eq(1L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);
        when(logRepository.findByNotificationTypeAndStatusAndUpdatedAtBeforeOrderByIdAsc(
                eq("PUBLISH"), eq("PENDING"), any(LocalDateTime.class)))
                .thenReturn(List.of(persisted));

        java.util.concurrent.CountDownLatch smtpStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowSmtpFinish = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger deliveries = new AtomicInteger();
        service.setMailDeliveryClient((to, subj, body) -> {
            deliveries.incrementAndGet();
            smtpStarted.countDown();
            try {
                allowSmtpFinish.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        service.setPendingLeaseTimeout(java.time.Duration.ofMillis(10));

        Thread worker = new Thread(() -> service.sendPublicationNotification(91L));
        worker.start();
        assertTrue(smtpStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));

        int reclaimed = service.recoverStalePendingPublishEmails(LocalDateTime.now().plusMinutes(1));
        assertEquals(0, reclaimed, "Actively sending publish log must not be reclaimed by periodic sweep");
        verify(logRepository, never()).reclaimStalePendingLog(eq(9100L), any(), any());

        allowSmtpFinish.countDown();
        worker.join(5000);
        assertEquals(1, deliveries.get());
    }

    @Test
    @DisplayName("[ESS-260][Review #1] retryFailedPublishEmails dispatches SMTP asynchronously without blocking caller thread")
    void retryFailedPublishEmails_DispatchesAsyncWithoutBlockingCallerThread() throws Exception {
        NotificationDispatchLog failedLog = NotificationDispatchLog.builder()
                .id(9201L)
                .scheduleId(92L)
                .notificationType("PUBLISH")
                .recipient("async_retry@student.qnu.edu.vn")
                .recipientRole("STUDENT")
                .subject("[ESS] Thông báo lịch thi chính thức #92")
                .body("Nội dung #92")
                .status("FAILED")
                .retryCount(3)
                .dispatchedAt(LocalDateTime.now().minusMinutes(5))
                .updatedAt(LocalDateTime.now().minusMinutes(5))
                .build();

        when(logRepository.findByNotificationTypeAndStatusOrderByIdAsc("PUBLISH", "FAILED"))
                .thenReturn(List.of(failedLog));
        when(logRepository.claimFailedLogForRetry(eq(9201L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.claimPendingPublishForDelivery(eq(9201L), eq(1L), eq(2L), any(LocalDateTime.class))).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(9201L), eq(2L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);

        java.util.concurrent.CountDownLatch smtpStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowSmtpFinish = new java.util.concurrent.CountDownLatch(1);
        service.setMailDeliveryClient((to, subj, body) -> {
            smtpStarted.countDown();
            try {
                allowSmtpFinish.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        long startedMs = System.currentTimeMillis();
        int retried = service.retryFailedPublishEmails();
        long elapsedMs = System.currentTimeMillis() - startedMs;

        assertEquals(1, retried);
        assertTrue(elapsedMs < 1500, "retryFailedPublishEmails must return immediately without waiting for SMTP, took " + elapsedMs + "ms");
        assertTrue(smtpStarted.await(5, java.util.concurrent.TimeUnit.SECONDS), "Async worker must invoke SMTP in background");

        allowSmtpFinish.countDown();
        service.getLastAsyncDispatch().get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("SENT", failedLog.getStatus());
    }

    @Test
    @DisplayName("[ESS-264][Review #2] Reminder cron declares explicit Asia/Ho_Chi_Minh timezone and window calculation ignores JVM default TZ")
    void scanAndSend24hReminders_UsesExplicitBusinessTimezoneEvenWhenJvmIsUtc() throws Exception {
        Method cronMethod = EmailNotificationService.class.getMethod("scanAndSend24hReminders");
        Scheduled scheduled = cronMethod.getAnnotation(Scheduled.class);
        assertNotNull(scheduled);
        assertEquals("${app.timezone:Asia/Ho_Chi_Minh}", scheduled.zone(),
                "Cron @Scheduled must bind explicit business timezone");

        java.util.TimeZone previousTz = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
            java.time.Clock ictClockAt0700 = java.time.Clock.fixed(
                    java.time.Instant.parse("2026-12-19T00:00:00Z"),
                    java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
            service.setClock(ictClockAt0700);

            ExamSession session = buildPublishedSession(93L, 9301L, LocalDate.of(2026, 12, 20), 1);
            session.setInvigilators(new ArrayList<>());
            when(examSessionRepository.findByExamScheduleId(93L)).thenReturn(List.of(session));
            when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
            when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                    "REMINDER_24H", 9301L, "4651050001@student.qnu.edu.vn")).thenReturn(Optional.empty());
            when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                    "REMINDER_24H", 9301L, "4651050001@student.qnu.edu.vn", "SENT")).thenReturn(false);
            when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));
            when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

            int sent = service.scanAndSend24hReminders(93L);
            assertEquals(1, sent, "00:00 UTC == 07:00 Asia/Ho_Chi_Minh must match 24h before 2026-12-20 07:00 ICT");
            verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        } finally {
            java.util.TimeZone.setDefault(previousTz);
        }
    }

    @Test
    @DisplayName("[ESS-264][Review #3] getReminder24hSummary preserves PENDING status instead of mapping it to FAILED")
    void getReminder24hSummary_PreservesPendingStatusSeparatelyFromFailed() {
        LocalDateTime ts = LocalDateTime.of(2026, 12, 19, 8, 0);
        when(logRepository.countByNotificationTypeAndStatusAndDispatchedAtGreaterThanEqual(
                eq("REMINDER_24H"), eq("SENT"), any(LocalDateTime.class))).thenReturn(1L);
        when(logRepository.findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc("REMINDER_24H"))
                .thenReturn(List.of(
                        NotificationDispatchLog.builder()
                                .id(1L).scheduleId(10L).notificationType("REMINDER_24H")
                                .recipient("pending@student.qnu.edu.vn").examLabel("IT3011 | Ca 1")
                                .status("PENDING").dispatchedAt(ts).updatedAt(ts).build(),
                        NotificationDispatchLog.builder()
                                .id(2L).scheduleId(10L).notificationType("REMINDER_24H")
                                .recipient("sent@student.qnu.edu.vn").examLabel("IT3011 | Ca 1")
                                .status("SENT").dispatchedAt(ts).updatedAt(ts).build(),
                        NotificationDispatchLog.builder()
                                .id(3L).scheduleId(10L).notificationType("REMINDER_24H")
                                .recipient("failed@student.qnu.edu.vn").examLabel("IT3011 | Ca 1")
                                .status("FAILED").dispatchedAt(ts).updatedAt(ts).build()
                ));

        Reminder24hSummaryDTO summary = service.getReminder24hSummary();
        assertEquals(3, summary.getHistory().size());
        assertEquals("PENDING", summary.getHistory().get(0).getStatus());
        assertNull(summary.getHistory().get(0).getSentAt(), "PENDING reminder must not expose claim time as sentAt");
        assertEquals("SENT", summary.getHistory().get(1).getStatus());
        assertNotNull(summary.getHistory().get(1).getSentAt());
        assertEquals("FAILED", summary.getHistory().get(2).getStatus());
    }

    @Test
    @DisplayName("[ESS-264][Review P2-ESS-65] 24h reminder does NOT fire early at 25h ([06:00, 07:00] -> [0, 1]) and supports missed-run catch-up")
    void scanAndSend24hReminders_DoesNotSendEarlyAt25h_AndCatchesUpMissedRun() {
        ExamSession session = buildPublishedSession(94L, 9401L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());

        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 9401L, "4651050001@student.qnu.edu.vn")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 9401L, "4651050001@student.qnu.edu.vn", "SENT")).thenReturn(false);
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));

        int at0600 = service.scanAndSend24hReminders(LocalDateTime.of(2026, 12, 19, 6, 0), null);
        int at0700 = service.scanAndSend24hReminders(LocalDateTime.of(2026, 12, 19, 7, 0), null);
        assertEquals(0, at0600, "Must not send 24h reminder early at 25h before exam");
        assertEquals(1, at0700, "Must send 24h reminder once due at exact 24h mark");

        // Fresh service instance simulating a missed 07:00 cron run caught up at 08:00 (23h before exam)
        EmailNotificationService missedRunService = new EmailNotificationService();
        missedRunService.setExamSessionRepository(examSessionRepository);
        missedRunService.setUserRepository(userRepository);
        missedRunService.setNotificationDispatchLogRepository(logRepository);
        missedRunService.setMailDeliveryClient(mailDeliveryClient);
        missedRunService.setRetryBackoffMs(0L);

        int at0800 = missedRunService.scanAndSend24hReminders(LocalDateTime.of(2026, 12, 19, 8, 0), null);
        assertEquals(1, at0800, "Missed 07:00 run must be caught up at 08:00");

        EmailNotificationService tooLateService = new EmailNotificationService();
        tooLateService.setExamSessionRepository(examSessionRepository);
        tooLateService.setUserRepository(userRepository);
        tooLateService.setNotificationDispatchLogRepository(logRepository);
        tooLateService.setMailDeliveryClient(mailDeliveryClient);
        tooLateService.setRetryBackoffMs(0L);
        assertEquals(0, tooLateService.scanAndSend24hReminders(LocalDateTime.of(2026, 12, 19, 10, 0), null),
                "Session past catch-up window must not trigger late reminder");
    }

    @Test
    @DisplayName("[ESS-260][Review P1-ESS-55] Stale batch item whose leaseVersion was reclaimed skips SMTP without double-sending")
    void processBatch_WhenSecondItemAlreadyReclaimedBySweep_SkipsDuplicateSmtp() {
        ExamSession session = buildPublishedSession(95L, 9501L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        session.getRegistrations().add(StudentRegistration.builder()
                .id(101L)
                .examSession(session)
                .mssv("4651050002")
                .fullName("Trần Thị Bình")
                .classGroup("CNTT46A")
                .build());

        when(examSessionRepository.findByExamScheduleId(95L)).thenReturn(List.of(session));
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        AtomicInteger idSeq = new AtomicInteger(9500);
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> {
            NotificationDispatchLog logEntry = inv.getArgument(0);
            if (logEntry.getId() == null) {
                logEntry.setId((long) idSeq.incrementAndGet());
            }
            return logEntry;
        });
        when(logRepository.claimPendingPublishForDelivery(eq(9501L), eq(0L), eq(1L), any())).thenReturn(1);
        when(logRepository.completePublishDelivery(eq(9501L), eq(1L), eq("SENT"), anyInt(), isNull(), any(), any())).thenReturn(1);
        // Simulate log 9502 already reclaimed & delivered by periodic sweep -> claim fails with 0
        when(logRepository.claimPendingPublishForDelivery(eq(9502L), eq(0L), eq(1L), any())).thenReturn(0);

        service.sendPublicationNotification(95L);

        verify(mailDeliveryClient, times(1)).send(eq("4651050001@student.qnu.edu.vn"), anyString(), anyString());
        verify(mailDeliveryClient, never()).send(eq("4651050002@student.qnu.edu.vn"), anyString(), anyString());
    }

    @Test
    @DisplayName("[ESS-264][Review P2-#6] triggerManual24hReminderScan returns scan sentCount alongside daily sentTodayCount and lastScanAt")
    void triggerManual24hReminderScan_ReturnsScanSentCountAndDailyTotal() {
        java.time.Clock fixedClock = java.time.Clock.fixed(
                java.time.Instant.parse("2026-12-19T00:00:00Z"),
                EmailNotificationService.DEFAULT_BUSINESS_ZONE);
        service.setClock(fixedClock);

        ExamSession session = buildPublishedSession(96L, 9601L, LocalDate.of(2026, 12, 20), 1);
        session.setInvigilators(new ArrayList<>());
        when(examSessionRepository.findAll()).thenReturn(List.of(session));
        when(userRepository.findByUsername("4651050001")).thenReturn(Optional.empty());
        when(logRepository.findFirstByNotificationTypeAndSessionIdAndRecipientIgnoreCase(
                "REMINDER_24H", 9601L, "4651050001@student.qnu.edu.vn")).thenReturn(Optional.empty());
        when(logRepository.existsByNotificationTypeAndSessionIdAndRecipientIgnoreCaseAndStatus(
                "REMINDER_24H", 9601L, "4651050001@student.qnu.edu.vn", "SENT")).thenReturn(false);
        when(logRepository.saveAndFlush(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepository.save(any(NotificationDispatchLog.class))).thenAnswer(inv -> inv.getArgument(0));
        when(logRepository.countByNotificationTypeAndStatusAndDispatchedAtGreaterThanEqual(
                eq("REMINDER_24H"), eq("SENT"), any(LocalDateTime.class))).thenReturn(5L);
        when(logRepository.findTop50ByNotificationTypeOrderByUpdatedAtDescIdDesc("REMINDER_24H"))
                .thenReturn(List.of());

        Reminder24hSummaryDTO result = service.triggerManual24hReminderScan(null);

        assertEquals(1, result.getSentCount(), "sentCount must report newly sent emails from this manual scan");
        assertEquals(5L, result.getSentTodayCount(), "sentTodayCount must report total sent today");
        assertEquals("2026-12-19 07:00:00", result.getLastScanAt());
    }
}
