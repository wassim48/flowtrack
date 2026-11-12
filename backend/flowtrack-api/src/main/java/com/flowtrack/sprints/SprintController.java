package com.flowtrack.sprints;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/projects/{project}/sprints")
public class SprintController {
    private final SprintService sprints;
    public SprintController(SprintService sprints){this.sprints=sprints;}
    public record Create(@NotBlank @Size(max=120) String name,@Size(max=2000) String goal,
                         @NotNull LocalDate startDate,@NotNull LocalDate endDate) {}
    public record Version(@NotNull @PositiveOrZero Long expectedVersion) {}
    public record Plan(@NotNull @PositiveOrZero Long expectedVersion,@NotNull @PositiveOrZero Long issueVersion) {}
    public record Complete(@NotNull @PositiveOrZero Long expectedVersion,@NotBlank String destination,Long targetSprintId) {}
    @GetMapping public List<SprintService.Sprint> list(@PathVariable long project,@AuthenticationPrincipal Jwt actor){
        return sprints.list(project,actor);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public SprintService.Sprint create(@PathVariable long project,@Valid @RequestBody Create r,@AuthenticationPrincipal Jwt actor){
        return sprints.create(project,r.name(),r.goal(),r.startDate(),r.endDate(),actor);
    }
    @GetMapping("/backlog")
    public List<SprintService.Item> backlog(@PathVariable long project,@AuthenticationPrincipal Jwt actor){
        return sprints.backlog(project,actor);
    }
    @GetMapping("/{id}/issues")
    public List<SprintService.Item> contents(@PathVariable long project,@PathVariable long id,@AuthenticationPrincipal Jwt actor){
        return sprints.contents(project,id,actor);
    }
    @PutMapping("/{id}/issues/{number}")
    public SprintService.Sprint plan(@PathVariable long project,@PathVariable long id,@PathVariable long number,
                                    @Valid @RequestBody Plan r,@AuthenticationPrincipal Jwt actor){
        return sprints.plan(project,id,number,r.expectedVersion(),r.issueVersion(),false,actor);
    }
    @DeleteMapping("/{id}/issues/{number}")
    public SprintService.Sprint remove(@PathVariable long project,@PathVariable long id,@PathVariable long number,
            @RequestParam long expectedVersion,@RequestParam long issueVersion,@AuthenticationPrincipal Jwt actor){
        return sprints.plan(project,id,number,expectedVersion,issueVersion,true,actor);
    }
    @PostMapping("/{id}/start")
    public SprintService.Sprint start(@PathVariable long project,@PathVariable long id,@Valid @RequestBody Version r,
                                     @AuthenticationPrincipal Jwt actor){
        return sprints.start(project,id,r.expectedVersion(),actor);
    }
    @PostMapping("/{id}/complete")
    public SprintService.Sprint complete(@PathVariable long project,@PathVariable long id,@Valid @RequestBody Complete r,
                                        @AuthenticationPrincipal Jwt actor){
        return sprints.complete(project,id,r.expectedVersion(),r.destination(),r.targetSprintId(),actor);
    }
}