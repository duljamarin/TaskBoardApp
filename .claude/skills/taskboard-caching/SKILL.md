---
name: taskboard-caching
description: Work with the Redis cache layer in the TaskBoardApp backend — which cache regions exist and their TTLs from taskboard.cache.*, why boardSummaries is deliberately short-lived, getting @CacheEvict keys right on every mutation, the Serializable requirement and RedisConfig's value serializer, and the two tests that are the real guards since tests run with caching disabled. Use this whenever a change touches @Cacheable/@CacheEvict/@Caching, a service write path on a cached aggregate, a cached response DTO's shape, RedisConfig, or the taskboard.cache.* properties — and whenever a symptom sounds like caching: "stale board", "my update doesn't show up", "500 on the second request", "cache not evicting", or adding a service method that reads or writes boards, lists, cards, labels, members or comments.
---

# Working with the Redis cache

## Caching lives in the service layer

Annotations go on `service/` methods, never on controllers or repositories. The reason is
mechanical: Spring's cache advice is a proxy around the bean, and the service method is the only
place where the cache boundary and the `@Transactional` boundary are the same unit of work. A
`@Cacheable` repository method would be bypassed by every other repository call in the same
transaction; a `@Cacheable` controller method would cache before authorization had resolved what
the caller is allowed to see.

A read is `@Cacheable` + `@Transactional(readOnly = true)`; a write is `@Caching(evict = {...})` +
`@Transactional`. Keep that pairing.

## The regions

| Region | TTL | Key | Holds |
| --- | --- | --- | --- |
| `boards` | `boards-ttl: 30` min | `#id` | one full board DTO: board + lists + cards + labels + members |
| `boardSummaries` | `board-summaries-ttl: 2` min | `'user:' + #userId + ':elevated:' + #isAdminOrModerator` | one user's visible board list |
| `comments` | 10 min | `#cardId` | one card's comment thread |
| *(anything else)* | `default-ttl: 60` min | — | `cacheDefaults` |

TTLs come from `taskboard.cache.*` in `application.yml`, read by `@Value` in
`config/RedisConfig.java`. Change the YAML, not the Java.

Registering a region explicitly in `RedisConfig.cacheManager` matters: `RedisCacheManager` would
otherwise create the name on demand from `cacheDefaults` and silently give it the much longer
60-minute default TTL. A new cache name with no entry in `cacheConfigurations` is a 60-minute cache
whether you meant that or not.

### Why `boardSummaries` is deliberately tiny

`boards` can be evicted precisely — a write names the one board id it touched, so an unrelated
board's cached detail survives. `boardSummaries` cannot. Its elevated entries
(`:elevated:true`) contain *every* non-archived board, so a write anywhere invalidates them, and
the set of elevated users is not derivable from a board id. Those entries therefore take an
`allEntries = true` flush on **every** write in the application.

A two-minute TTL is what bounds the damage of the race that remains: an `allEntries` flush is not
atomic with respect to a concurrent read that is about to repopulate a key, so a stale per-user
board list can slip back in just after a flush. With a 30- or 60-minute TTL it would sit there for
the rest of the hour. Keep this region short; if you find yourself raising it to improve hit rate,
you are trading correctness for a region that is flushed constantly anyway.

## Getting eviction keys right

Every mutation must name the board it touched. The three shapes in use:

```java
// key from a parameter
@Caching(evict = {
        @CacheEvict(value = "boards", key = "#id"),
        @CacheEvict(value = "boardSummaries", allEntries = true)
})
@Transactional
public BoardDTO updateBoard(Long id, UpdateBoardRequest request, Long actingUserId) { ... }

// key from the returned DTO, when the board id is only known after the write
@Caching(evict = {
        @CacheEvict(value = "boards", key = "#result.boardId()"),
        @CacheEvict(value = "boardSummaries", allEntries = true)
})
@Transactional
public CardDTO createCard(CreateCardRequest request, Long userId) { ... }

// a void-looking method made to return the id, so #result can key the eviction
@Caching(evict = {
        @CacheEvict(value = "boards", key = "#result"),
        @CacheEvict(value = "boardSummaries", allEntries = true),
        // The thread of a deleted card would otherwise sit in Redis until its own TTL ran out.
        @CacheEvict(value = "comments", key = "#id")
})
@Transactional
public Long deleteCard(Long id, Long actingUserId) { ... return boardId; }
```

That last one is a convention worth recognising: `CardService.deleteCard` and
`CommentService.deleteComment` return an id their callers are free to ignore, purely so the cache
key can be derived from the result. If you write a delete on a cached aggregate and cannot name the
board from a parameter, return the id rather than falling back to `allEntries` on `boards` — that is
exactly the blanket eviction the region split was introduced to remove.

Rules that follow from the structure:

- **A write to any cached aggregate evicts `boardSummaries` with `allEntries = true`.** Not
  optional — `AdminService.assignRole`, `removeRole` and `toggleUserStatus` all do it, because a
  role or activation change alters which boards a user can see, and the key encodes
  `:elevated:<bool>`.
