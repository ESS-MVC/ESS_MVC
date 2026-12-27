package com.ess.modules.constraint.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.admin.service.AuditLogService;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ScheduleTimeBlockService {
    public enum Target { SYSTEM, FACULTY, ROOM, LECTURER }
    private final ScheduleTimeBlockRepository blocks;
    private final FacultyRepository faculties;
    private final InvigilatorRepository teachers;
    private final RoomRepository rooms;
    private final ExamTimeframeService timeframe;
    private final AuditLogService auditContext;
    private final LifecycleSuccessAuditWriter audit;
    private final JdbcTemplate jdbc;

    // Lazy injection breaks the restore/timeframe/security collaborator cycles; plain fixtures
    // have no SystemAdminService and only exercise the existing local repository lock.
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.ess.modules.admin.service.SystemAdminService systemAdmin;

    /**
     * Transaction-scoped policy serialization. The stable seeded EXAM_OFFICER role row is a
     * lock anchor only (never modified). Call BEFORE other resource/schedule locks and any
     * nonlocking reads in a placement/publication transaction, then re-read blocks; never lock
     * throughout solver heuristic. All policy mutations/placements must share this protocol.
     */
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockForMutation() {
        requireWritableTransaction();
        rejectMaintenance();
        acquireAnchor();
        // Close race with a restore that announced itself while this request waited on the row.
        rejectMaintenance();
    }

    /** Same anchor, short independent transaction; return only AFTER the lock is released. */
    @Transactional(propagation=Propagation.REQUIRES_NEW, rollbackFor=Exception.class, timeout=30)
    public void drainForRestore() {
        requireWritableTransaction();
        if (systemAdmin == null || !systemAdmin.isRestoreInProgress())
            throw new BusinessException(409,"Chưa đóng tiếp nhận thay đổi lịch thi để khôi phục.");
        acquireAnchor();
        if (!systemAdmin.isRestoreInProgress())
            throw new BusinessException(409,"Trạng thái bảo trì đã thay đổi.");
    }

    private void requireWritableTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Time block policy guard requires a writable transaction");
    }

    private void rejectMaintenance() {
        if (systemAdmin != null && systemAdmin.isMaintenanceMode())
            throw new BusinessException(503,"Hệ thống đang bảo trì; không thể thay đổi dữ liệu xếp lịch.");
    }

    private void acquireAnchor() {
        var rows=jdbc.queryForList("SELECT id FROM roles WHERE role_name = ? FOR UPDATE",
                Long.class,"ROLE_EXAM_OFFICER");
        if (rows.size()!=1) throw new BusinessException(409,"Không tìm thấy mốc khóa chính sách lịch thi.");
    }

    @Transactional(readOnly=true)
    public List<ScheduleTimeBlockRule> readActive(LocalDateTime from, LocalDateTime to) {
        ScheduleTimeBlockRule.requireInterval(from,to);
        return blocks.activeOverlapping(from,to).stream().map(ScheduleTimeBlock::rule).toList();
    }

    @Transactional(readOnly=true)
    public List<ScheduleTimeBlockRule> findConflicts(LocalDateTime start, LocalDateTime end, Long facultyId,
                                                    Long roomId, Collection<Long> invigilatorIds) {
        return readActive(start,end).stream()
                .filter(rule->rule.matches(start,end,facultyId,roomId,invigilatorIds)).toList();
    }

    @Transactional(readOnly=true)
    public Page<ScheduleTimeBlock> history(int page) {
        return blocks.findAll(PageRequest.of(Math.max(0,page),30,
                Sort.by(Sort.Order.desc("startsAt"),Sort.Order.desc("id"))));
    }

    @Transactional(rollbackFor=Exception.class)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public ScheduleTimeBlock create(Target target,Long targetId,String mode,LocalDate date,Integer slot,
                                    LocalDateTime from,LocalDateTime to,String reason) {
        lockForMutation();
        var config=mode!=null && List.of("SLOT","MORNING","AFTERNOON").contains(mode) ? timeframe.getCurrentTimeframe() : null;
        TimeBlockInterval interval=TimeBlockInterval.choice(mode,date,slot,from,to,config==null?null:config.getConfig());
        return persist(target,targetId,interval,reason);
    }

    private ScheduleTimeBlock persist(Target target,Long targetId,TimeBlockInterval interval,String rawReason) {
        if(target==null || (target==Target.SYSTEM && targetId!=null) ||
                (target!=Target.SYSTEM && (targetId==null || targetId<=0)))
            throw new BusinessException("Chọn đúng đối tượng khóa thời gian.");
        if(target==Target.FACULTY && !faculties.existsById(targetId)
                || target==Target.ROOM && !rooms.existsById(targetId)
                || target==Target.LECTURER && !teachers.existsById(targetId))
            throw new ResourceNotFoundException("Đối tượng khóa thời gian không tồn tại.");
        Long user=actor();
        var block=new ScheduleTimeBlock(target==Target.FACULTY?targetId:null,
                target==Target.ROOM?targetId:null,target==Target.LECTURER?targetId:null,
                interval.start(),interval.end(),reason(rawReason),user,now());
        var saved=blocks.saveAndFlush(block);
        audit.recordDiff("CREATE_TIME_BLOCK","schedule_time_blocks:"+saved.getId(),null,state(saved));
        return saved;
    }

    @Transactional(rollbackFor=Exception.class)
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public void clear(Long id,String rawReason) {
        lockForMutation();
        String reason=reason(rawReason);
        var block=blocks.findForUpdate(id).orElseThrow(()->new ResourceNotFoundException("Không tìm thấy khoảng khóa."));
        if(!block.isActive()) throw new BusinessException(409,"Khoảng khóa đã được mở.");
        Map<String,Object> before=state(block);
        var current=now();
        if(current.isBefore(block.getCreatedAt())) throw new BusinessException(409,"Giờ hệ thống không hợp lệ.");
        block.clear(actor(),current);
        blocks.saveAndFlush(block);
        Map<String,Object> after=state(block);
        after.put("clearReason",reason);
        audit.recordDiff("CLEAR_TIME_BLOCK","schedule_time_blocks:"+id,before,after);
    }

    private Long actor() {
        Long actor=auditContext.resolveCurrentUserId();
        if(actor==null || actor<=0) throw new BusinessException(403,"Không xác định được tài khoản thao tác.");
        return actor;
    }
    private LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).truncatedTo(ChronoUnit.MICROS); }
    private String reason(String text) {
        if(text==null || text.isBlank() || text.strip().length()>255)
            throw new BusinessException("Lý do phải có từ 1 đến 255 ký tự.");
        return text.strip();
    }
    private Map<String,Object> state(ScheduleTimeBlock b) {
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("facultyId",b.getFacultyId());m.put("roomId",b.getRoomId());m.put("invigilatorId",b.getInvigilatorId());
        m.put("startsAt",b.getStartsAt().toString());m.put("endsAt",b.getEndsAt().toString());m.put("reason",b.getReason());
        m.put("createdBy",b.getCreatedByUserId());m.put("createdAt",b.getCreatedAt().toString());
        m.put("clearedBy",b.getClearedByUserId());m.put("clearedAt",b.getClearedAt()==null?null:b.getClearedAt().toString());
        return m;
    }
}
