/*
 * furrify-worker-service - Furrify Workspace Project
 * Copyright © 2026 FurrifyWS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.worker.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openapitools.model.DescriptionTagCandidate;
import org.openapitools.model.TagDedupeWorkDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.openapi.gen.storage.api.TagDedupeV1RestControllerApiClient;
import ws.furrify.testcore.controller.BaseControllerTest;
import ws.furrify.worker.WorkerApplication;
import ws.furrify.worker.dedupe.LlmClient;
import ws.furrify.worker.domain.worker.WorkStatus;
import ws.furrify.worker.domain.worker.tag.TagDedupeUserWorkerTask;
import ws.furrify.worker.domain.worker.tag.TagDedupeUserWorkerTaskRepository;
import ws.furrify.worker.dto.worker.tag.TagDedupeUserWorkerTaskDTO;
import ws.furrify.worker.service.worker.tag.TagDedupeUserWorkerTaskEntityService;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = WorkerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TagDedupeUserWorkerTaskV1RestControllerIT extends BaseControllerTest {

    @Autowired
    protected TagDedupeUserWorkerTaskV1RestControllerIT(JsonMapper jsonMapper) {
        super(jsonMapper);
    }

    @Override
    protected String getControllerPath() {
        return "/v1/workers/user/tags/dedupe";
    }

    private static final UUID OWNER = UUID.randomUUID();

    @Autowired
    private TagDedupeUserWorkerTaskV1RestController controller;
    @Autowired
    private TagDedupeUserWorkerTaskRepository repository;
    @Autowired
    private TagDedupeUserWorkerTaskEntityService service;

    @MockitoBean
    private TagDedupeV1RestControllerApiClient storageClient;
    @MockitoBean
    private LlmClient llm;
    @MockitoBean
    private ws.furrify.core.service.EurekaDiscoveryService eurekaDiscoveryService;

    @BeforeEach
    void setUp() {
        when(eurekaDiscoveryService.isServiceOnline(any())).thenReturn(true);
    }

    @AfterEach
    void logOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theOwnerCanFollowTheLogWhileTheTaskRuns() throws Exception {
        CountDownLatch askedSecond = new CountDownLatch(1), goOn = new CountDownLatch(1);
        TagDedupeWorkDTO work = new TagDedupeWorkDTO();
        work.setCandidates(List.of(candidate("a bit of"), candidate("stormy")));
        when(llm.isConfigured()).thenReturn(true);
        when(llm.isReachable()).thenReturn(true);
        when(llm.embed(anyList())).thenAnswer(call -> call.<List<String>>getArgument(0).stream().map(text -> new float[]{1}).toList());
        when(llm.chatJson(any(), any(), any())).thenReturn("{\"tags\": []}");
        when(llm.chatJson(any(), contains("stormy"), any())).thenAnswer(call -> {
            askedSecond.countDown();
            goOn.await();
            return "{\"tags\": [\"stormy\"]}";
        });
        when(storageClient.tagDedupeV1RestControllerWork(any(), anyInt())).thenReturn(ResponseEntity.ok(work), ResponseEntity.ok(new TagDedupeWorkDTO()));
        when(storageClient.tagDedupeV1RestControllerRecordDecisions(any(), any())).thenReturn(ResponseEntity.ok().build());
        // Exceeds the default log cap to verify the custom limit.
        UUID id = saveTask("x".repeat(20_000) + "\n");

        logInAs(OWNER);
        service.triggerExecution(id);
        askedSecond.await();
        TagDedupeUserWorkerTaskDTO running = controller.getById(id).getBody();
        assertEquals(WorkStatus.IN_PROGRESS, running.getStatus());
        assertTrue(running.getLog().contains("Reading 2 new names"), "lines are there before it is done");

        goOn.countDown();
        TagDedupeUserWorkerTaskDTO done = running;
        for (int i = 0; i < 100 && done.getStatus() == WorkStatus.IN_PROGRESS; i++) {
            Thread.sleep(100);
            done = controller.getById(id).getBody();
        }
        assertEquals(WorkStatus.COMPLETED, done.getStatus(), String.valueOf(done.getErrors()));
        assertTrue(done.getLog().startsWith(running.getLog()), "the log only grows, also at the end");
        assertTrue(done.getLog().contains("'a bit of' (1 books): no match: it names no tag\n"), done.getLog().substring(20_000));
        assertTrue(done.getLog().endsWith(" Done\n"));
        assertEquals(2, done.getCandidatesChecked());
    }

    @Test
    void usersOnlyReadTheirOwnTasks() {
        UUID id = saveTask("log");

        logInAs(OWNER);
        assertEquals(200, controller.getById(id).getStatusCode().value());
        assertThrows(AccessDeniedException.class, () -> controller.cancel(id), "changing tasks stays for services");
        assertThrows(AccessDeniedException.class, () -> controller.delete(id));

        logInAs(UUID.randomUUID());
        assertEquals(404, controller.getById(id).getStatusCode().value());
        assertEquals(0, controller.getAllPaged(null, Pageable.ofSize(10)).getTotalElements());
    }

    private UUID saveTask(String log) {
        // Future startAt prevents the scheduler from starting the task before the test triggers it.
        return repository.save(TagDedupeUserWorkerTask.builder().sourceLibraryReferenceId(UUID.randomUUID()).log(log)
                .status(WorkStatus.NOT_STARTED).startAt(ZonedDateTime.now().plusDays(1)).ownerId(OWNER).build()).getId();
    }

    private static DescriptionTagCandidate candidate(String name) {
        DescriptionTagCandidate candidate = new DescriptionTagCandidate();
        candidate.setName(name);
        candidate.setBooks(1L);
        return candidate;
    }

    private static void logInAs(UUID user) {
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(user.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_user"))));
    }
}
