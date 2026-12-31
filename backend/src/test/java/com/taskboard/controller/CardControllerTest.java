package com.taskboard.controller;

import tools.jackson.databind.ObjectMapper;
import com.taskboard.model.dto.request.CardMoveDTO;
import com.taskboard.model.dto.request.CreateCardRequest;
import com.taskboard.model.dto.request.UpdateCardRequest;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.Priority;
import com.taskboard.security.AuthorizationService;
import com.taskboard.security.WithMockUserPrincipal;
import com.taskboard.service.CardMovementService;
import com.taskboard.service.CardService;
import com.taskboard.service.LabelService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Web slice for the card endpoints: the status codes actually declared, the {@code @Valid}
 * rejections, the {@code @PreAuthorize} rule on each handler and path-variable conversion.
 *
 * <p>Same harness as {@code BoardControllerTest} — full context, {@code springSecurity()} applied to
 * MockMvc and {@code AuthorizationService} replaced with a mock, so each rule can be denied
 * individually and the handler observed to never run.
 *
 * <p>The two {@code /cards/{cardId}/labels/{labelId}} routes are declared on {@code LabelController}
 * rather than {@code CardController}, but they are card-scoped, authorized by
 * {@code canModifyCard(#cardId)} and the frontend calls them from the card modal, so they are
 * covered here with the rest of the card surface.
 */
@SpringBootTest
@ActiveProfiles("test")
class CardControllerTest {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext context;

    /**
     * Spring Boot 4 configures Jackson 3 ({@code tools.jackson.databind}), so this injects that bean
     * rather than constructing a mapper.
     *
     * <p>A bare {@code new com.fasterxml.jackson.databind.ObjectMapper()} — Jackson 2, still on the
     * classpath via jjwt — cannot serialise {@code CreateCardRequest} at all, because its
     * {@code LocalDate dueDate} needs a JSR-310 handler and {@code jackson-datatype-jsr310} is not a
     * dependency here: Jackson 3 has {@code java.time} support built in, so
     * {@code findAndRegisterModules()} finds nothing to register and the body fails to serialise
     * before the request is ever sent. Using the configured bean also means this test encodes
     * request bodies exactly the way the application decodes them.
     */
    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private CardService cardService;

    @MockitoBean
    private CardMovementService cardMovementService;

    @MockitoBean
    private LabelService labelService;

    @MockitoBean
    private AuthorizationService authorizationService;

    private CardDTO testCard;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .apply(springSecurity())
                .build();

        testCard = CardDTO.builder()
                .id(1L)
                .title("Test Card")
                .description("Test Description")
                .boardId(3L)
                .listId(2L)
                .listName("To Do")
                .position(0)
                .priority(Priority.MEDIUM)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        // Allow every rule by default; the authorization tests below deny them one at a time.
        when(authorizationService.canAccessList(anyLong())).thenReturn(true);
        when(authorizationService.canModifyList(anyLong())).thenReturn(true);
        when(authorizationService.canAccessCard(anyLong())).thenReturn(true);
        when(authorizationService.canModifyCard(anyLong())).thenReturn(true);
    }

    private static CreateCardRequest.CreateCardRequestBuilder validCreateRequest() {
        return CreateCardRequest.builder()
                .title("New Card")
                .description("New Description")
                .listId(2L)
                .position(0)
                .priority(Priority.HIGH)
                .dueDate(LocalDate.of(2026, 1, 31));
    }

    private static UpdateCardRequest.UpdateCardRequestBuilder validUpdateRequest() {
        return UpdateCardRequest.builder()
                .title("Renamed Card")
                .description("Updated Description")
                .priority(Priority.LOW);
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    // ── happy paths and declared status codes ───────────────────────────

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCardsByList_ShouldReturn200WithTheList() throws Exception {
        when(cardService.getCardsByListId(2L)).thenReturn(List.of(testCard));

        mockMvc.perform(get("/api/v1/cards/list/2"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].title").value("Test Card"));
    }

    /**
     * An empty list is still a 200 with {@code []} — the absence of cards in a list is not a 404.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCardsByList_WithNoCards_ShouldReturn200WithAnEmptyArray() throws Exception {
        when(cardService.getCardsByListId(2L)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/cards/list/2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCard_ShouldReturn200WithTheCard() throws Exception {
        when(cardService.getCardById(1L)).thenReturn(testCard);

        mockMvc.perform(get("/api/v1/cards/1"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.listId").value(2))
                .andExpect(jsonPath("$.priority").value("MEDIUM"))
                // The compact constructor normalises a null label collection to an empty one, so the
                // client never has to null-check it.
                .andExpect(jsonPath("$.labels").isArray())
                .andExpect(jsonPath("$.labels.length()").value(0));
    }

    /**
     * Creation is the only card route that answers 201, and it carries the created card rather than
     * just a Location header.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_ShouldReturn201WithTheCreatedCard() throws Exception {
        when(cardService.createCard(any(CreateCardRequest.class), anyLong())).thenReturn(testCard);

        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().build())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1));
    }

    /**
     * The acting user comes from the authenticated principal, never from the request body — a client
     * must not be able to create a card as somebody else.
     */
    @Test
    @WithMockUserPrincipal(id = 42L, username = "testuser", roles = {"USER"})
    void createCard_ShouldAttributeTheCardToTheAuthenticatedPrincipal() throws Exception {
        when(cardService.createCard(any(CreateCardRequest.class), anyLong())).thenReturn(testCard);

        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().build())))
                .andExpect(status().isCreated());

        verify(cardService).createCard(any(CreateCardRequest.class), eq(42L));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void updateCard_ShouldReturn200WithTheUpdatedCard() throws Exception {
        when(cardService.updateCard(eq(1L),
                any(UpdateCardRequest.class), anyLong())).thenReturn(testCard);

        mockMvc.perform(put("/api/v1/cards/1")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validUpdateRequest().build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    /**
     * A move is a POST to a sub-resource and answers 200 with the moved card, so the client can
     * reconcile the position the server actually assigned.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void moveCard_ShouldReturn200WithTheMovedCard() throws Exception {
        when(cardMovementService.moveCard(eq(1L),
                any(CardMoveDTO.class), anyLong())).thenReturn(testCard);

        mockMvc.perform(post("/api/v1/cards/1/move")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new CardMoveDTO(5L, 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void deleteCard_ShouldReturn204WithNoBody() throws Exception {
        mockMvc.perform(delete("/api/v1/cards/1").with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(cardService).deleteCard(1L, 1L);
    }

    // ── request validation ──────────────────────────────────────────────

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_WithBlankTitle_ShouldReturn400AndNotReachTheService() throws Exception {
        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().title("   ").build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Validation failed"))
                .andExpect(jsonPath("$.validationErrors.title").value("Card title is required"));

        verifyNoInteractions(cardService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_WithoutListId_ShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().listId(null).build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.listId").value("List ID is required"));

        verifyNoInteractions(cardService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_WithOverlongTitle_ShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().title("x".repeat(256)).build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.title")
                        .value("Card title must be between 1 and 255 characters"));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_WithNegativePosition_ShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().position(-1).build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.position").value("Position cannot be negative"));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void updateCard_WithBlankTitle_ShouldReturn400AndNotReachTheService() throws Exception {
        mockMvc.perform(put("/api/v1/cards/1")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validUpdateRequest().title("").build())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.title").exists());

        verifyNoInteractions(cardService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void moveCard_WithoutNewListId_ShouldReturn400AndNotReachTheService() throws Exception {
        mockMvc.perform(post("/api/v1/cards/1/move")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new CardMoveDTO(null, 1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.newListId").value("New list ID is required"));

        verifyNoInteractions(cardMovementService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void moveCard_WithNegativePosition_ShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/v1/cards/1/move")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new CardMoveDTO(5L, -1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.newPosition")
                        .value("Position cannot be negative"));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void moveCard_WithMalformedBody_ShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/v1/cards/1/move")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newListId\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed request body"));

        verifyNoInteractions(cardMovementService);
    }

    // ── path variables ──────────────────────────────────────────────────

    /**
     * A non-numeric id is a conversion failure during argument resolution, so it is rejected before
     * the authorization rule can be evaluated at all — the rule's argument does not exist yet.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCard_WithNonNumericId_ShouldReturn400BeforeAuthorizationIsConsulted() throws Exception {
        mockMvc.perform(get("/api/v1/cards/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'id'"));

        verifyNoInteractions(cardService);
        verify(authorizationService, never()).canAccessCard(anyLong());
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCardsByList_WithNonNumericListId_ShouldReturn400() throws Exception {
        mockMvc.perform(get("/api/v1/cards/list/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for 'listId'"));

        verifyNoInteractions(cardService);
    }

    /**
     * The path variable is what reaches the service, not a value derived from the body.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void updateCard_ShouldPassThePathVariableToTheService() throws Exception {
        when(cardService.updateCard(anyLong(), any(UpdateCardRequest.class), anyLong()))
                .thenReturn(testCard);

        mockMvc.perform(put("/api/v1/cards/77")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validUpdateRequest().build())))
                .andExpect(status().isOk());

        verify(cardService).updateCard(eq(77L),
                any(UpdateCardRequest.class), eq(1L));
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCard_WithAnUnsupportedMethod_ShouldReturn405() throws Exception {
        mockMvc.perform(patch("/api/v1/cards/1").with(csrf()))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(cardService);
    }

    // ── authorization ───────────────────────────────────────────────────

    @Test
    void getCard_WithoutAuthentication_ShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/v1/cards/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        verifyNoInteractions(cardService);
    }

    /**
     * Reading a card needs only board access, which any member has.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCard_WhenBoardAccessIsDenied_ShouldReturn403AndNotReachTheService() throws Exception {
        when(authorizationService.canAccessCard(1L)).thenReturn(false);

        mockMvc.perform(get("/api/v1/cards/1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        verifyNoInteractions(cardService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCardsByList_WhenListAccessIsDenied_ShouldReturn403() throws Exception {
        when(authorizationService.canAccessList(2L)).thenReturn(false);

        mockMvc.perform(get("/api/v1/cards/list/2"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(cardService);
    }

    /**
     * Creation is authorized against the list named in the <em>body</em>, not against a path
     * variable, so the rule has to read {@code #request.listId()}.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void createCard_WhenListModificationIsDenied_ShouldReturn403AndNotReachTheService() throws Exception {
        when(authorizationService.canModifyList(2L)).thenReturn(false);

        mockMvc.perform(post("/api/v1/cards")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validCreateRequest().listId(2L).build())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(cardService);
        verify(authorizationService).canModifyList(2L);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void updateCard_WhenCardModificationIsDenied_ShouldReturn403AndNotReachTheService() throws Exception {
        when(authorizationService.canModifyCard(1L)).thenReturn(false);

        mockMvc.perform(put("/api/v1/cards/1")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(validUpdateRequest().build())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(cardService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void moveCard_WhenCardModificationIsDenied_ShouldReturn403AndNotReachTheService() throws Exception {
        when(authorizationService.canModifyCard(1L)).thenReturn(false);

        mockMvc.perform(post("/api/v1/cards/1/move")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(new CardMoveDTO(5L, 2))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(cardMovementService);
    }

    /**
     * Deletion requires only EDITOR on the board, not OWNER — {@code canModifyCard}, not a
     * delete-specific rule. Pinned so a later tightening of the rule is a visible change.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void deleteCard_WhenCardModificationIsDenied_ShouldReturn403AndNotReachTheService() throws Exception {
        when(authorizationService.canModifyCard(1L)).thenReturn(false);

        mockMvc.perform(delete("/api/v1/cards/1").with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(cardService);
        verify(authorizationService).canModifyCard(1L);
    }

    // ── card-scoped label assignment ────────────────────────────────────

    /**
     * Pins current behaviour, and it is inconsistent: assigning a label answers <b>200 with an empty
     * body</b> while its DELETE sibling answers 204. Both are {@code ResponseEntity<Void>} state
     * changes on the same sub-resource, so POST ought to be 204 as well (or 201, if the assignment
     * is to be treated as a created sub-resource).
     *
     * <p>Reported, not fixed — changing it is a client-visible contract change.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void assignLabel_ShouldReturn200WithAnEmptyBody() throws Exception {
        mockMvc.perform(post("/api/v1/cards/1/labels/9").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        verify(labelService).assignLabelToCard(1L, 9L);
    }

    /**
     * The DELETE sibling, for contrast: 204, which is what the POST above should also be.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void removeLabel_ShouldReturn204() throws Exception {
        mockMvc.perform(delete("/api/v1/cards/1/labels/9").with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(labelService).removeLabelFromCard(1L, 9L);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void assignLabel_WhenCardModificationIsDenied_ShouldReturn403() throws Exception {
        when(authorizationService.canModifyCard(1L)).thenReturn(false);

        mockMvc.perform(post("/api/v1/cards/1/labels/9").with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(labelService);
    }

    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void removeLabel_WhenCardModificationIsDenied_ShouldReturn403() throws Exception {
        when(authorizationService.canModifyCard(1L)).thenReturn(false);

        mockMvc.perform(delete("/api/v1/cards/1/labels/9").with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(labelService);
    }

    /**
     * Reading a card's labels is a read, so it is authorized with {@code canAccessCard} rather than
     * {@code canModifyCard} — a MEMBER who cannot edit must still see them.
     */
    @Test
    @WithMockUserPrincipal(id = 1L, username = "testuser", roles = {"USER"})
    void getCardLabels_ShouldRequireOnlyReadAccess() throws Exception {
        when(labelService.getLabelsForCard(1L)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/cards/1/labels"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        verify(authorizationService).canAccessCard(1L);
        verify(authorizationService, never()).canModifyCard(1L);
    }
}
