package com.jobpilot.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.jobpilot.search.SkillGapService;

/** The Skills tab: what your jobs keep asking for that your resume doesn't show yet. */
@Controller
public class SkillsController {

    private final SkillGapService gaps;

    public SkillsController(SkillGapService gaps) {
        this.gaps = gaps;
    }

    @GetMapping("/skills")
    public String skills(@RequestParam(defaultValue = "30") int days, Model model) {
        int d = Math.max(7, Math.min(days, 365));
        model.addAttribute("tab", "skills");
        model.addAttribute("days", d);
        model.addAttribute("report", gaps.report(d));
        return "skills";
    }
}
