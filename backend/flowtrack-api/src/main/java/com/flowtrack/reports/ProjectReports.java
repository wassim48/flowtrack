package com.flowtrack.reports;

import com.flowtrack.projects.persistence.ProjectRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class ProjectReports {
    public record IssueSummary(long total, long completed, long measured, Long averageCycleSeconds) {}
    public record SprintSummary(long id, String name, OffsetDateTime completedAt, long total, long completed) {}
    public record Report(IssueSummary issues, List<SprintSummary> recentSprints) {}

    private final ProjectRepository projects;
    private final JdbcTemplate db;

    public ProjectReports(ProjectRepository projects, JdbcTemplate db) {
        this.projects = projects;
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report read(long projectId, Jwt actor) {
        projects.findVisibleBoardRevision(projectId, UUID.fromString(actor.getSubject()))
                .orElseThrow(() -> new AccessDeniedException("Project membership required"));
        return new Report(issueSummary(projectId), recentSprints(projectId));
    }

    private IssueSummary issueSummary(long projectId) {
        return db.queryForObject("""
                WITH transitions AS (
                    SELECT issue_id,
                           MIN(occurred_at) FILTER (WHERE data->>'newStatus' = 'IN_PROGRESS') AS started,
                           MIN(occurred_at) FILTER (WHERE data->>'newStatus' = 'DONE') AS finished
                    FROM issue_activity
                    WHERE project_id = ? AND kind = 'ISSUE_STATUS_CHANGED'
                    GROUP BY issue_id
                )
                SELECT COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE i.status = 'DONE') AS completed,
                       COUNT(*) FILTER (WHERE t.finished >= t.started) AS measured,
                       ROUND(AVG(EXTRACT(EPOCH FROM t.finished - t.started))
                           FILTER (WHERE t.finished >= t.started))::bigint AS cycle_seconds
                FROM issues i
                LEFT JOIN transitions t ON t.issue_id = i.id AND i.status = 'DONE'
                WHERE i.project_id = ?
                """, (row, index) -> new IssueSummary(
                row.getLong("total"), row.getLong("completed"), row.getLong("measured"),
                row.getObject("cycle_seconds", Long.class)), projectId, projectId);
    }

    private List<SprintSummary> recentSprints(long projectId) {
        return db.query("""
                WITH recent AS (
                    SELECT id, name, completed_at
                    FROM sprints
                    WHERE project_id = ? AND state = 'COMPLETED'
                    ORDER BY completed_at DESC NULLS LAST, id DESC
                    LIMIT 10
                )
                SELECT s.id, s.name, s.completed_at, COUNT(r.issue_key) AS total,
                       COUNT(*) FILTER (WHERE r.status = 'DONE') AS completed
                FROM recent s
                LEFT JOIN sprint_results r ON r.sprint_id = s.id
                GROUP BY s.id, s.name, s.completed_at
                ORDER BY s.completed_at DESC NULLS LAST, s.id DESC
                """, (row, index) -> new SprintSummary(
                row.getLong("id"), row.getString("name"), row.getObject("completed_at", OffsetDateTime.class),
                row.getLong("total"), row.getLong("completed")), projectId);
    }
}
