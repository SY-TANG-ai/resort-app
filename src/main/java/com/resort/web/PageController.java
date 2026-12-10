package com.resort.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {
    @GetMapping({"/guest", "/guest/"})
    public String guest() {
        return "forward:/index.html";
    }

    @GetMapping({"/admin", "/admin/"})
    public String admin() {
        return "forward:/admin.html";
    }

    @GetMapping("/guest/help")
    public String guestHelp() {
        return "forward:/help.html";
    }

    @GetMapping("/admin/help")
    public String adminHelp() {
        return "forward:/admin-help.html";
    }
}
