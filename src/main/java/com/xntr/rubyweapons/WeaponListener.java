package com.xntr.rubyweapons;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.boss.BarColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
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

    private String getWeaponId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        ItemMeta meta = item.getItemMeta();
        NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        String weaponId = getWeaponId(event.getItem());
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;

        event.setCancelled(true);

        if (player.isSneaking() && sec.getBoolean("second-ability.enabled", false)) {
            String trigger = sec.getString("second-ability.trigger", "SHIFT_RIGHT_CLICK").toUpperCase();
            if (trigger.equals("SHIFT_RIGHT_CLICK")) {
                runAbility(player, weaponId, sec, "second-ability", weaponId + "_2", BarColor.PURPLE, false);
                return;
            }
        }

        runAbility(player, weaponId, sec, "ability", weaponId + "_1", BarColor.RED, true);
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        String weaponId = getWeaponId(event.getMainHandItem());
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;
        if (!sec.getBoolean("second-ability.enabled", false)) return;

        String trigger = sec.getString("second-ability.trigger", "SHIFT_RIGHT_CLICK").toUpperCase();
        if (!trigger.equals("SWAP_HAND_F")) return;

        event.setCancelled(true);
        runAbility(player, weaponId, sec, "second-ability", weaponId + "_2", BarColor.PURPLE, false);
    }

    private void runAbility(
            Player player,
            String weaponId,
            ConfigurationSection sec,
            String path,
            String cdSlot,
            BarColor color,
            boolean allowDash
    ) {
        int cd = sec.getInt(path + ".cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));

        if (cooldownManager.isOnCooldown(player, cdSlot)) {
            String cdMsg = plugin.getConfig()
                    .getString("settings.messages.cooldown", "&cCooldown: &f%time%s")
                    .replace('&', '§')
                    .replace("%time%", String.valueOf(cooldownManager.getRemainingSeconds(player, cdSlot)));
            player.sendMessage(cdMsg);
            return;
        }

        if (allowDash && sec.getBoolean("dash.enabled", false)) {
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

        if (sec.getBoolean(path + ".enabled", true)) {
            String type = sec.getString(path + ".type", "SHOCKWAVE").toUpperCase();
            double range = sec.getDouble(path + ".range", 5.0);
            double damage = sec.getDouble(path + ".damage", 8.0);
            int pCount = sec.getInt(path + ".particle-count", 40);

            Particle particle;
            try {
                particle = Particle.valueOf(sec.getString(path + ".particle", "FLAME").toUpperCase());
            } catch (IllegalArgumentException ex) {
                particle = Particle.FLAME;
            }

            Sound sound;
            try {
                sound = Sound.valueOf(sec.getString(path + ".sound", "ENTITY_ENDER_DRAGON_GROWL").toUpperCase());
            } catch (IllegalArgumentException ex) {
                sound = Sound.ENTITY_ENDER_DRAGON_GROWL;
            }

            float vol = (float) sec.getDouble(path + ".sound-volume", 0.8);
            float pitch = (float) sec.getDouble(path + ".sound-pitch", 1.2);

            Location loc = player.getLocation().add(0, 1, 0);
            player.getWorld().spawnParticle(particle, loc, pCount, range * 0.25, 0.5, range * 0.25, 0.05);
            player.playSound(loc, sound, vol, pitch);

            double mult = type.equals("NOVA") ? 1.35 : 1.0;
            for (Entity entity : player.getNearbyEntities(range, range, range)) {
                if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId())) {
                    living.damage(damage * mult, player);
                    if (type.equals("PULL")) {
                        Vector pull = player.getLocation().toVector()
                                .subtract(entity.getLocation().toVector())
                                .normalize()
                                .multiply(0.8);
                        entity.setVelocity(pull);
                    } else if (type.equals("SLAM")) {
                        entity.setVelocity(new Vector(0, 0.5, 0));
                    }
                }
            }
        }

        String name = sec.getString("name", weaponId).replace('&', '§');
        String tag = path.equals("second-ability") ? " §d(Ability 2)" : "";
        cooldownManager.startCooldown(player, cdSlot, cd, name + tag, color);
    }
}
