package com.taskboard.exception;

import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.lang.reflect.Method;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The status code and {@link ErrorResponse} body produced for every exception the advice maps.
 *
 * <p>Two things are asserted throughout: the status, and that the body is always the same
 * {@code ErrorResponse} shape — the security filter chain writes that same record for filter-level
 * 401/403s, so a handler that drifted from it would split the client's error contract in two.
 *
 * <p>Messages are asserted exactly where the handler substitutes a fixed string for the exception's
 * own, because that substitution is the deliberate part: it is what keeps internal detail from
 * reaching an unauthenticated caller.
 */
@ExtendWith(MockitoExtension.class)
class GlobalExceptionHandlerTest {

    private static final String PATH = "/api/v1/cards/1";

    @Mock
    private HttpServletRequest request;

    @InjectMocks
    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        when(request.getRequestURI()).thenReturn(PATH);
    }

    /** Target for a real {@link MethodParameter}; never invoked. */
    @SuppressWarnings("unused")
    private void annotatedHandlerArgument(String body) {
    }

    private static MethodParameter bodyParameter() {
        try {
            Method method = GlobalExceptionHandlerTest.class
                    .getDeclaredMethod("annotatedHandlerArgument", String.class);
            return new MethodParameter(method, 0);
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** A bean with one real constraint, so a genuine violation set can be produced. */
    private static final class ConstrainedBean {

        @NotBlank(message = "Card title is required")
        private String title = "";
    }

    private static Set<ConstraintViolation<ConstrainedBean>> realViolations() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            return factory.getValidator().validate(new ConstrainedBean());
        }
    }

    private static void assertBody(ResponseEntity<ErrorResponse> response, HttpStatus expected) {
        assertThat(response.getStatusCode()).isEqualTo(expected);
        assertThat(response.getBody()).isNotNull();
        ErrorResponse body = response.getBody();
        assertThat(body.status()).isEqualTo(expected.value());
        assertThat(body.error()).isEqualTo(expected.getReasonPhrase());
        assertThat(body.path()).isEqualTo(PATH);
        assertThat(body.timestamp()).isNotNull();
    }

    // ── 404 ─────────────────────────────────────────────────────────────

    /**
     * The domain exception's own message is echoed back: it names the resource and key the caller
     * asked for, which is information the caller already supplied.
     */
    @Test
    void handleResourceNotFoundException_ShouldReturn404WithTheExceptionMessage() {
        ResourceNotFoundException ex = new ResourceNotFoundException("Card", "id", 1L);

        ResponseEntity<ErrorResponse> response = handler.handleResourceNotFoundException(ex, request);

        assertBody(response, HttpStatus.NOT_FOUND);
        assertThat(response.getBody().message()).isEqualTo("Card not found with id: '1'");
        assertThat(response.getBody().validationErrors()).isNull();
    }

    /**
     * JPA's own not-found is deliberately generic: it surfaces from {@code getReferenceById} and its
     * message carries entity-class detail that the caller has no business seeing.
     */
    @Test
    void handleEntityNotFound_ShouldReturn404WithAGenericMessage() {
        EntityNotFoundException ex =
                new EntityNotFoundException("Unable to find com.taskboard.model.entity.Card with id 1");

        ResponseEntity<ErrorResponse> response = handler.handleEntityNotFound(ex, request);

        assertBody(response, HttpStatus.NOT_FOUND);
        assertThat(response.getBody().message()).isEqualTo("The requested resource was not found");
    }

    @Test
    void handleNoResourceFound_ShouldReturn404RatherThanFallingThroughToTheCatchAll() {
        NoResourceFoundException ex =
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/nope", "nope");

        ResponseEntity<ErrorResponse> response = handler.handleNoResourceFound(ex, request);

        assertBody(response, HttpStatus.NOT_FOUND);
        assertThat(response.getBody().message()).isEqualTo("No such endpoint");
    }

    // ── 400 ─────────────────────────────────────────────────────────────

    @Test
    void handleValidationException_ShouldReturn400WithPerFieldMessages() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "createCardRequest");
        bindingResult.addError(new FieldError("createCardRequest", "title", "Card title is required"));
        bindingResult.addError(new FieldError("createCardRequest", "listId", "List ID is required"));
        MethodArgumentNotValidException ex =
                new MethodArgumentNotValidException(bodyParameter(), bindingResult);

        ResponseEntity<ErrorResponse> response = handler.handleValidationException(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Validation failed");
        assertThat(response.getBody().validationErrors())
                .containsOnly(
                        entry("title", "Card title is required"),
                        entry("listId", "List ID is required"));
    }

    /**
     * A class-level (non-field) error has no field to key on, so it is keyed by the object name
     * instead. Without that branch such an error would be dropped from the response entirely.
     */
    @Test
    void handleValidationException_WithAGlobalError_ShouldKeyItByObjectName() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "cardMoveDTO");
        bindingResult.addError(new ObjectError("cardMoveDTO", "Target list must differ from the source"));
        MethodArgumentNotValidException ex =
                new MethodArgumentNotValidException(bodyParameter(), bindingResult);

        ResponseEntity<ErrorResponse> response = handler.handleValidationException(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().validationErrors())
                .containsEntry("cardMoveDTO", "Target list must differ from the source");
    }

    /**
     * The other validation shape — constraints on {@code @RequestParam}/{@code @PathVariable} — has
     * to produce the identical body, which is why both handlers share one builder.
     */
    @Test
    void handleConstraintViolation_ShouldReturn400WithTheSameBodyShapeAsBodyValidation() {
        ConstraintViolationException ex = new ConstraintViolationException(realViolations());

        ResponseEntity<ErrorResponse> response = handler.handleConstraintViolation(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Validation failed");
        assertThat(response.getBody().validationErrors())
                .containsEntry("title", "Card title is required");
    }

    @Test
    void handleInvalidRequest_ShouldReturn400WithTheExceptionMessage() {
        InvalidRequestException ex = new InvalidRequestException("Position cannot be negative");

        ResponseEntity<ErrorResponse> response = handler.handleInvalidRequest(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Position cannot be negative");
    }

    /**
     * Jackson's message quotes the offending input and the target class; the handler replaces it
     * with a fixed string rather than reflecting either back.
     */
    @Test
    void handleUnreadableMessage_ShouldReturn400WithoutEchoingTheParserDetail() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error: Unexpected character ('}' (code 125))", mock(HttpInputMessage.class));

        ResponseEntity<ErrorResponse> response = handler.handleUnreadableMessage(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Malformed request body");
    }

    @Test
    void handleTypeMismatch_ShouldReturn400NamingTheOffendingParameter() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "abc", Long.class, "cardId", bodyParameter(), new NumberFormatException("abc"));

        ResponseEntity<ErrorResponse> response = handler.handleTypeMismatch(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Invalid value for 'cardId'");
    }

    @Test
    void handleMissingParameter_ShouldReturn400NamingTheMissingParameter() {
        MissingServletRequestParameterException ex =
                new MissingServletRequestParameterException("boardId", "Long");

        ResponseEntity<ErrorResponse> response = handler.handleMissingParameter(ex, request);

        assertBody(response, HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().message()).isEqualTo("Missing required parameter 'boardId'");
    }

    // ── 401 / 403 ───────────────────────────────────────────────────────

    /**
     * Deliberately ambiguous between "no such user" and "wrong password": distinguishing them hands
     * an attacker a username oracle.
     */
    @Test
    void handleBadCredentialsException_ShouldReturn401WithoutSayingWhichHalfWasWrong() {
        BadCredentialsException ex = new BadCredentialsException("Bad credentials for user 'alice'");

        ResponseEntity<ErrorResponse> response = handler.handleBadCredentialsException(ex, request);

        assertBody(response, HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody().message()).isEqualTo("Invalid username or password");
    }

    /**
     * A deactivated account is 403, not 401: the credentials were right, so re-authenticating will
     * not help and the client should not prompt for them again.
     */
    @Test
    void handleDisabledAccount_ShouldReturn403RatherThan401() {
        DisabledException ex = new DisabledException("User is disabled");

        ResponseEntity<ErrorResponse> response = handler.handleDisabledAccount(ex, request);

        assertBody(response, HttpStatus.FORBIDDEN);
        assertThat(response.getBody().message()).isEqualTo("This account has been deactivated");
    }

    @Test
    void handleAuthenticationException_ShouldReturn401WithoutEchoingTheCause() {
        InsufficientAuthenticationException ex =
                new InsufficientAuthenticationException("Full authentication is required");

        ResponseEntity<ErrorResponse> response = handler.handleAuthenticationException(ex, request);

        assertBody(response, HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody().message()).isEqualTo("Authentication failed");
    }

    /**
     * The message matches the one the filter-level {@code AccessDeniedHandler} writes, so a denial
     * looks the same whether it came from the filter chain or from {@code @PreAuthorize}.
     */
    @Test
    void handleAccessDeniedException_ShouldReturn403WithTheSameMessageAsTheFilterChain() {
        AccessDeniedException ex = new AccessDeniedException("Access is denied");

        ResponseEntity<ErrorResponse> response = handler.handleAccessDeniedException(ex, request);

        assertBody(response, HttpStatus.FORBIDDEN);
        assertThat(response.getBody().message())
                .isEqualTo("Access denied. You do not have permission to access this resource.");
    }

    // ── 405 / 409 ───────────────────────────────────────────────────────

    @Test
    void handleMethodNotSupported_ShouldReturn405() {
        HttpRequestMethodNotSupportedException ex =
                new HttpRequestMethodNotSupportedException("PATCH");

        ResponseEntity<ErrorResponse> response = handler.handleMethodNotSupported(ex, request);

        assertBody(response, HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody().message()).contains("PATCH");
    }

    @Test
    void handleConflict_ShouldReturn409WithTheExceptionMessage() {
        ConflictException ex = new ConflictException("A list with that name already exists");

        ResponseEntity<ErrorResponse> response = handler.handleConflict(ex, request);

        assertBody(response, HttpStatus.CONFLICT);
        assertThat(response.getBody().message()).isEqualTo("A list with that name already exists");
    }

    /**
     * The driver's message names the constraint and often the column value, so it is logged and
     * replaced rather than returned.
     */
    @Test
    void handleDataIntegrityViolation_ShouldReturn409WithoutLeakingTheConstraintName() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint"
                        + " \"uk_users_username\"]");

        ResponseEntity<ErrorResponse> response = handler.handleDataIntegrityViolation(ex, request);

        assertBody(response, HttpStatus.CONFLICT);
        assertThat(response.getBody().message()).isEqualTo("The request conflicts with existing data");
        assertThat(response.getBody().message()).doesNotContain("uk_users_username");
    }

    /**
     * 409 rather than 500: a lost optimistic-lock race is the client's to resolve by re-reading, and
     * the message has to say so.
     */
    @Test
    void handleOptimisticLockingFailure_ShouldReturn409TellingTheClientToReload() {
        OptimisticLockingFailureException ex =
                new OptimisticLockingFailureException("Row was updated by another transaction");

        ResponseEntity<ErrorResponse> response = handler.handleOptimisticLockingFailure(ex, request);

        assertBody(response, HttpStatus.CONFLICT);
        assertThat(response.getBody().message())
                .isEqualTo("This item was changed by someone else. Reload and try again.");
    }

    // ── 503 ─────────────────────────────────────────────────────────────

    /**
     * A lock timeout is transient, so it is 503 and not 409: the same request may well succeed on
     * retry, which is exactly what 503 tells the client.
     */
    @Test
    void handlePessimisticLockingFailure_ShouldReturn503AsTransient() {
        PessimisticLockingFailureException ex =
                new PessimisticLockingFailureException("could not obtain lock on row");

        ResponseEntity<ErrorResponse> response = handler.handlePessimisticLockingFailure(ex, request);

        assertBody(response, HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().message()).isEqualTo("The item is busy. Please try again.");
    }

    // ── 500 ─────────────────────────────────────────────────────────────

    @Test
    void handleGenericException_ShouldReturn500WithoutEchoingTheFault() {
        Exception ex = new IllegalStateException("connection pool exhausted");

        ResponseEntity<ErrorResponse> response = handler.handleGenericException(ex, request);

        assertBody(response, HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().message())
                .isEqualTo("An unexpected error occurred. Please try again later.");
        assertThat(response.getBody().message()).doesNotContain("connection pool");
    }

    /**
     * Pins current behaviour for {@code IllegalArgumentException}, which has <em>no</em> handler of
     * its own and so lands on the catch-all as a 500.
     *
     * <p>This is the documented intent, not an oversight: {@link InvalidRequestException} exists
     * precisely so that a caller error is a deliberate 400 while a stray
     * {@code IllegalArgumentException} — which is equally a programming fault — is not quietly
     * reported to the client as a bad request. Worth knowing all the same, because any production
     * code that validates with {@code Objects.requireNonNull} or a bare
     * {@code throw new IllegalArgumentException} will surface to the client as a 500 and to the log
     * as an ERROR with a stack trace.
     *
     * <p>Flagged for review, not fixed.
     */
    @Test
    void handleGenericException_WithIllegalArgumentException_ShouldReturn500NotBadRequest() {
        Exception ex = new IllegalArgumentException("position must not be negative");

        ResponseEntity<ErrorResponse> response = handler.handleGenericException(ex, request);

        assertBody(response, HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().message())
                .isEqualTo("An unexpected error occurred. Please try again later.");
    }

    /**
     * The catch-all's signature is {@code Exception}, so a bare {@code RuntimeException} is covered
     * too — nothing escapes the advice as a container-rendered error page.
     */
    @Test
    void handleGenericException_WithAnUnmappedRuntimeException_ShouldStillProduceTheErrorResponseShape() {
        ResponseEntity<ErrorResponse> response =
                handler.handleGenericException(new RuntimeException("boom"), request);

        assertBody(response, HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().validationErrors()).isNull();
    }
}
