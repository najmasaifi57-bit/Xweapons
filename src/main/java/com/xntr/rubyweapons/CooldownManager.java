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
import java.util.UUID;

public class CooldownManager {

    private final JavaPlugin plugin;
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private final Map<UUID, BukkitTask> tasks = new HashMap<>();

    public CooldownManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isOnCooldown(Player player) {
        Long end = cooldowns.get(player.getUniqueId());
        return end != null && end > System.currentTimeMillis();
    }

    public long getRemainingSeconds(Player player) {
        Long end = cooldowns.get(player.getUniqueId());
        if (end == null) return 0;
        return Math.max(0, (end - System.currentTimeMillis() + 999) / 1000);
    }

    public void startCooldown(Player player, int seconds) {
        startCooldown(player, seconds, "Cooldown");
    }

    public void startCooldown(Player player, int seconds, String label) {
        UUID uuid = player.getUniqueId();
        long durationMs = Math.max(1, seconds) * 1000L;
        long endTime = System.currentTimeMillis() + durationMs;
        cooldowns.put(uuid, endTime);

        removeBar(uuid);

        boolean bossbarEnabled = plugin.getConfig().getBoolean("settings.bossbar-enabled", true);
        if (!bossbarEnabled) {
            BukkitTask expiryTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (cooldowns.getOrDefault(uuid, 0L) <= System.currentTimeMillis()) {
                    cooldowns.remove(uuid);
                }
            }, (durationMs / 50L) + 1L);
            tasks.put(uuid, expiryTask);
            return;
        }

        String cleanLabel = (label == null || label.isBlank()) ? "Cooldown" : label;
        BossBar bar = Bukkit.createBossBar(cleanLabel, BarColor.RED, BarStyle.SOLID);
        bar.addPlayer(player);
        bars.put(uuid, bar);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long left = endTime - System.currentTimeMillis();
            if (left <= 0 || !player.isOnline()) {
                cooldowns.remove(uuid);
                removeBar(uuid);
                return;
            }
            double progress = Math.max(0.0, Math.min(1.0, (double) left / durationMs));
            bar.setProgress(progress);
            bar.setTitle(cleanLabel + " §7- §f" + ((left + 999) / 1000) + "s");
        }, 0L, 2L);

        tasks.put(uuid, task);
    }

    private void removeBar(UUID uuid) {
        BukkitTask task = tasks.remove(uuid);
        if (task != null) task.cancel();
        BossBar bar = bars.remove(uuid);
        if (bar != null) bar.removeAll();
    }

    public void clearAll() {
        for (UUID uuid : new HashMap<>(tasks).keySet()) {
            removeBar(uuid);
        }
        cooldowns.clear();
    }
}
