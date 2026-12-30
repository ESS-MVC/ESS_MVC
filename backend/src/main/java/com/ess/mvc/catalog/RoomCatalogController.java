package com.ess.mvc.catalog;

import com.ess.common.enums.RoomType;
import com.ess.common.util.CampusCatalogPolicy;
import com.ess.common.exception.BusinessException;
import com.ess.modules.room.dto.RoomDTO;
import com.ess.modules.room.service.RoomService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Map;

@Controller
@RequestMapping(CatalogUi.PATH + "/rooms")
@RequiredArgsConstructor
public class RoomCatalogController {
    private static final String BACK = "redirect:" + CatalogUi.PATH + "/rooms";
    private static final List<RoomType> CAMPUS_TYPES =
            List.of(RoomType.LAB, RoomType.STANDARD, RoomType.COMPUTER_ROOM);
    private static final Map<RoomType, String> TYPES = Map.of(
            RoomType.STANDARD, "Phòng lý thuyết/tự luận", RoomType.LAB, "Phòng thực hành",
            RoomType.COMPUTER_ROOM, "Phòng máy tính",
            RoomType.AUDITORIUM, "Hội trường (loại cũ)", RoomType.DRAWING, "Phòng vẽ (loại cũ)");
    private final RoomService service;

    @InitBinder("form")
    void restrict(WebDataBinder binder) {
        binder.setAllowedFields("roomCode", "capacity", "roomType", "building", "floor", "isActive");
    }

    @ModelAttribute("roomTypes")
    List<RoomType> types() { return List.of(RoomType.values()); }
    static List<RoomType> formTypes(boolean existing) {
        return existing ? List.of(RoomType.LAB, RoomType.STANDARD, RoomType.COMPUTER_ROOM,
                RoomType.AUDITORIUM, RoomType.DRAWING) : CAMPUS_TYPES;
    }


    @ModelAttribute("roomLabels")
    Map<RoomType, String> labels() { return TYPES; }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String list(@RequestParam(required = false) String building, @RequestParam(required = false) RoomType roomType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page, Model model) {
        String search = keyword == null ? "" : keyword.trim();
        model.addAttribute("rows", search.isBlank()
                ? service.searchRooms(building, roomType, page, CatalogUi.PAGE_SIZE)
                : service.searchRooms(building, roomType, search, page, CatalogUi.PAGE_SIZE));
        model.addAttribute("keyword", search);
        model.addAttribute("building", building);
        model.addAttribute("roomType", roomType);
        return CatalogUi.VIEW + "rooms";
    }

    @GetMapping("/new")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String createForm(Model model) {
        model.addAttribute("form", RoomDTO.builder().floor(1).roomType(RoomType.STANDARD).isActive(true).build());
        return form(null, model);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public String detail(@PathVariable Long id, Model model) {
        model.addAttribute("form", service.getRoomById(id));
        model.addAttribute("readOnly", true);
        return form(id, model);
    }

    @GetMapping("/{id}/edit")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String editForm(@PathVariable Long id, Model model) {
        model.addAttribute("form", service.getRoomById(id));
        return form(id, model);
    }

    @PostMapping
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String create(@Valid @ModelAttribute("form") RoomDTO dto, BindingResult errors, Model model,
            HttpServletResponse response, RedirectAttributes flash) {
        return save(null, dto, errors, model, response, flash);
    }

    @PostMapping("/{id}")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("form") RoomDTO dto, BindingResult errors, Model model,
            HttpServletResponse response, RedirectAttributes flash) {
        return save(id, dto, errors, model, response, flash);
    }

    private String save(Long id, RoomDTO dto, BindingResult errors, Model model, HttpServletResponse response,
            RedirectAttributes flash) {
        if (id == null && !CampusCatalogPolicy.validNewRoomType(dto.getRoomType())) {
            errors.rejectValue("roomType", "campusRoomType", "Chọn một trong ba loại phòng của khoa.");
        }
        if (!errors.hasErrors()) {
            try {
                if (id == null) service.createRoom(dto); else service.updateRoom(id, dto);
                flash.addFlashAttribute("notice", id == null ? "Đã tạo phòng thi." : "Đã cập nhật phòng thi.");
                return BACK;
            } catch (BusinessException error) {
                response.setStatus(error.getCode());
                model.addAttribute("problem", error.getMessage());
                return form(id, model);
            }
        }
        response.setStatus(400);
        return form(id, model);
    }

    private String form(Long id, Model model) {
        model.addAttribute("id", id);
        if (!model.containsAttribute("readOnly")) model.addAttribute("readOnly", false);
        model.addAttribute("formRoomTypes", formTypes(id != null));
        return CatalogUi.VIEW + "room-form";
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String delete(@PathVariable Long id, RedirectAttributes flash) {
        service.deleteRoom(id);
        flash.addFlashAttribute("notice", "Đã xóa phòng thi.");
        return BACK;
    }

    @GetMapping("/export")
    @PreAuthorize("hasAnyRole('ADMIN','EXAM_OFFICER')")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String building,
            @RequestParam(required = false) RoomType roomType) {
        return CatalogUi.download("danh_sach_phong_thi.xlsx", service.exportRoomsExcel(building, roomType));
    }
}