- **Every write path that can change a board's rendered detail evicts `boards` by id.** That
  includes list, card, label and member writes, not just board writes. `BoardMemberService` and
  `LabelService` evict `boards` by `#boardId` / `#result.boardId()` for this reason.
- **`createBoard` does not evict `boards`.** A brand-new id has no entry to evict, so only the
  per-user lists need clearing. Adding a useless `@CacheEvict` there would also need a key, and
  there is no `#id` parameter to take it from.
- **Deleting a thing evicts everything keyed on it.** `deleteCard` also drops `comments` for that
  card id; otherwise a deleted card's thread lingers until its own TTL expires.
- `@CacheEvict` runs *after* the method returns by default, and `RedisCacheManager` is built
  `.transactionAware()`, so under Redis the eviction lands after commit — a rolled-back write does
  not evict.

## Serialization

Anything that can end up inside a cached value must be `Serializable`. That means all JPA entities,
and the response DTOs that are cached or nested inside a cached one — `BoardDTO`, `ListDTO`,
`CardDTO`, `LabelDTO`, `BoardMemberDTO`, `CommentDTO`. DTOs that are never cached
(`AuthResponse`, `NotificationDTO`, `UserDTO`, `RoleDTO`) are not, so do not treat "all response
DTOs implement Serializable" as the rule — the rule is "everything reachable from a cached value
does". If you add a field to a cached DTO, check that its type qualifies.

`RedisConfig.cacheValueSerializer()` is a `GenericJacksonJsonRedisSerializer` customised with a
`CollectionAwareTypeResolverBuilder`. Read the javadoc there before touching it. The short version:
the stock serializer's default typing skips `final` JDK types, and `List.of(...)` /
`Stream.toList()` both return a `final` `ImmutableCollections$ListN` — so a cached `List` went to
Redis as a bare JSON array with no `@class` hint, while the read side (which deserializes the root
as `Object`) still demanded one. The write succeeded, so **the failure only appeared on the next
request, as a 500 on a cache hit.** That asymmetry is the signature of a serialization bug here:
first request fine, second request 500.

Two safety nets to know about:

- The custom resolver keeps the type hint for collections and maps, and omits it only for enums,
  primitives/wrappers, JSON tree nodes, and `final` types in a `java.*` package. The package check
  is there because records and the DTOs are `final` too.
- `RedisConfig.errorHandler()` turns a `SerializationException` on read into a cache miss: the
  poisoned key is evicted and the call reads through to the database. Without it, an entry written
  by an older build (a different DTO shape) would 500 every read until its TTL ran out. Every other
  cache failure still propagates. So a deploy that changes a cached DTO's shape degrades to
  database reads rather than breaking — but do not rely on that as a migration strategy for a
  change you could have made additively.

## Tests do not exercise the cache — these two do

`src/test/resources/application-test.yml` sets `spring.cache.type: none`, so `@Cacheable` and
`@CacheEvict` are no-ops in almost every test. A green suite proves nothing about eviction
correctness. Two tests are the actual guards, and a change to the cache layer should run both:

**`src/test/java/com/taskboard/service/BoardCacheEvictionTest.java`** — proves *which* key a write
evicts. Note that `spring.cache.type: none` is not enough to get a working cache back, because
`RedisConfig` contributes its own `cacheManager` bean; the test overrides the bean itself:

```java
@TestConfiguration
static class CacheOverride {
    @Bean
    @Primary
    CacheManager testCacheManager() {
        return new ConcurrentMapCacheManager("boards", "boardSummaries", "comments");
    }
}
```

Its central assertion is the invariant the region split exists for — a write to one board must
leave another board's entry warm, which also proves the `#result.boardId()` SpEL actually resolves:

```java
assertThat(cacheManager.getCache("boards").get(untouchedBoardId))
        .as("an unrelated board must survive — this is the whole point of the split")
        .isNotNull();
```

Its two stated limitations are worth respecting: `ConcurrentMapCacheManager` is not
transaction-aware, so it proves *which* key is evicted and not *when*; and it exercises no Redis
serialization.

**`src/test/java/com/taskboard/config/RedisCacheSerializationTest.java`** — round-trips the real
serializer over the shapes actually stored (`List.of()`, a `List<CommentDTO>`, a `BoardDTO` with
nested lists, a `List<BoardDTO>`) with no Redis connection, because `cacheValueSerializer()` is
package-private and static for exactly that purpose. Add a case here when you cache a new shape,
especially a new collection shape.

```bash
cd backend
./mvnw test -Dtest=BoardCacheEvictionTest
./mvnw test -Dtest=RedisCacheSerializationTest
```

When you add a cached region or a new write path, extend the eviction test with the
"unrelated entry survives" assertion for it. A `@CacheEvict` whose key SpEL does not resolve fails
at runtime, not at compile time, and with `spring.cache.type: none` nothing else will catch it.
