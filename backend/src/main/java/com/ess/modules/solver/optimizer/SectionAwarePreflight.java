package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.constraint.service.*;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.ScheduleRequestDTO;
import com.ess.modules.solver.validator.HardConstraintValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Component
@RequiredArgsConstructor
public class SectionAwarePreflight {
    private final SectionAwarePlanningService planning;
    private final InvigilatorRepository teachers;
    private final RoomRepository rooms;
    private final HardConstraintValidator hard;
    @Value("${app.section-policy.enabled:false}") private boolean enabled;
    public boolean enabled() { return enabled; }

    @Transactional(readOnly=true)
    public List<BottleneckItemDTO> inspect(ScheduleRequestDTO request) {
        var alerts=new ArrayList<BottleneckItemDTO>();
        final int mcqProctors;
        try { mcqProctors = ExamStaffingPolicy.normalizeMcqProctors(request.getMcqProctors()); }
        catch (BusinessException e) {
            return List.of(error(null,"STAFFING_POLICY",e.getMessage(),"/dashboard/schedules/generate"));
        }
        final List<SectionDemandCompiler.Demand> demands;
        try { demands=planning.demand(request); }
        catch (BusinessException e) {
            return List.of(error(null,"SECTION_DATA",e.getMessage(),"/dashboard/course-sections"));
        }
        var staff=teachers.findAll().stream().filter(i->i.isActive()).toList();
        var requested=request.getAvailableRoomIds()==null?List.<Long>of():request.getAvailableRoomIds();
        var activeRooms=rooms.findAll().stream().filter(r->r.isActive()&&r.getCapacity()>0
                &&(requested.isEmpty()||requested.contains(r.getId()))).toList();
        for(var d:demands) {
            var s=d.subject();
            if (SubjectPolicy.resolveResponsibleSolverFacultyId(s) == null) {
                var unresolved = error(s.getSubjectCode(), SubjectPolicy.HC06_UNRESOLVED,
                        SubjectPolicy.unresolvedFacultyMessage(s), "/dashboard/subjects");
                unresolved.setSubjectName(s.getSubjectName());
                alerts.add(unresolved);
                continue;
            }
            var req=hard.resolveHc07Requirements(List.of(s)).getOrDefault(s,Hc07DepartmentPolicy.NOT_APPLICABLE);
            if(ExamStaffingPolicy.hasUnspecifiedFormat(s)||req.unresolved()) {
                alerts.add(error(s.getSubjectCode(),"EXAM_FORMAT_OR_DEPARTMENT","Thiếu hình thức hoặc bộ môn phụ trách.","/dashboard/subjects"));
                continue;
            }
            var roomNeed = ExamRoomPolicy.roomNeed(s);
            if(roomNeed == ExamRoomPolicy.RoomNeed.CONFLICTING)
                alerts.add(error(s.getSubjectCode(),"ROOM_REQUIREMENT","Yêu cầu phòng chưa phù hợp quy tắc campus; kiểm tra dữ liệu lịch sử.","/dashboard/subjects"));
            else if(activeRooms.stream().noneMatch(r->ExamRoomPolicy.roomMatches(roomNeed,r))) {
                String roomLabel = switch (roomNeed) {
                    case LAB, PRACTICAL_LAB -> "phòng TH (LAB)";
                    case COMPUTER_ROOM -> "phòng máy tính (COMPUTER_ROOM)";
                    default -> "phòng thi hợp lệ";
                };
                var warning = resourceError(d, "ROOM_CAPACITY",
                        "Không có " + roomLabel + " phù hợp trong phạm vi đã chọn.", "/dashboard/rooms",
                        d.students().size(), "chỗ ngồi");
                warning.setRecommendation("Chọn hoặc bổ sung " + roomLabel
                        + " đang hoạt động, có sức chứa dương; sau đó kiểm tra lại tài nguyên.");
                alerts.add(warning);
            }
            var eligible=staff.stream().filter(req::matches).filter(i->SubjectPolicy.matchesResponsibleFaculty(s,i)).toList();
            if(SubjectPolicy.isPracticalOrOral(s)) {
                boolean pair=eligible.stream().filter(i->d.section().teacherIds().contains(i.getId()))
                        .anyMatch(a->eligible.stream().anyMatch(b->!Objects.equals(a.getId(),b.getId())
                                &&req.matchesPair(a,b)&&SubjectPolicy.matchesPairFaculty(s,a,b)));
                if(!pair) {
                    boolean hasDirect = eligible.stream().anyMatch(i -> i.getId() != null
                            && d.section().teacherIds().contains(i.getId()));
                    alerts.add(resourceError(d, "DIRECT_TEACHER",
                            "Lớp " + d.section().courseClassCode() + " không có cặp trực tiếp dạy + giám thị đủ chuyên môn.",
                            "/dashboard/course-sections", 1,
                            hasDirect ? "giám thị ghép cặp phù hợp" : "giảng viên trực tiếp đủ điều kiện"));
                }
            } else {
                int missing = ExamStaffingPolicy.requiredProctors(s, mcqProctors) - req.availableProctors(eligible);
                if (missing > 0)
                    alerts.add(resourceError(d, "STAFFING", "Không đủ giám thị đáp ứng điều kiện đã khai báo.",
                            "/dashboard/lecturers", missing, "giám thị đủ điều kiện"));
            }
        }
        return List.copyOf(alerts);
    }

    private BottleneckItemDTO resourceError(SectionDemandCompiler.Demand demand, String category, String message,
                                            String route, int count, String unit) {
        var result = error(demand.subject().getSubjectCode(), category, message, route);
        result.setSubjectName(demand.subject().getSubjectName());
        result.setSlotLabel("Lớp " + demand.section().courseClassCode());
        result.setDeficitCount(count);
        result.setDeficitUnit(unit);
        return result;
    }

    private BottleneckItemDTO error(String code,String category,String message,String route) {
        return BottleneckItemDTO.builder().severity("ERROR").category(category).subjectCode(code).message(message)
                .recommendation("Hoàn thiện nguồn dữ liệu chính xác trước khi sinh lịch.").targetRoute(route).build();
    }
}
