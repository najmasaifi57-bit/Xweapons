package com.xntr.rubyweapons;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

public class WeaponListener implements Listener {

    private final RubyWeaponsPlugin plugin;
    private final CooldownManager cooldownManager;

    public WeaponListener(RubyWeaponsPlugin plugin, CooldownManager cooldownManager) {
        this.plugin = plugin;
        this.cooldownManager = cooldownManager;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;

        ItemMeta meta = item.getItemMeta();
        NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
        String weaponId = meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;

        event.setCancelled(true);

        int abilityCd = sec.getInt("ability.cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));

        if (cooldownManager.isOnCooldown(player)) {
            String cdMsg = plugin.getConfig()
                    .getString("settings.messages.cooldown", "&cCooldown: &f%time%s")
                    .replace('&', '§')
                    .replace("%time%", String.valueOf(cooldownManager.getRemainingSeconds(player)));
            player.sendMessage(cdMsg);
            return;
        }

        // Dash
        if (sec.getBoolean("dash.enabled", false)) {
            double speed = sec.getDouble("dash.speed", 1.2);
            double yBoost = sec.getDouble("dash.y-boost", 0.2);
            Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
            dir.setY(Math.max(dir.getY(), yBoost));
            player.setVelocity(dir);

            double hitRadius = sec.getDouble("dash.hit-radius", 2.0);
            double dashDmg = sec.getDouble("dash.damage-on-hit", 0.0);
            if (dashDmg > 0) {
                for (Entity e : player.getNearbyEntities(hitRadius, hitRadius, hitRadius)) {
                    if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                        living.damage(dashDmg, player);
                    }
                }
            }
        }

        // Ability
        if (sec.getBoolean("ability.enabled", true)) {
            String type = sec.getString("ability.type", "SHOCKWAVE").toUpperCase();
            double range = sec.getDouble("ability.range", 5.0);
            double damage = sec.getDouble("ability.damage", 8.0);
            int pCount = sec.getInt("ability.particle-count", 40);

            Particle particle;
            try {
                particle = Particle.valueOf(sec.getString("ability.particle", "FLAME").toUpperCase());
            } catch (IllegalArgumentException ex) {
                particle = Particle.FLAME;
            }

            Sound sound;
            try {
                sound = Sound.valueOf(sec.getString("ability.sound", "ENTITY_ENDER_DRAGON_GROWL").toUpperCase());
            } catch (IllegalArgumentException ex) {
                sound = Sound.ENTITY_ENDER_DRAGON_GROWL;
            }

            float vol = (float) sec.getDouble("ability.sound-volume", 0.8);
            float pitch = (float) sec.getDouble("ability.sound-pitch", 1.2);

            Location loc = player.getLocation().add(0, 1, 0);
            player.getWorld().spawnParticle(particle, loc, pCount, range * 0.25, 0.5, range * 0.25, 0.05);
            player.playSound(loc, sound, vol, pitch);

            double mult = type.equals("NOVA") ? 1.35 : 1.0;
            for (Entity entity : player.getNearbyEntities(range, range, range)) {
                if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId())) {
                    living.damage(damage * mult, player);
                    if (type.equals("PULL")) {
                        Vector pull = player.getLocation().toVector().subtract(entity.getLocation().toVector()).normalize().multiply(0.8);
                        entity.setVelocity(pull);
                    } else if (type.equals("SLAM")) {
                        entity.setVelocity(new Vector(0, 0.5, 0));
                    }
                }
            }
        }

        String title = sec.getString("name", weaponId).replace('&', '§');
        cooldownManager.startCooldown(player, abilityCd, title);
    }
}
