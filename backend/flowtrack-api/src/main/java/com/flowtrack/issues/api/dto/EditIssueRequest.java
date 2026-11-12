package com.flowtrack.issues.api.dto;

import com.flowtrack.issues.domain.IssuePriority;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record EditIssueRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @Size(max = 255) String title,
        String description,
        IssuePriority priority,
        Assignment assignment,
        @jakarta.validation.Valid Planning planning,
        @Size(max=10) java.util.List<@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=40) String> labels
) {
    public record Planning(java.time.LocalDate dueDate,
            @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(1000) Integer storyPoints) {}
    public record Assignment(Long userId) {}
}
