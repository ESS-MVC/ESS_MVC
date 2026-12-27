package com.ess.mvc.proposals;

import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.proposal.CoInvigilationProposalService;
import com.ess.modules.schedule.proposal.CoProposalSelectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/mvc/co-invigilation")
@RequiredArgsConstructor
public class MvcCoProposalController {
    private final CoInvigilationProposalService service;
    private final CoProposalSelectionService selections;

    @GetMapping("/mine") @PreAuthorize("hasRole('TEACHER')")
    public String mine(@RequestParam(required=false) Long sessionId, Model model) {
        var history=selections.myHistory();model.addAttribute("rows",history.rows());
        model.addAttribute("labels",history.labels());model.addAttribute("teacherId",service.myInvigilatorId());
        model.addAttribute("selection",selections.mySelection(sessionId));
        model.addAttribute("officer",false);return "mvc/proposals/index";
    }
    @GetMapping("/review") @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String review(Model model) {
        var history=selections.officerHistory();model.addAttribute("rows",history.rows());
        model.addAttribute("labels",history.labels());model.addAttribute("officer",true);
        model.addAttribute("hookReady",service.approvalHookPresent());return "mvc/proposals/index";
    }
    @PostMapping("/mine") @PreAuthorize("hasRole('TEACHER')")
    public String submit(@RequestParam Long sessionId,@RequestParam Long nomineeId,@RequestParam String reason,RedirectAttributes flash) {
        execute(flash,()->"PENDING_PEER: "+service.submit(sessionId,nomineeId,reason).getId());
        return "redirect:/mvc/co-invigilation/mine";
    }
    @PostMapping("/mine/{id}/peer") @PreAuthorize("hasRole('TEACHER')")
    public String peer(@PathVariable Long id,@RequestParam boolean accept,@RequestParam(required=false) String note,RedirectAttributes flash) {
        execute(flash,()->service.peerDecision(id,accept,note).name());return "redirect:/mvc/co-invigilation/mine";
    }
    @PostMapping("/mine/{id}/cancel") @PreAuthorize("hasRole('TEACHER')")
    public String cancel(@PathVariable Long id,@RequestParam String note,RedirectAttributes flash) {
        execute(flash,()->service.cancel(id,note).name());return "redirect:/mvc/co-invigilation/mine";
    }
    @PostMapping("/review/{id}") @PreAuthorize("hasRole('EXAM_OFFICER')")
    public String decide(@PathVariable Long id,@RequestParam boolean approve,@RequestParam(required=false) String note,RedirectAttributes flash) {
        execute(flash,()->service.review(id,approve,note).name());return "redirect:/mvc/co-invigilation/review";
    }
    private static void execute(RedirectAttributes flash,java.util.function.Supplier<String> work) {
        try {flash.addFlashAttribute("outcome",work.get());}
        catch (BusinessException e) {flash.addFlashAttribute("error",e.getMessage());}
    }
}
