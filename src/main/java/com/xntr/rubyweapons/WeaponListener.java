package com.xntr.rubyweapons;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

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

    /**
     * Applies exact configured HP loss regardless of target armor/protection.
     */
    private void applyAbilityDamage(LivingEntity target, Player attacker, double damage) {
        if (target == null || !target.isValid() || target.isDead()) return;

        double clampedDamage = Math.max(0.0, damage);
        double currentHealth = target.getHealth();
        double newHealth = Math.max(0.0, currentHealth - clampedDamage);

        target.setLastDamageCause(new EntityDamageByEntityEvent(
                attacker,
                target,
                EntityDamageEvent.DamageCause.CUSTOM,
                0.0
        ));

        if (newHealth <= 0.0) {
            target.damage(currentHealth + 1000.0, attacker);
        } else {
            target.setHealth(newHealth);
        }
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();

        ItemStack main = event.getMainHandItem();
        ItemStack off = event.getOffHandItem();
        String weaponId = getWeaponId(main);
        if (weaponId == null) {
            weaponId = getWeaponId(off);
        }
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;

        event.setCancelled(true);

        if (player.isSneaking() && sec.getBoolean("second-ability.enabled", false)) {
            runAbility(player, weaponId, sec, "second-ability", weaponId + "_2", BarColor.PURPLE, false);
        } else {
            runAbility(player, weaponId, sec, "ability", weaponId + "_1", BarColor.RED, true);
        }
    }

    private void spawnAbilityParticles(Player player, Particle particle, String type, double range, int baseCount) {
        Location center = player.getLocation().add(0, 1.0, 0);
        player.getWorld().spawnParticle(particle, center, baseCount, range * 0.25, 0.45, range * 0.25, 0.08);

        int points = 32;
        double ringY = player.getLocation().getY() + 0.35;
        for (int i = 0; i < points; i++) {
            double angle = (2 * Math.PI * i) / points;
            double x = center.getX() + Math.cos(angle) * (range * 0.75);
            double z = center.getZ() + Math.sin(angle) * (range * 0.75);
            player.getWorld().spawnParticle(particle, new Location(player.getWorld(), x, ringY, z), 2, 0.05, 0.05, 0.05, 0.01);
        }

        if (type.equals("SLAM")) {
            player.getWorld().spawnParticle(Particle.EXPLOSION, center, 2, 0.4, 0.2, 0.4, 0.0);
        } else if (type.equals("NOVA")) {
            player.getWorld().spawnParticle(Particle.END_ROD, center, 24, range * 0.35, 0.8, range * 0.35, 0.06);
        } else if (type.equals("PULL")) {
            player.getWorld().spawnParticle(Particle.SWEEP_ATTACK, center, 8, range * 0.3, 0.3, range * 0.3, 0.0);
        } else if (type.equals("SHOCKWAVE")) {
            player.getWorld().spawnParticle(Particle.CRIT, center, 30, range * 0.3, 0.4, range * 0.3, 0.12);
        }
    }

    private void runAxeDrop(Player player, ConfigurationSection sec, String path, Particle particle, Sound sound, float vol, float pitch) {
        double range = sec.getDouble(path + ".range", 12.0);
        double damage = sec.getDouble(path + ".damage", 6.0);
        double dropHeight = sec.getDouble(path + ".drop-height", 8.0);
        int dropTicks = Math.max(1, sec.getInt(path + ".drop-ticks", 16));
        int pCount = sec.getInt(path + ".particle-count", 55);
        int cmd = sec.getInt(path + ".custom-model-data", 0);
        String itemModel = sec.getString(path + ".item-model", sec.getString("item-model", ""));

        LivingEntity target = null;
        double closest = range * range;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                double d = e.getLocation().distanceSquared(player.getLocation());
                if (d < closest) {
                    closest = d;
                    target = living;
                }
            }
        }

        Location impactLoc = (target != null)
                ? target.getLocation().clone()
                : player.getLocation().add(player.getLocation().getDirection().normalize().multiply(Math.min(range, 8.0)));
        World world = impactLoc.getWorld();
        if (world == null) return;

        ItemStack axeItem = new ItemStack(Material.NETHERITE_AXE);
        ItemMeta meta = axeItem.getItemMeta();
        if (meta != null) {
            if (itemModel != null && !itemModel.isBlank()) {
                NamespacedKey modelKey = NamespacedKey.fromString(itemModel.toLowerCase());
                if (modelKey != null) {
                    meta.setItemModel(modelKey);
                }
            } else if (cmd > 0) {
                meta.setCustomModelData(cmd);
            }
            axeItem.setItemMeta(meta);
        }

        Location startLoc = impactLoc.clone().add(0, dropHeight, 0);
        ItemDisplay display = world.spawn(startLoc, ItemDisplay.class, entity -> {
            entity.setItemStack(axeItem);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0),
                    new AxisAngle4f((float) Math.PI, 1f, 0f, 0f),
                    new Vector3f(2.2f, 2.2f, 2.2f),
                    new AxisAngle4f(0f, 0f, 0f, 1f)
            ));
        });

        LivingEntity finalTarget = target;
        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!display.isValid() || tick >= dropTicks) {
                    Location hitLoc = (finalTarget != null && finalTarget.isValid()) ? finalTarget.getLocation() : impactLoc;
                    world.strikeLightningEffect(hitLoc);
                    world.spawnParticle(particle, hitLoc.clone().add(0, 0.8, 0), pCount, 0.9, 0.6, 0.9, 0.12);
                    world.spawnParticle(Particle.EXPLOSION, hitLoc.clone().add(0, 0.5, 0), 3, 0.4, 0.2, 0.4, 0.0);
                    world.playSound(hitLoc, sound, vol, pitch);

                    if (finalTarget != null && finalTarget.isValid()) {
                        applyAbilityDamage(finalTarget, player, damage);
                    }
                    for (Entity e : world.getNearbyEntities(hitLoc, 2.5, 2.5, 2.5)) {
                        if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())
                                && (finalTarget == null || !e.getUniqueId().equals(finalTarget.getUniqueId()))) {
                            applyAbilityDamage(living, player, damage);
                        }
                    }

                    display.remove();
                    cancel();
                    return;
                }

                tick++;
                double progress = (double) tick / dropTicks;
                Location targetNow = (finalTarget != null && finalTarget.isValid()) ? finalTarget.getLocation() : impactLoc;
                Location current = targetNow.clone().add(0, dropHeight * (1.0 - progress), 0);
                display.teleport(current);
                world.spawnParticle(particle, current, 4, 0.15, 0.15, 0.15, 0.02);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void runPullAndLaunch(Player player, ConfigurationSection sec, String path, Particle particle, Sound sound, float vol, float pitch) {
        double range = sec.getDouble(path + ".range", 8.0);
        double damage = sec.getDouble(path + ".damage", 8.0);
        int pullTicks = Math.max(5, sec.getInt(path + ".pull-ticks", 25));
        double pullSpeed = sec.getDouble(path + ".pull-speed", 0.28);
        double launchPower = sec.getDouble(path + ".launch-power", 2.2);
        double launchY = sec.getDouble(path + ".launch-y", 0.75);
        int pCount = sec.getInt(path + ".particle-count", 70);

        List<LivingEntity> victims = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                victims.add(living);
            }
        }
        if (victims.isEmpty()) return;

        player.playSound(player.getLocation(), sound, vol, pitch);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancel();
                    return;
                }

                if (tick >= pullTicks) {
                    Location pLoc = player.getLocation();
                    player.getWorld().spawnParticle(particle, pLoc.clone().add(0, 1, 0), pCount, range * 0.3, 0.5, range * 0.3, 0.15);
                    player.getWorld().spawnParticle(Particle.EXPLOSION, pLoc.clone().add(0, 1, 0), 3, 0.4, 0.3, 0.4, 0.0);

                    for (LivingEntity victim : victims) {
                        if (!victim.isValid()) continue;
                        Vector away = victim.getLocation().toVector().subtract(pLoc.toVector());
                        if (away.lengthSquared() < 0.01) away = player.getLocation().getDirection();
                        away.normalize().multiply(launchPower).setY(launchY);
                        victim.setVelocity(away);
                        applyAbilityDamage(victim, player, damage);
                        victim.getWorld().spawnParticle(particle, victim.getLocation().add(0, 1, 0), 20, 0.4, 0.5, 0.4, 0.1);
                    }
                    cancel();
                    return;
                }

                Location pCenter = player.getLocation().add(0, 1.8, 0);
                for (LivingEntity victim : victims) {
                    if (!victim.isValid()) continue;
                    Vector pull = pCenter.toVector().subtract(victim.getLocation().toVector());
                    if (pull.lengthSquared() > 0.01) {
                        pull.normalize().multiply(pullSpeed);
                        pull.setY(Math.max(pull.getY(), 0.22));
                        victim.setVelocity(pull);
                    }
                    victim.getWorld().spawnParticle(particle, victim.getLocation().add(0, 0.8, 0), 3, 0.2, 0.2, 0.2, 0.01);
                }
                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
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
            player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation().add(0, 0.5, 0), 18, 0.3, 0.2, 0.3, 0.05);

            double hitRadius = sec.getDouble("dash.hit-radius", 2.0);
            double dashDmg = sec.getDouble("dash.damage-on-hit", 0.0);
            if (dashDmg > 0) {
                for (Entity e : player.getNearbyEntities(hitRadius, hitRadius, hitRadius)) {
                    if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                        applyAbilityDamage(living, player, dashDmg);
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

            if (type.equals("AXE_DROP")) {
                runAxeDrop(player, sec, path, particle, sound, vol, pitch);
            } else if (type.equals("PULL_AND_LAUNCH")) {
                runPullAndLaunch(player, sec, path, particle, sound, vol, pitch);
            } else {
                Location loc = player.getLocation().add(0, 1, 0);
                spawnAbilityParticles(player, particle, type, range, pCount);
                player.playSound(loc, sound, vol, pitch);

                for (Entity entity : player.getNearbyEntities(range, range, range)) {
                    if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId())) {
                        applyAbilityDamage(living, player, damage);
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
        }

        String name = sec.getString("name", weaponId).replace('&', '§');
        String tag = path.equals("second-ability") ? " §d(Ability 2)" : "";
        cooldownManager.startCooldown(player, cdSlot, cd, name + tag, color);
    }
}
