package com.taskboard.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.repository.configuration.EnableRedisRepositories;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.util.ClassUtils;

import tools.jackson.core.TreeNode;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;
import tools.jackson.databind.jsontype.impl.DefaultTypeResolverBuilder;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Redis configuration for caching.
 * Configures cache manager with different TTLs for various cache regions.
 */
@Slf4j
@Configuration
@EnableCaching
@EnableRedisRepositories(basePackages = "com.taskboard.repository.redis")
public class RedisConfig implements CachingConfigurer {

    @Value("${taskboard.cache.default-ttl:60}")
    private long defaultTtlMinutes;

    @Value("${taskboard.cache.boards-ttl:30}")
    private long boardsTtlMinutes;

    @Value("${taskboard.cache.board-summaries-ttl:2}")
    private long boardSummariesTtlMinutes;

    @Value("${taskboard.cache.comments-ttl:10}")
    private long commentsTtlMinutes;

    /**
     * Serializer for cached values — {@link RedisSerializer#json()} with the type hint written for
     * collections as well.
     *
     * <p>The stock serializer activates Jackson default typing as {@code NON_FINAL}, and its type
     * resolver deliberately skips {@code final} JDK types. Java's immutable collections are exactly
     * that: {@code List.of(...)} and {@code Stream.toList()} both return a {@code final}
     * {@code java.util.ImmutableCollections$ListN}. A cached {@code List} therefore went to Redis as
     * a bare JSON array with no {@code @class} hint, while the read side — which deserializes the
     * root as {@link Object} — still demanded one, and blew up with "expected
     * {@code JsonToken.VALUE_STRING} ... that contains type id". The write succeeded, so the failure
     * only showed up on the next request, as a 500 on a cache hit.
     *
     * <p>Package-private and static so the round-trip contract can be tested without a Redis
     * connection; see {@code RedisCacheSerializationTest}.
     */
    static RedisSerializer<Object> cacheValueSerializer() {
        return GenericJacksonJsonRedisSerializer.create(builder -> builder
                .enableSpringCacheNullValueSupport(TYPE_PROPERTY)
                .enableUnsafeDefaultTyping()
                .customize(mapper -> mapper.setDefaultTyping(
                        new CollectionAwareTypeResolverBuilder(ALLOW_ALL_TYPES, TYPE_PROPERTY))));
    }

    /** Property Jackson writes the type hint to; matches the stock serializer's default. */
    private static final String TYPE_PROPERTY = "@class";

    /**
     * Cached values are written by this application and never come from an untrusted source, which
     * is the same trade-off {@link RedisSerializer#json()} makes.
     */
    private static final PolymorphicTypeValidator ALLOW_ALL_TYPES = BasicPolymorphicTypeValidator.builder()
            .allowIfBaseType(Object.class)
            .allowIfSubType((context, type) -> true)
            .build();

    /**
     * Mirrors the stock resolver's rules — a type hint for everything except enums, primitives,
     * wrappers and JSON tree nodes — but keeps it for collections and maps, so JDK immutable
     * collections stay readable.
     */
    private static final class CollectionAwareTypeResolverBuilder extends DefaultTypeResolverBuilder {

        private CollectionAwareTypeResolverBuilder(PolymorphicTypeValidator validator, String typeProperty) {
            super(validator, DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY, JsonTypeInfo.Id.CLASS, typeProperty);
        }

        @Override
        public DefaultTypeResolverBuilder withDefaultImpl(Class<?> defaultImpl) {
            return this;
        }

        @Override
        public boolean useForType(JavaType javaType) {

            if (javaType.isJavaLangObject()) {
                return true;
            }

            if (javaType.isCollectionLikeType() || javaType.isMapLikeType()) {
                return true;
            }

            javaType = contentTypeOf(javaType);
            Class<?> rawType = javaType.getRawClass();

            if (javaType.isEnumType() || ClassUtils.isPrimitiveOrWrapper(rawType)) {
                return false;
            }

            // Records and our own DTOs are final too, hence the package check: only JDK finals
            // (String, Long, LocalDateTime, ...) are left without a hint.
            if (javaType.isFinal() && rawType.getPackageName().startsWith("java")) {
                return false;
            }

            return !TreeNode.class.isAssignableFrom(rawType);
        }

        /** Unwraps arrays and reference types such as {@link java.util.Optional} to their content. */
        private static JavaType contentTypeOf(JavaType type) {

            while (type.isArrayType()) {
                type = type.getContentType();
            }

            while (type.isReferenceType()) {
                type = type.getReferencedType();
            }

            return type;
        }
    }

    /**
     * Treats an unreadable cache entry as a cache miss instead of letting it fail the request.
     *
     * <p>An entry written by an older build — a different DTO shape, or the missing type hint fixed
     * in {@link #cacheValueSerializer()} — would otherwise 500 every read until its TTL ran out.
     * The poisoned key is dropped and the call falls through to the database, which re-populates it.
     * Every other cache failure still propagates.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new SimpleCacheErrorHandler() {

            @Override
            public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                if (exception instanceof SerializationException) {
                    log.warn("Discarding unreadable cache entry {}::{} - reading through to the database",
                            cache.getName(), key, exception);
                    cache.evict(key);
                    return;
                }
                super.handleCacheGetError(exception, cache, key);
            }
        };
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        // Use String serializer for keys
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());

        // Use JSON serializer for values (Spring Boot 4.x recommended approach)
        template.setValueSerializer(cacheValueSerializer());
        template.setHashValueSerializer(cacheValueSerializer());

        template.afterPropertiesSet();
        return template;
    }

    @Bean
    public CacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        // Default cache configuration
        RedisCacheConfiguration defaultConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(defaultTtlMinutes))
                .serializeKeysWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(cacheValueSerializer()))
                .disableCachingNullValues();

        // Cache-specific configurations
        Map<String, RedisCacheConfiguration> cacheConfigurations = new HashMap<>();

        // Boards cache — one full board DTO (board + lists + cards + labels + members) per entry,
        // keyed strictly by board id so a write to one board evicts only that board.
        cacheConfigurations.put("boards", defaultConfig
                .entryTtl(Duration.ofMinutes(boardsTtlMinutes)));

        // Per-user board list, keyed by user and whether they hold an elevated role.
        //
        // Separate from "boards" because it cannot be evicted precisely: the elevated entries
        // contain every non-archived board, so any write anywhere invalidates them, and the set of
        // elevated users is not derivable from a board id. Those entries therefore keep an
        // allEntries flush, and this region carries a short TTL to bound the staleness that buys.
        // Registering it explicitly matters — RedisCacheManager would otherwise create the name on
        // demand with cacheDefaults, silently giving it the much longer default TTL.
        cacheConfigurations.put("boardSummaries", defaultConfig
                .entryTtl(Duration.ofMinutes(boardSummariesTtlMinutes)));

        // Comments cache — keyed by cardId, shorter TTL because comments are
        // high-frequency real-time data. Evicted on every write to a card's thread.
        // Completely decoupled from the boards cache — board reads are never affected.
        cacheConfigurations.put("comments", defaultConfig
                .entryTtl(Duration.ofMinutes(commentsTtlMinutes)));


        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(cacheConfigurations)
                .transactionAware()
                .build();
    }
}

