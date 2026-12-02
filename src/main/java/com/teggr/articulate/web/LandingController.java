package com.teggr.articulate.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LandingController {

    @GetMapping("/")
    public String landing(Model model) {
        model.addAttribute("loginUrl", "/oauth2/authorization/auth0");
        return "landingView";
    }
}
