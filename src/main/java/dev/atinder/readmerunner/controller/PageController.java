package dev.atinder.readmerunner.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;

/** The one page. Opening it never starts a run. */
@Controller
@Profile("!worker")
public class PageController {

    private final String siteUrl;

    public PageController(@Value("${site.url}") String siteUrl) {
        this.siteUrl = siteUrl;
    }

    @ModelAttribute("siteUrl")
    String siteUrl() {
        return siteUrl;
    }

    @GetMapping("/")
    String home() {
        return "index";
    }

    // Same rules as GitHubUrl. Anything else is a 404.
    @GetMapping("/{owner:[A-Za-z0-9][A-Za-z0-9-]{0,38}}/{repo:[A-Za-z0-9._-]{1,100}}")
    String repo(@PathVariable String owner, @PathVariable String repo, Model model) {
        model.addAttribute("repo", owner + "/" + repo.replaceFirst("\\.git$", ""));
        return "index";
    }
}
