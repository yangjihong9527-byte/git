package com.yunchi.rc.rbac;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;
import java.util.TreeSet;

@Component
public class PermissionCache {
    private static final Logger log = LoggerFactory.getLogger(PermissionCache.class);
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final TypeReference<Set<String>> PERMISSION_SET = new TypeReference<>() { };

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public PermissionCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Set<String> get(ActorContext actor, String roleVersions) {
        try {
            String value = redis.opsForValue().get(key(actor, roleVersions));
            if (value == null) {
                return null;
            }
            return Set.copyOf(json.readValue(value, PERMISSION_SET));
        } catch (Exception ex) {
            // 权限缓存是性能优化，不是授权权威来源；Redis 异常时回退数据库。
            log.warn("Permission cache read failed; falling back to database", ex);
            return null;
        }
    }

    public void put(ActorContext actor, String roleVersions, Set<String> permissions) {
        try {
            String value = json.writeValueAsString(new TreeSet<>(permissions));
            String key = key(actor, roleVersions);
            redis.opsForValue().set(key, value, TTL);
            String index = indexKey(actor.uid());
            redis.opsForSet().add(index, key);
            redis.expire(index, TTL);
        } catch (Exception ex) {
            // 写缓存失败不应阻断请求；数据库仍是权限判断的依据。
            log.warn("Permission cache write failed; continuing without cache", ex);
        }
    }

    public void evictEmployee(long employeeId) {
        try {
            String index = indexKey(employeeId);
            Set<String> keys = redis.opsForSet().members(index);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
            redis.delete(index);
        } catch (Exception ex) {
            // 角色版本变化仍会改变缓存键；清理失败时依赖 TTL 与版本隔离。
            log.warn("Permission cache eviction failed", ex);
        }
    }

    private String key(ActorContext actor, String roleVersions) {
        return "rbac:permissions:" + actor.uid() + ":" + actor.entryType()
                + ":" + actor.tokenVersion() + ":" + roleVersions;
    }

    private String indexKey(long employeeId) {
        return "rbac:permissions:index:" + employeeId;
    }
}
