package com.xntr.rubyweapons;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class TrustManager {

    private final Map<UUID, Set<UUID>> trusts = new ConcurrentHashMap<>();

    public boolean trust(UUID owner, UUID target) {
        if (owner.equals(target)) {
            return false;
        }
        return trusts.computeIfAbsent(owner, k -> ConcurrentHashMap.newKeySet()).add(target);
    }

    public boolean untrust(UUID owner, UUID target) {
        Set<UUID> set = trusts.get(owner);
        if (set == null) {
            return false;
        }
        boolean removed = set.remove(target);
        if (set.isEmpty()) {
            trusts.remove(owner);
        }
        return removed;
    }

    public boolean isTrusted(UUID owner, UUID target) {
        if (owner == null || target == null || owner.equals(target)) {
            return false;
        }
        Set<UUID> set = trusts.get(owner);
        return set != null && set.contains(target);
    }

    public Set<UUID> getTrusted(UUID owner) {
        return trusts.getOrDefault(owner, Collections.emptySet());
    }
}
