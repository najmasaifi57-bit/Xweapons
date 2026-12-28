package com.xntr.rubyweapons;

import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;

public class CooldownManager {

    private final JavaPlugin plugin;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<String, BossBar> bars = new HashMap<>();
    private final Map<String, BukkitTask> tasks = new HashMap<>();

    public CooldownManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    private String key(Player player, String slot) {
        return player.getUniqueId() + ":" + slot;
    }

    public boolean isOnCooldown(Player player, String slot) {
        Long end = cooldowns.get(key(player, slot));
        return end != null && end > System.currentTimeMillis();
    }

    public long getRemainingSeconds(Player player, String slot) {
        Long end = cooldowns.get(key(player, slot));
        if (end == null) return 0;
        return Math.max(0, (end - System.currentTimeMillis() + 999) / 1000);
    }

    public void startCooldown(Player player, String slot, int seconds, String label, BarColor color) {
        String id = key(player, slot);
        long durationMs = Math.max(1, seconds) * 1000L;
        long endTime = System.currentTimeMillis() + durationMs;
        cooldowns.put(id, endTime);

        removeBar(id);

        if (!plugin.getConfig().getBoolean("settings.bossbar-enabled", true)) {
            BukkitTask expiryTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (cooldowns.getOrDefault(id, 0L) <= System.currentTimeMillis()) {
                    cooldowns.remove(id);
                }
            }, (durationMs / 50L) + 1L);
            tasks.put(id, expiryTask);
            return;
        }

        String cleanLabel = (label == null || label.isBlank()) ? "Cooldown" : label;
        BossBar bar = Bukkit.createBossBar(cleanLabel, color, BarStyle.SOLID);
        bar.addPlayer(player);
        bars.put(id, bar);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long left = endTime - System.currentTimeMillis();
            if (left <= 0 || !player.isOnline()) {
                cooldowns.remove(id);
                removeBar(id);
                return;
            }
            double progress = Math.max(0.0, Math.min(1.0, (double) left / durationMs));
            bar.setProgress(progress);
            bar.setTitle(cleanLabel + " §7- §f" + ((left + 999) / 1000) + "s");
        }, 0L, 2L);

        tasks.put(id, task);
    }

    private void removeBar(String id) {
        BukkitTask task = tasks.remove(id);
        if (task != null) task.cancel();
        BossBar bar = bars.remove(id);
        if (bar != null) bar.removeAll();
    }

    public void clearAll() {
        for (String id : new HashMap<>(tasks).keySet()) {
            removeBar(id);
        }
        cooldowns.clear();
    }
}
