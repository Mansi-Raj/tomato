package com.mansi.tomato_backend.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class RootController {
    @GetMapping("/")
    public String redirectToDocs() {
        return "redirect:/docs";
    }
}