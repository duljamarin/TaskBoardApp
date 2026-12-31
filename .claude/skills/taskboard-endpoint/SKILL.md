---
name: taskboard-endpoint
description: Add or change a REST endpoint in the TaskBoardApp stack end-to-end — controller, request/response records, the static DTO factory that matches the fetch depth, @PreAuthorize method security, and the matching frontend api module and type. Use this whenever work touches the HTTP surface of this repo, even when the request only mentions a controller, a DTO, "expose X", "add an API for X", "return Y on the board response", or a frontend call that needs a new backend route — and use it when reviewing such a change, since the easiest mistakes here (a DTO factory walking a collection that was never fetched, a missing authorization check, a response type that drifts from frontend/src/types) are invisible in the diff itself.
---

# Adding or changing a REST endpoint

## The layering, and what each layer is allowed to know

```
controller/     @RestController — HTTP shape, validation trigger, @PreAuthorize. No business logic.
service/        Business logic. Owns @Transactional and all cache annotations. Publishes app events.
repository/     Spring Data JPA. JOIN FETCH queries live here, not in the service.
model/dto/request/   Inbound records, Jakarta Validation annotations
model/dto/response/   Outbound records, and the static factories that build them from entities
```

The controller stays thin because authorization, caching and transactions all have to agree on one
unit of work. `BoardController.getBoard` is the whole pattern:

```java
@GetMapping("/{id}")
@PreAuthorize("@authorizationService.canAccessBoard(#id)")
public ResponseEntity<BoardDTO> getBoard(@PathVariable Long id, @CurrentUser UserPrincipal currentUser) {
    log.info("GET /api/v1/boards/{} - User: {} - Getting board", id, currentUser.getUsername());
    BoardDTO board = boardService.getBoardById(id);
    return ResponseEntity.ok(board);
}
```

Nothing else belongs there. If you find yourself reaching for a repository from a controller, the
work belongs in the service — that is where the transaction boundary and the `@Cacheable` /
`@CacheEvict` pair live, and a repository call outside them bypasses both.

## There is no mapper package

Entity → response-DTO conversion is a **static factory method on the response record itself**. There
is no `model/mapper` package; do not create one, and do not add a private `toDTO` to a service
(that is how two slightly different conversions of the same entity end up in the codebase).

Read `backend/src/main/java/com/taskboard/model/dto/response/BoardDTO.java` for the canonical shape.
It is a `@Builder` record that `implements Serializable`, with a compact canonical constructor
normalising nullable collections, and several public factories delegating to one private one:

```java
@Builder
public record BoardDTO(
        Long id, String name, /* ... */ List<ListDTO> lists, List<BoardMemberDTO> members,
        LocalDateTime createdAt, LocalDateTime updatedAt
) implements Serializable {

    public BoardDTO {
        lists = lists == null ? List.of() : List.copyOf(lists);
        members = members == null ? List.of() : List.copyOf(members);
    }

    public static BoardDTO from(Board board) { ... }                                  // no lists, no members
    public static BoardDTO fromWithMembers(Board board, List<BoardMemberDTO> members) { ... }
    public static BoardDTO fromWithDetails(Board board, List<BoardMemberDTO> members) { ... }
}
```

The compact constructor is the single funnel for defaults and null-normalisation, so the Lombok
builder and Jackson (deserialising a cached entry back out of Redis) both get the same result. Put
defaults there, not in the factory — see `CreateCardRequest`, which defaults `priority` to
`Priority.MEDIUM` the same way.

## Pick the factory variant that matches what you actually fetched

This is the convention most worth internalising. `spring.jpa.open-in-view` is **off**
(`application.yml`), so a lazy association is reachable only inside the service's transaction, and
only if it was initialised. A factory that walks `board.getLists()` is therefore a demand on the
caller: load the board through a `JOIN FETCH` query first, or you get N+1 selects inside the
transaction and a `LazyInitializationException` outside it.

Hence the overloads — the *call site* declares the fetch depth it paid for:

| Factory | Requires | Used by |
| --- | --- | --- |
| `BoardDTO.from(board)` | nothing lazy | a board just created/updated |
| `BoardDTO.fromWithMembers(board, members)` | members loaded separately | `BoardService.updateBoard` |
| `BoardDTO.fromWithDetails(board, members)` | lists + cards + labels fetched | `BoardService.getBoardById` |
| `ListDTO.from(list)` | nothing lazy | a list with no cards needed |
| `ListDTO.fromWithCards(list)` | `cards` initialised (`ListRepository.findByIdWithCards`) | nested inside `fromWithDetails` |
| `CardDTO.from(card)` | `list`, `assignedTo`, `labels` initialised (`CardRepository.findByIdWithDetails`) | everywhere a card is returned |

`CardDTO` has only one factory because every field it exposes touches a lazy association — there is
no cheap variant to offer.

**`members` is not a JPA association on `Board`.** Board membership lives in its own `BoardMember`
table, so no fetch on `Board` can bring it along. The caller loads it through
`BoardMemberRepository` and passes it in — `BoardService.members(boardId)` for one board,
`BoardService.membersByBoardId(boardIds)` for a batch. When you add a new read path that must
return members, use one of those rather than adding a mapping to `Board`.

