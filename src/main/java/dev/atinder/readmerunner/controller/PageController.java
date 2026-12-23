package dev.atinder.readmerunner.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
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
    private final boolean loginOn;

    public PageController(@Value("${site.url}") String siteUrl, @Value("${github.login.client-id}") String clientId) {
        this.siteUrl = siteUrl;
        this.loginOn = !clientId.isBlank();
    }

    /** The visitor's GitHub name, or null. */
    @ModelAttribute("user")
    String user(@AuthenticationPrincipal OAuth2User user) {
        return user == null ? null : user.getAttribute("login");
    }

    @ModelAttribute("mustSignIn")
    boolean mustSignIn(@AuthenticationPrincipal OAuth2User user) {
        return loginOn && user == null;
    }

    @ModelAttribute("siteUrl")
    String siteUrl() {
        return siteUrl;
    }

    @GetMapping("/")
    String home() {
        return "index";
    }

    // These two need a login, so visitors go to GitHub first and then come back to the page they were on.
    @GetMapping("/sign-in")
    String signIn() {
        return "redirect:/";
    }

    @GetMapping("/{owner:[A-Za-z0-9][A-Za-z0-9-]{0,38}}/{repo:[A-Za-z0-9._-]{1,100}}/sign-in")
    String signIn(@PathVariable String owner, @PathVariable String repo) {
        return "redirect:/" + owner + "/" + repo;
    }

    // Same rules as GitHubUrl. Anything else is a 404.
    @GetMapping("/{owner:[A-Za-z0-9][A-Za-z0-9-]{0,38}}/{repo:[A-Za-z0-9._-]{1,100}}")
    String repo(@PathVariable String owner, @PathVariable String repo, Model model) {
        model.addAttribute("repo", owner + "/" + repo.replaceFirst("\\.git$", ""));
        return "index";
    }
}
