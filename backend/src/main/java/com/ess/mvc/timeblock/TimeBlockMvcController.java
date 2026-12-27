package com.ess.mvc.timeblock;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.ExamTimeframeService;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlock;
import com.ess.modules.lecturer.service.FacultyService;
import com.ess.modules.lecturer.service.LecturerService;
import com.ess.modules.room.service.RoomService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.*;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

@Controller
@RequestMapping("/mvc/time-blocks")
@RequiredArgsConstructor
public class TimeBlockMvcController {
    private final ScheduleTimeBlockService blocks;
    private final ExamTimeframeService timeframe;
    private final FacultyService faculties;
    private final LecturerService lecturers;
    private final RoomService rooms;
    private static final String BACK="redirect:/mvc/time-blocks";

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String list(@RequestParam(defaultValue="0") int page,Authentication principal,Model model) {
        var history=blocks.history(page);
        model.addAttribute("rows",history);
        boolean canEdit=principal.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_EXAM_OFFICER"));
        model.addAttribute("canEdit",canEdit);
        var options=new ArrayList<ScopeOption>();
        options.add(new ScopeOption("SYSTEM","Toàn hệ thống"));
        faculties.getFaculties().forEach(f->options.add(new ScopeOption("FACULTY:"+f.getId(),"Khoa · "+f.getName())));
        rooms.getAllRooms().forEach(r->options.add(new ScopeOption("ROOM:"+r.getId(),"Phòng · "+r.getRoomCode())));
        lecturers.getAllLecturers().forEach(g->options.add(new ScopeOption("LECTURER:"+g.getId(),
                "Giảng viên · "+g.getTeacherCode()+" - "+g.getFullName())));
        var names=new LinkedHashMap<String,String>();
        options.forEach(o->names.put(o.value(),o.label()));
        model.addAttribute("scopeOptions",List.copyOf(options));
        model.addAttribute("displayRows",historyViews(history.getContent(),names));
        var config=timeframe.getCurrentTimeframe();
        model.addAttribute("slots",config==null || config.getConfig()==null || config.getConfig().getSlots()==null
                ? List.of() : config.getConfig().getSlots().stream().filter(s->s.isEnabled()).toList());
        return "mvc/timeblock/index";
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String add(@RequestParam(required=false) String scope,
            @RequestParam(required=false) ScheduleTimeBlockService.Target target,
            @RequestParam(required=false) Long targetId,@RequestParam String mode,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required=false) Integer slot,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam String reason,RedirectAttributes flash) {
        try {
            // Single typed value prevents mixing same numeric IDs from different target catalogs.
            var chosen=selection(scope,target,targetId);
            blocks.create(chosen.target(),chosen.id(),mode,date,slot,from,to,reason);
            flash.addFlashAttribute("notice","Đã tạo khoảng khóa; lịch đã công bố không bị sửa.");
        } catch(BusinessException ex) { flash.addFlashAttribute("problem",ex.getMessage()); }
        return BACK;
    }

    public record ScopeOption(String value,String label) {}
    /** Resolve the typed target key on the server for each persisted history row. */
    public record BlockView(ScheduleTimeBlock block,String scopeLabel) {}

    static List<BlockView> historyViews(List<ScheduleTimeBlock> rows,Map<String,String> names) {
        return rows.stream().map(row->{
            String key=row.getFacultyId()!=null ? "FACULTY:"+row.getFacultyId()
                    : row.getRoomId()!=null ? "ROOM:"+row.getRoomId()
                    : row.getInvigilatorId()!=null ? "LECTURER:"+row.getInvigilatorId() : "SYSTEM";
            return new BlockView(row,names.getOrDefault(key,key));
        }).toList();
    }
    record ScopeSelection(ScheduleTimeBlockService.Target target,Long id) {}

    static ScopeSelection selection(String scope, ScheduleTimeBlockService.Target legacyTarget,Long legacyId) {
        if (scope==null) return new ScopeSelection(legacyTarget,legacyId); // existing MVC callers; service validates
        if (legacyTarget!=null || legacyId!=null)
            throw new BusinessException("Không được trộn hai kiểu chọn phạm vi.");
        if ("SYSTEM".equals(scope)) return new ScopeSelection(ScheduleTimeBlockService.Target.SYSTEM,null);
        String[] parts=scope.split(":",-1);
        try {
            if (parts.length!=2 || !parts[1].matches("[0-9]{1,19}")) throw new IllegalArgumentException();
            var target=ScheduleTimeBlockService.Target.valueOf(parts[0]);
            long id=Long.parseLong(parts[1]);
            if (target==ScheduleTimeBlockService.Target.SYSTEM || id<=0) throw new IllegalArgumentException();
            return new ScopeSelection(target,id);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException("Chọn đúng đối tượng cần khóa.");
        }
    }

    @PostMapping("/{id}/clear")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String clear(@PathVariable Long id,@RequestParam String reason,RedirectAttributes flash) {
        try { blocks.clear(id,reason); flash.addFlashAttribute("notice","Đã mở khoảng khóa này; các khoảng khác vẫn có hiệu lực."); }
        catch(BusinessException ex) { flash.addFlashAttribute("problem",ex.getMessage()); }
        return BACK;
    }
}