If a new endpoint needs a depth no existing factory covers, add a *named* factory plus the matching
`JOIN FETCH` query on the repository, and say in its javadoc what must be initialised. Do not widen
an existing factory to walk one more association — every current caller would silently start paying
for it.

### Watch the N+1 in list endpoints

`BoardService.getAllBoards` shows the pattern for collections: fetch the aggregate roots, then issue
one batch query per level to populate the persistence context, then map.

```java
List<Long> boardIds = boards.stream().map(Board::getId).toList();
boardRepository.findListsWithCardsByBoardIds(boardIds);          // called for its effect on the
boardRepository.findCardsWithLabelsAndAssigneesByBoardIds(boardIds); // persistence context
Map<Long, List<BoardMemberDTO>> membersByBoardId = membersByBoardId(boardIds);
```

`BoardFetchQueryCountTest` pins the query count for this path, so a regression here fails a test
rather than quietly degrading production.

## Method security

Authorization is `@PreAuthorize` on the controller method, calling the
`@Service("authorizationService")` bean by name. `@EnableMethodSecurity` is on in `SecurityConfig`.
The expression references method parameters with `#`:

```java
@PostMapping
@PreAuthorize("@authorizationService.canModifyList(#request.listId())")      // from the body
@PutMapping("/{id}")
@PreAuthorize("@authorizationService.canModifyCard(#id)")                    // from the path
```

Use the existing check for the resource you are touching rather than inventing an inline SpEL
expression — the checks use deliberately lightweight projection queries
(`cardRepository.findBoardIdByCardId`, `listRepository.findBoardIdByListId`) so a permission test
does not drag a whole entity graph into memory. Available today:

- read: `canAccessBoard(boardId)`, `canAccessList(listId)`, `canAccessCard(cardId)`
- write: `canModifyBoard(boardId)`, `canModifyList(listId)`, `canModifyCard(cardId)`, `canModifyLabel(labelId)`
- destructive: `canDeleteBoard(boardId)` (OWNER only)
- comments: `canModifyComment(commentId)` (author or admin), `isCommentAuthor(commentId)` (author only — an admin may delete someone's comment but not rewrite it)

All of these let `ROLE_ADMIN` / `ROLE_MODERATOR` through, and resolve the acting user from
`SecurityContextHolder`. If you need a new check, add it to `AuthorizationService` next to its
siblings so the role hierarchy (`OWNER > EDITOR > MEMBER`, via `BoardMemberRole.atLeast`) stays in
one place.

A path with no `@PreAuthorize` is still authenticated — `SecurityConfig` permits only
`/api/v1/auth/**`, `/ws/**` and `/actuator/health` anonymously, and gates `/api/v1/admin/**` and
`/actuator/**` behind `ROLE_ADMIN` — but it is *not* scoped to a board. An endpoint that takes a
board, list, card, label or comment id and has no `@PreAuthorize` lets any logged-in user read or
edit another user's board. Treat a missing annotation on such a method as the bug.

Take the acting user from `@CurrentUser UserPrincipal currentUser` (`currentUser.id()`), never from
a request field — a client-supplied user id is a trivial impersonation.

## Request records and error shape

Request records live in `model/dto/request/` and carry Jakarta Validation annotations; the
controller triggers them with `@Valid @RequestBody`. Add `@Validated` on the class when you validate
bare parameters (`@RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit`).

Do not hand-roll error responses. `GlobalExceptionHandler` already maps
`ResourceNotFoundException` → 404, `InvalidRequestException` and the validation failures → 400,
`AccessDeniedException` → 403. Throwing `new ResourceNotFoundException("Card", "id", id)` from the
service is how a 404 is produced.

## The frontend half

Every call goes through the single Axios instance in `frontend/src/api/axios.ts` (base URL
`/api/v1`, proxied by Vite in dev). That instance owns JWT attachment, single-flight token refresh
and the redirect to `/login` on a failed refresh — a bare `fetch` or a second axios client silently
opts out of all three.

Changing an endpoint means touching three files:

1. `frontend/src/api/<resource>.ts` — add the method to the exported object, typed on both sides:
   ```ts
   getActivity: async (boardId: number, limit = 20): Promise<ActivityLog[]> => {
     const response = await api.get<ActivityLog[]>(`/boards/${boardId}/activity`, {
       params: { limit },
     });
     return response.data;
   },
   ```
2. `frontend/src/types/index.ts` — the interface mirroring the response record. Keep it honest
   about what the backend actually sends: `Board.lists` is commented *"Empty unless the board was
   loaded through an endpoint that fetches its lists"*, which is the frontend-visible consequence
   of the factory choice you made on the server. A `LocalDateTime` arrives as a `string`.
3. `frontend/src/api/index.ts` — only if you added a whole new resource module.

State lives in Zustand (`store/boardStore.ts`, `authStore.ts`, `notificationStore.ts`). Note the
Vite dev proxy forwards `/api` to `localhost:8080` (`vite.config.ts`); the WebSocket URL is
separate and hardcoded in `services/websocket.ts`. If a live board update must also reflect the new
data, the STOMP `type` switch is `handleWebSocketMessage` in `components/boards/BoardView.tsx`.

## Before you call it done

- `cd backend && ./mvnw test -Dtest=BoardControllerTest` (or the controller test for your resource)
- `cd frontend && npm run build && npm run lint` — lint runs with `--max-warnings 0`
