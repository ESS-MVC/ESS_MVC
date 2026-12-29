package com.ess.mvc;

import java.util.ArrayList;
import java.util.List;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Role-aware navigation only; authoritative access is still enforced by Spring Security. */
@ControllerAdvice(basePackages = "com.ess.mvc")
public class MvcNavigation {
    public record Link(String path, String title) {}
    public record Group(String title, List<Link> links) {}
    private static Link link(String path, String title) { return new Link("/mvc" + path, title); }
    private static Group group(String title, Link... links) { return new Group(title, List.of(links)); }
    @ModelAttribute("mvcNavigation")
    public List<Group> navigation(Authentication principal) {
        if (principal == null || !principal.isAuthenticated() || principal instanceof AnonymousAuthenticationToken) return List.of();
        var roles = principal.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        boolean admin = roles.contains("ROLE_ADMIN"), officer = roles.contains("ROLE_EXAM_OFFICER");
        var groups = new ArrayList<Group>();
        groups.add(group("Tài khoản", link("/account/password", "Đổi mật khẩu")));
        if (admin || officer) {
            groups.add(group("Danh mục và dữ liệu", link("/catalog/faculties", "Khoa"), link("/catalog/subjects", "Môn học"),
                link("/catalog/rooms", "Phòng thi"), link("/catalog/lecturers", "Giảng viên"), link("/students", "Sinh viên"), link("/catalog/validation", "Kiểm tra dữ liệu")));
            groups.add(group("Tổ chức thi", link("/course-sections", "Lớp học phần"), link("/constraints", "Ràng buộc và khung thi"),
                link("/time-blocks", "Khóa thời gian"), link("/schedules", "Lịch thi"), link("/withdrawals", "Điều động giám thị")));
            groups.add(group("Báo cáo và quản trị", link("/reports", "Báo cáo"), link("/student/lookup", "Tra cứu sinh viên"),
                link("/users", "Tài khoản"), link("/audit-logs", "Nhật ký"), link("/notifications", "Thông báo kỳ thi")));
        }
        if (officer) groups.add(group("Đề xuất", link("/co-invigilation/review", "Duyệt đồng coi thi")));
        if (admin) groups.add(group("Quản trị hệ thống", link("/admin/backups", "Sao lưu và khôi phục")));
        if (roles.contains("ROLE_TEACHER")) groups.add(group("Giảng viên", link("/teacher", "Lịch coi thi"),
            link("/catalog/lecturers/my-busy-times", "Lịch bận"), link("/co-invigilation/mine", "Đồng coi thi")));
        if (roles.contains("ROLE_STUDENT")) groups.add(group("Sinh viên", link("/student", "Lịch thi của tôi"), link("/student/profile", "Hồ sơ cá nhân")));
        return List.copyOf(groups);
    }
}
