package com.flowtrack.events;

import com.flowtrack.projects.persistence.ProjectRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectStreamsTest {
    private static final long PROJECT = 1;
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ProjectStreams streams = new ProjectStreams(projects, new ObjectMapper(), metrics);

    @Test
    void limitsEachSubjectAndReleasesRevokedConnections() throws Exception {
        var alice = UUID.randomUUID();
        var bob = UUID.randomUUID();
        var aliceAccess = when(projects.findVisibleBoardRevision(PROJECT, alice));
        aliceAccess.thenReturn(Optional.of(UUID.randomUUID()));
        when(projects.findVisibleBoardRevision(PROJECT, bob)).thenReturn(Optional.of(UUID.randomUUID()));

        for (int i = 0; i < ProjectStreams.MAX_STREAMS_PER_USER; i++) {
            streams.open(PROJECT, token(alice));
        }
        assertLimit(alice);
        streams.open(PROJECT, token(bob));

        when(projects.findVisibleBoardRevision(PROJECT, alice)).thenReturn(Optional.empty());
        streams.changed("{\"projectId\":" + PROJECT + "}");
        assertEquals(1, metrics.get("flowtrack.sse.connections").gauge().value());
        assertThrows(AccessDeniedException.class, () -> streams.open(PROJECT, token(alice)));

        when(projects.findVisibleBoardRevision(PROJECT, alice)).thenReturn(Optional.of(UUID.randomUUID()));
        assertDoesNotThrow(() -> streams.open(PROJECT, token(alice)));
    }

    @Test
    void limitsTheTotalConnectionsAcrossDifferentSubjects() throws Exception {
        when(projects.findVisibleBoardRevision(eq(PROJECT), any(UUID.class))).thenReturn(Optional.of(UUID.randomUUID()));
        for (int i = 0; i < ProjectStreams.MAX_STREAMS_PER_INSTANCE; i++) {
            streams.open(PROJECT, token(UUID.randomUUID()));
        }
        assertLimit(UUID.randomUUID());
        assertEquals(ProjectStreams.MAX_STREAMS_PER_INSTANCE, metrics.get("flowtrack.sse.connections").gauge().value());
    }

    private void assertLimit(UUID subject) {
        var error = assertThrows(ResponseStatusException.class, () -> streams.open(PROJECT, token(subject)));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.getStatusCode());
    }

    private static Jwt token(UUID subject) {
        return Jwt.withTokenValue("fixture").header("alg", "RS256")
                .subject(subject.toString()).expiresAt(Instant.now().plusSeconds(60)).build();
    }
}
