package com.flowtrack.reports;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/reports")
public class ProjectReportController {
    private final ProjectReports reports;

    public ProjectReportController(ProjectReports reports) {
        this.reports = reports;
    }

    @GetMapping
    public ProjectReports.Report read(@PathVariable long projectId, @AuthenticationPrincipal Jwt actor) {
        return reports.read(projectId, actor);
    }
}
