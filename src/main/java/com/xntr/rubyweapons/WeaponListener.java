package com.xntr.rubyweapons;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.boss.BarColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class WeaponListener implements Listener {

    private final RubyWeaponsPlugin plugin;
    private final CooldownManager cooldownManager;

    private final Set<UUID> voidProtectedTargets = new HashSet<>();
    private final Map<Location, BlockData> activeTempBlocks = new HashMap<>();

    public WeaponListener(RubyWeaponsPlugin plugin, CooldownManager cooldownManager) {
        this.plugin = plugin;
        this.cooldownManager = cooldownManager;
    }

    public void restoreAllTempBlocks() {
        for (Map.Entry<Location, BlockData> entry : activeTempBlocks.entrySet()) {
            Block b = entry.getKey().getBlock();
            b.setBlockData(entry.getValue(), false);
        }
        activeTempBlocks.clear();
    }

    private String getWeaponId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        ItemMeta meta = item.getItemMeta();
        NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    private String resolveAttackerWeaponId(Player attacker) {
        String id = getWeaponId(attacker.getInventory().getItemInMainHand());
        if (id == null) id = getWeaponId(attacker.getInventory().getItemInOffHand());
        return id;
    }

    private Particle parseParticle(String name, Particle fallback) {
        if (name == null) return fallback;
        try {
            return Particle.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private Sound parseSound(String name, Sound fallback) {
        if (name == null) return fallback;
        try {
            return Sound.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private void applyAbilityDamage(LivingEntity target, Player attacker, double damage, double knockback, boolean zeroMomentum) {
        if (target == null || !target.isValid() || target.isDead()) return;

        double clamped = Math.max(0.0, damage);
        double currentHp = target.getHealth();
        double nextHp = Math.max(0.0, currentHp - clamped);

        target.setLastDamageCause(new EntityDamageByEntityEvent(
                attacker,
                target,
                EntityDamageEvent.DamageCause.CUSTOM,
                0.0
        ));

        if (nextHp <= 0.0) {
            target.damage(currentHp + 1000.0, attacker);
        } else {
            target.setHealth(nextHp);
        }

        if (zeroMomentum) {
            target.setVelocity(new Vector(0, 0, 0));
        }
        if (knockback > 0.0 && target.isValid() && !target.isDead()) {
            Vector dir = target.getLocation().toVector().subtract(attacker.getLocation().toVector());
            if (dir.lengthSquared() < 0.001) dir = attacker.getLocation().getDirection();
            Vector kb = dir.normalize().multiply(knockback);
            kb.setY(Math.max(0.22, knockback * 0.35));
            target.setVelocity(target.getVelocity().add(kb));
        }
    }

    private void spawnSlashCross(World world, Location center, Vector forward, Particle.DustOptions dust, Particle extra, boolean crossX) {
        Vector right = forward.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 0.001) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = new Vector(0, 1, 0);

        int steps = 9;
        double halfLen = 1.15;

        // Slash 1: '/'
        for (int i = -steps; i <= steps; i++) {
            double t = (double) i / steps;
            Vector offset = right.clone().multiply(t * halfLen).add(up.clone().multiply(t * halfLen));
            Location pt = center.clone().add(offset);
            world.spawnParticle(Particle.DUST, pt, 2, 0.02, 0.02, 0.02, 0.0, dust);
            if (extra != null && Math.abs(i) % 3 == 0) {
                world.spawnParticle(extra, pt, 1, 0.02, 0.02, 0.02, 0.01);
            }
        }

        // Slash 2: '\' (makes 'X' when crossX is true)
        if (crossX) {
            for (int i = -steps; i <= steps; i++) {
                double t = (double) i / steps;
                Vector offset = right.clone().multiply(t * halfLen).add(up.clone().multiply(-t * halfLen));
                Location pt = center.clone().add(offset);
                world.spawnParticle(Particle.DUST, pt, 2, 0.02, 0.02, 0.02, 0.0, dust);
            }
        }
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        String weaponId = getWeaponId(event.getMainHandItem());
        if (weaponId == null) weaponId = getWeaponId(event.getOffHandItem());
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;

        event.setCancelled(true);

        boolean shift = player.isSneaking();
        String path = shift ? "second-ability" : "ability";
        String cdSlot = weaponId + (shift ? "_2" : "_1");
        BarColor bar = shift ? BarColor.PURPLE : BarColor.RED;

        if (shift && !sec.getBoolean("second-ability.enabled", false)) return;

        int cd = sec.getInt(path + ".cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));
        if (cooldownManager.isOnCooldown(player, cdSlot)) {
            String cdMsg = plugin.getConfig()
                    .getString("settings.messages.cooldown", "&cCooldown: &f%time%s")
                    .replace('&', '§')
                    .replace("%time%", String.valueOf(cooldownManager.getRemainingSeconds(player, cdSlot)));
            player.sendMessage(cdMsg);
            return;
        }

        String type = sec.getString(path + ".type", "SHOCKWAVE").toUpperCase();

        switch (type) {
            case "RUBY_SHOCKWAVE" -> runRubyShockwave(player, sec, path);
            case "AXE_DROP" -> runAxeDrop(player, sec, path);
            case "PULL_AND_LAUNCH" -> runPullAndLaunch(player, sec, path);
            case "FROST_DOMAIN" -> runFrostDomain(player, sec, path);
            case "FROST_DASH" -> runFrostDashParticlesOnly(player, sec, path);
            case "VOID_PULSE" -> runVoidPulse(player, sec, path);
            case "VOID_RIFT_SAVE" -> runVoidRiftSaveTargetOnly(player, sec, path);
            default -> runGenericAbility(player, sec, path, type, !shift);
        }

        String weaponName = sec.getString("name", weaponId).replace('&', '§');
        String abilityName = sec.getString(path + ".display-name", type.replace('_', ' ')).replace('&', '§');
        String bossLabel = weaponName + " §7- §f" + abilityName;
        cooldownManager.startCooldown(player, cdSlot, cd, bossLabel, bar);
    }

    // --- PER-HIT SLASH FX + PASSIVES FOR ALL 4 WEAPONS ---
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onWeaponHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        String weaponId = resolveAttackerWeaponId(attacker);
        if (weaponId == null) return;

        ConfigurationSection weaponSec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (weaponSec == null) return;

        World world = target.getWorld();
        Location hitLoc = target.getLocation().add(0, 1.15, 0);
        Vector forward = attacker.getLocation().getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(0, 0, 1);
        forward.normalize();

        switch (weaponId) {
            case "ruby_blade" -> {
                Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(235, 20, 40), 1.6f);
                spawnSlashCross(world, hitLoc, forward, crimson, Particle.FLAME, true);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.1f);
                world.playSound(hitLoc, Sound.ENTITY_BLAZE_HURT, 0.55f, 1.35f);
            }
            case "frost_scythe" -> {
                Particle.DustOptions ice = new Particle.DustOptions(Color.fromRGB(120, 230, 255), 1.55f);
                spawnSlashCross(world, hitLoc, forward, ice, Particle.SNOWFLAKE, true);
                world.playSound(hitLoc, Sound.BLOCK_GLASS_BREAK, 0.65f, 1.45f);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.75f, 1.2f);
            }
            case "storm_axe" -> {
                Particle.DustOptions volt = new Particle.DustOptions(Color.fromRGB(255, 225, 50), 1.55f);
                spawnSlashCross(world, hitLoc, forward, volt, Particle.ELECTRIC_SPARK, true);
                world.playSound(hitLoc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.65f, 1.4f);
                world.playSound(hitLoc, Sound.ITEM_AXE_SCRAPE, 0.95f, 0.85f);

                ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
                double boltChance = passive != null ? passive.getDouble("lightning-chance-percent", 22.0) : 22.0;
                if (Math.random() * 100.0 <= boltChance) {
                    world.strikeLightningEffect(target.getLocation());
                    world.playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0f, 1.1f);
                    double extraDmg = passive != null ? passive.getDouble("lightning-damage", 2.0) : 2.0;
                    if (extraDmg > 0) {
                        applyAbilityDamage(target, attacker, extraDmg, 0.0, false);
                    }
                }
            }
            case "void_dagger" -> {
                Particle.DustOptions voidBlack = new Particle.DustOptions(Color.fromRGB(22, 8, 36), 1.7f);
                spawnSlashCross(world, hitLoc, forward, voidBlack, Particle.PORTAL, true);
                world.playSound(hitLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.75f, 1.55f);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 0.75f);
            }
            default -> { }
        }

        ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
        if (passive == null || !passive.getBoolean("enabled", true)) return;

        double chance = passive.getDouble("chance-percent", 25.0);
        if (Math.random() * 100.0 > chance) return;

        double mult = passive.getDouble("damage-multiplier", 1.5);
        event.setDamage(event.getDamage() * mult);

        if (weaponId.equals("frost_scythe")) {
            int freezeTicks = passive.getInt("freeze-ticks", 140);
            target.setFreezeTicks(Math.max(target.getFreezeTicks(), freezeTicks));
        } else if (weaponId.equals("void_dagger")) {
            Vector targetLook = target.getLocation().getDirection().setY(0).normalize();
            Vector attackerToTarget = target.getLocation().toVector().subtract(attacker.getLocation().toVector()).setY(0);
            if (attackerToTarget.lengthSquared() > 0.001) {
                attackerToTarget.normalize();
                if (targetLook.dot(attackerToTarget) > 0.25) {
                    Vector towardAttacker = attacker.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
                    if (towardAttacker.lengthSquared() > 0.001) {
                        double pullDist = passive.getDouble("backstab-pull-blocks", 1.0);
                        Location pullDest = target.getLocation().add(towardAttacker.normalize().multiply(pullDist));
                        target.teleport(pullDest);
                        world.spawnParticle(Particle.PORTAL, pullDest.clone().add(0, 1, 0), 25, 0.3, 0.4, 0.3, 0.15);
                        world.playSound(pullDest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.85f, 1.8f);
                    }
                }
            }
        } else if (weaponId.equals("ruby_blade")) {
            target.setFireTicks(Math.max(target.getFireTicks(), 40));
            world.spawnParticle(Particle.FLAME, hitLoc, 16, 0.3, 0.3, 0.3, 0.05);
        }
    }

    // --- RUBY BLADE ---
    private void runRubyShockwave(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 5.5);
        double damage = sec.getDouble(path + ".damage", 6.0);
        double knockback = sec.getDouble(path + ".knockback", 0.45);
        int count = sec.getInt(path + ".particle-count", 140);

        Location center = player.getLocation().add(0, 1.0, 0);
        World world = player.getWorld();

        Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(220, 20, 40), 1.6f);
        Particle.DustOptions bloodRed = new Particle.DustOptions(Color.fromRGB(130, 0, 15), 2.1f);

        world.spawnParticle(Particle.DUST, center, count, range * 0.45, 0.7, range * 0.45, 0.05, crimson);
        world.spawnParticle(Particle.DUST, center, count / 2, range * 0.35, 0.5, range * 0.35, 0.02, bloodRed);
        world.spawnParticle(Particle.FLAME, center, 65, range * 0.35, 0.4, range * 0.35, 0.14);
        world.spawnParticle(Particle.CRIT, center, 45, range * 0.35, 0.5, range * 0.35, 0.2);

        int ringPoints = 48;
        for (int i = 0; i < ringPoints; i++) {
            double angle = (2 * Math.PI * i) / ringPoints;
            Location ringLoc = center.clone().add(Math.cos(angle) * range, -0.5, Math.sin(angle) * range);
            world.spawnParticle(Particle.DUST, ringLoc, 4, 0.1, 0.1, 0.1, 0.0, crimson);
        }

        Sound sound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_GENERIC_EXPLODE);
        world.playSound(center, sound, (float) sec.getDouble(path + ".sound-volume", 1.2), (float) sec.getDouble(path + ".sound-pitch", 0.75));
        world.playSound(center, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.9f, 1.1f);

        for (Entity e : world.getNearbyEntities(center, range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                applyAbilityDamage(living, player, damage, knockback, false);
            }
        }

        if (sec.getBoolean("dash.enabled", false)) {
            runDamageDash(player, sec.getConfigurationSection("dash"));
        }
    }

    private void runDamageDash(Player player, ConfigurationSection dashSec) {
        if (dashSec == null) return;
        double speed = dashSec.getDouble("speed", 1.55);
        double yBoost = dashSec.getDouble("y-boost", 0.42);
        double radius = dashSec.getDouble("hit-radius", 2.4);
        double damage = dashSec.getDouble("damage-on-hit", 5.0);
        double kb = dashSec.getDouble("knockback", 0.55);
        int maxTicks = dashSec.getInt("max-ticks", 28);

        Sound launchSound = parseSound(dashSec.getString("launch-sound"), Sound.ENTITY_ENDER_DRAGON_FLAP);
        Sound landSound = parseSound(dashSec.getString("land-sound"), Sound.ENTITY_GENERIC_EXPLODE);
        Particle trailParticle = parseParticle(dashSec.getString("trail-particle"), Particle.DUST);
        Particle landParticle = parseParticle(dashSec.getString("land-particle"), Particle.EXPLOSION);

        Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
        dir.setY(Math.max(dir.getY(), yBoost));
        player.setVelocity(dir);
        player.playSound(player.getLocation(), launchSound, 1.1f, 1.15f);

        Set<UUID> hitOnce = new HashSet<>();
        Particle.DustOptions underFeetRed = new Particle.DustOptions(Color.fromRGB(255, 30, 50), 1.4f);

        new BukkitRunnable() {
            int tick = 0;
            boolean wasAirborne = false;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancel();
                    return;
                }
                tick++;

                World world = player.getWorld();
                Location feet = player.getLocation().clone().add(0, 0.1, 0);
                boolean airborne = !player.isOnGround();
                if (airborne) wasAirborne = true;

                if (airborne) {
                    Vector back = player.getLocation().getDirection().clone().setY(0).normalize().multiply(-0.45);
                    for (int i = 0; i < 4; i++) {
                        Location linePt = feet.clone().add(back.clone().multiply(i * 0.6));
                        if (trailParticle == Particle.DUST) {
                            world.spawnParticle(Particle.DUST, linePt, 5, 0.12, 0.05, 0.12, 0.0, underFeetRed);
                        } else {
                            world.spawnParticle(trailParticle, linePt, 4, 0.12, 0.05, 0.12, 0.02);
                        }
                    }
                }

                for (Entity e : world.getNearbyEntities(feet, radius, radius, radius)) {
                    if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())
                            && hitOnce.add(living.getUniqueId())) {
                        applyAbilityDamage(living, player, damage, kb, false);
                    }
                }

                if ((wasAirborne && player.isOnGround() && tick > 3) || tick >= maxTicks) {
                    world.playSound(feet, landSound, 1.25f, 0.85f);
                    world.spawnParticle(landParticle, feet, 4, 0.5, 0.2, 0.5, 0.0);
                    world.spawnParticle(Particle.DUST, feet, 90, radius * 0.6, 0.35, radius * 0.6, 0.05, underFeetRed);
                    for (Entity e : world.getNearbyEntities(feet, radius + 0.6, 2.0, radius + 0.6)) {
                        if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())
                                && hitOnce.add(living.getUniqueId())) {
                            applyAbilityDamage(living, player, damage, kb, false);
                        }
                    }
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // --- STORM AXE ---
    private void runAxeDrop(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 12.0);
        double damage = sec.getDouble(path + ".damage", 6.5);
        double knockback = sec.getDouble(path + ".knockback", 0.6);
        double dropHeight = sec.getDouble(path + ".drop-height", 9.0);
        int dropTicks = Math.max(8, sec.getInt(path + ".drop-ticks", 18));
        int pCount = sec.getInt(path + ".particle-count", 70);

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
            String itemModel = sec.getString(path + ".item-model", sec.getString("item-model", ""));
            if (itemModel != null && !itemModel.isBlank()) {
                NamespacedKey key = NamespacedKey.fromString(itemModel.toLowerCase());
                if (key != null) meta.setItemModel(key);
            }
            axeItem.setItemMeta(meta);
        }

        Particle particle = parseParticle(sec.getString(path + ".particle"), Particle.ELECTRIC_SPARK);
        Sound sound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_LIGHTNING_BOLT_THUNDER);
        float vol = (float) sec.getDouble(path + ".sound-volume", 1.1);
        float pitch = (float) sec.getDouble(path + ".sound-pitch", 1.0);

        world.playSound(impactLoc, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 0.7f);

        Location startLoc = impactLoc.clone().add(0, dropHeight, 0);
        ItemDisplay display = world.spawn(startLoc, ItemDisplay.class, entity -> {
            entity.setItemStack(axeItem);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0),
                    new AxisAngle4f((float) (Math.PI * 0.85), 0.8f, 0.2f, 0.4f),
                    new Vector3f(2.0f, 2.0f, 2.0f),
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
                    world.spawnParticle(particle, hitLoc.clone().add(0, 0.8, 0), pCount, 1.1, 0.7, 1.1, 0.16);
                    world.spawnParticle(Particle.CLOUD, hitLoc.clone().add(0, 0.2, 0), 35, 1.6, 0.2, 1.6, 0.05);
                    world.playSound(hitLoc, sound, vol, pitch);

                    for (Entity e : world.getNearbyEntities(hitLoc, 2.6, 2.6, 2.6)) {
                        if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                            applyAbilityDamage(living, player, damage, knockback, false);
                        }
                    }
                    display.remove();
                    cancel();
                    return;
                }

                tick++;
                double t = (double) tick / dropTicks;
                double eased = t * t;
                Location targetNow = (finalTarget != null && finalTarget.isValid()) ? finalTarget.getLocation() : impactLoc;
                Location current = targetNow.clone().add(0, dropHeight * (1.0 - eased), 0);
                display.teleport(current);

                float spin = (float) (tick * 0.35);
                display.setTransformation(new Transformation(
                        new Vector3f(0, 0, 0),
                        new AxisAngle4f(spin, 0.2f, 1.0f, 0.1f),
                        new Vector3f(2.0f, 2.0f, 2.0f),
                        new AxisAngle4f(0f, 0f, 0f, 1f)
                ));
                world.spawnParticle(particle, current, 6, 0.25, 0.35, 0.25, 0.04);
                world.spawnParticle(Particle.SMOKE, current, 4, 0.2, 0.2, 0.2, 0.02);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void runPullAndLaunch(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 8.0);
        double damage = sec.getDouble(path + ".damage", 7.0);
        double knockback = sec.getDouble(path + ".knockback", 0.35);
        int pullTicks = Math.max(6, sec.getInt(path + ".pull-ticks", 25));
        double pullSpeed = sec.getDouble(path + ".pull-speed", 0.28);
        double launchPower = sec.getDouble(path + ".launch-power", 2.2);
        double launchY = sec.getDouble(path + ".launch-y", 0.85);
        int pCount = sec.getInt(path + ".particle-count", 80);

        List<LivingEntity> victims = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                victims.add(living);
            }
        }
        if (victims.isEmpty()) return;

        Particle particle = parseParticle(sec.getString(path + ".particle"), Particle.ELECTRIC_SPARK);
        Sound pullSound = parseSound(sec.getString(path + ".pull-sound"), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM);
        Sound launchSound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_LIGHTNING_BOLT_IMPACT);
        float vol = (float) sec.getDouble(path + ".sound-volume", 1.1);
        float pitch = (float) sec.getDouble(path + ".sound-pitch", 1.0);

        player.playSound(player.getLocation(), pullSound, vol, 1.2f);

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
                    World world = player.getWorld();
                    world.spawnParticle(particle, pLoc.clone().add(0, 1.2, 0), pCount, range * 0.35, 0.7, range * 0.35, 0.18);
                    world.spawnParticle(Particle.SONIC_BOOM, pLoc.clone().add(0, 1.2, 0), 2, 0.3, 0.3, 0.3, 0.0);
                    world.playSound(pLoc, launchSound, vol, pitch);

                    for (LivingEntity victim : victims) {
                        if (!victim.isValid()) continue;
                        Vector away = victim.getLocation().toVector().subtract(pLoc.toVector());
                        if (away.lengthSquared() < 0.01) away = player.getLocation().getDirection();
                        away.normalize().multiply(launchPower).setY(launchY);
                        victim.setVelocity(away);
                        applyAbilityDamage(victim, player, damage, knockback, false);
                        world.spawnParticle(particle, victim.getLocation().add(0, 1, 0), 28, 0.5, 0.6, 0.5, 0.12);
                    }
                    cancel();
                    return;
                }

                if (tick % 6 == 0) {
                    player.playSound(player.getLocation(), Sound.BLOCK_CONDUIT_AMBIENT, 0.7f, 1.4f);
                }

                Location pCenter = player.getLocation().add(0, 2.0, 0);
                for (LivingEntity victim : victims) {
                    if (!victim.isValid()) continue;
                    Vector pull = pCenter.toVector().subtract(victim.getLocation().toVector());
                    if (pull.lengthSquared() > 0.01) {
                        pull.normalize().multiply(pullSpeed);
                        pull.setY(Math.max(pull.getY(), 0.25));
                        victim.setVelocity(pull);
                    }
                    victim.getWorld().spawnParticle(particle, victim.getLocation().add(0, 0.9, 0), 8, 0.35, 0.35, 0.35, 0.04);
                }
                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // --- FROST SCYTHE: F = Particles-only Frost Dash (NO blocks), Shift+F = Frost Domain (visible ice + sparse snow) ---
    private void runFrostDashParticlesOnly(Player player, ConfigurationSection sec, String path) {
        double speed = sec.getDouble(path + ".speed", 1.55);
        double kb = sec.getDouble(path + ".knockback", 0.35);
        double damage = sec.getDouble(path + ".damage", 5.5);
        int durationTicks = sec.getInt(path + ".duration-ticks", 18);

        Vector dir = player.getLocation().getDirection().clone().setY(0.18).normalize().multiply(speed);
        player.setVelocity(dir);
        player.playSound(player.getLocation(), Sound.BLOCK_SNOW_STEP, 1.3f, 0.95f);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_HURT_FREEZE, 0.9f, 1.25f);

        Set<UUID> clipped = new HashSet<>();
        Particle.DustOptions frostTrail = new Particle.DustOptions(Color.fromRGB(140, 235, 255), 1.5f);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!player.isOnline() || tick >= durationTicks) {
                    cancel();
                    return;
                }

                World world = player.getWorld();
                Location loc = player.getLocation();
                Vector back = loc.getDirection().clone().setY(0).normalize().multiply(-0.55);

                for (int i = 0; i < 4; i++) {
                    Location pt = loc.clone().add(back.clone().multiply(i * 0.65)).add(0, 0.4, 0);
                    world.spawnParticle(Particle.SNOWFLAKE, pt, 8, 0.25, 0.25, 0.25, 0.03);
                    world.spawnParticle(Particle.DUST, pt, 6, 0.2, 0.15, 0.2, 0.0, frostTrail);
                }
                world.spawnParticle(Particle.CLOUD, loc.clone().add(0, 0.3, 0), 6, 0.25, 0.1, 0.25, 0.02);

                if (tick % 4 == 0) {
                    world.playSound(loc, Sound.BLOCK_GLASS_STEP, 0.7f, 1.5f);
                }

                for (Entity e : world.getNearbyEntities(loc, 2.2, 2.0, 2.2)) {
                    if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())
                            && clipped.add(living.getUniqueId())) {
                        applyAbilityDamage(living, player, damage, kb, true);
                    }
                }
                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void runFrostDomain(Player player, ConfigurationSection sec, String path) {
        double radius = sec.getDouble(path + ".range", 6.0);
        double dps = sec.getDouble(path + ".damage-per-second", 4.0);
        int durationSec = sec.getInt(path + ".duration-seconds", 6);
        World world = player.getWorld();
        Location origin = player.getLocation();

        world.playSound(origin, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.75f);
        world.playSound(origin, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.0f, 0.9f);

        Map<Location, BlockData> saved = new HashMap<>();
        int rInt = (int) Math.ceil(radius);

        for (int dx = -rInt; dx <= rInt; dx++) {
            for (int dz = -rInt; dz <= rInt; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                Block ground = world.getHighestBlockAt(origin.getBlockX() + dx, origin.getBlockZ() + dz);
                if (ground.getType().isSolid() && ground.getType() != Material.BEDROCK) {
                    Location gLoc = ground.getLocation();
                    if (!activeTempBlocks.containsKey(gLoc)) {
                        saved.put(gLoc, ground.getBlockData().clone());
                        activeTempBlocks.put(gLoc, ground.getBlockData().clone());
                        ground.setType(Material.PACKED_ICE, false);
                    }
                    // Sparse snow so ice blocks remain clearly visible
                    if ((Math.abs(dx) + Math.abs(dz)) % 3 == 0) {
                        Block above = ground.getRelative(0, 1, 0);
                        if (above.getType().isAir()) {
                            Location aLoc = above.getLocation();
                            if (!activeTempBlocks.containsKey(aLoc)) {
                                saved.put(aLoc, above.getBlockData().clone());
                                activeTempBlocks.put(aLoc, above.getBlockData().clone());
                                above.setType(Material.SNOW, false);
                            }
                        }
                    }
                }
            }
        }

        new BukkitRunnable() {
            int elapsedTicks = 0;
            final int totalTicks = durationSec * 20;

            @Override
            public void run() {
                if (elapsedTicks >= totalTicks) {
                    for (Map.Entry<Location, BlockData> e : saved.entrySet()) {
                        Block b = e.getKey().getBlock();
                        b.setBlockData(e.getValue(), false);
                        activeTempBlocks.remove(e.getKey());
                    }
                    world.playSound(origin, Sound.BLOCK_SNOW_BREAK, 1.0f, 0.85f);
                    cancel();
                    return;
                }

                if (elapsedTicks % 10 == 0) {
                    world.spawnParticle(Particle.SNOWFLAKE, origin.clone().add(0, 1.0, 0), 40, radius * 0.6, 0.8, radius * 0.6, 0.03);
                }

                if (elapsedTicks % 20 == 0) {
                    for (Entity e : world.getNearbyEntities(origin, radius + 1.0, 3.0, radius + 1.0)) {
                        if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                            Block standing = living.getLocation().getBlock();
                            Block below = living.getLocation().clone().add(0, -0.5, 0).getBlock();
                            boolean onFrost = saved.containsKey(standing.getLocation()) || saved.containsKey(below.getLocation());
                            if (onFrost) {
                                living.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 4, true, false));
                                living.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 4, true, false));
                                living.setFreezeTicks(Math.max(living.getFreezeTicks(), living.getMaxFreezeTicks()));
                                applyAbilityDamage(living, player, dps, 0.0, false);
                            }
                        }
                    }
                }
                elapsedTicks += 5;
            }
        }.runTaskTimer(plugin, 0L, 5L);
    }

    // --- VOID DAGGER: Target only -> fixed (0, -150, 0), user does NOT teleport ---
    private void runVoidPulse(Player player, ConfigurationSection sec, String path) {
        double radius = sec.getDouble(path + ".range", 7.0);
        double damage = sec.getDouble(path + ".damage", 6.0);
        double kb = sec.getDouble(path + ".knockback", 0.3);
        Location center = player.getLocation().add(0, 1.0, 0);
        World world = player.getWorld();

        world.spawnParticle(Particle.PORTAL, center, 130, radius * 0.45, 0.8, radius * 0.45, 0.25);
        world.playSound(center, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);

        for (Entity e : world.getNearbyEntities(center, radius, radius, radius)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                applyAbilityDamage(living, player, damage, kb, false);
                living.getWorld().spawnParticle(Particle.REVERSE_PORTAL, living.getLocation().add(0, 1, 0), 25, 0.4, 0.5, 0.4, 0.1);
            }
        }
    }

    private void runVoidRiftSaveTargetOnly(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 12.0);
        double saveHp = sec.getDouble(path + ".save-health", 2.5);
        int durationTicks = sec.getInt(path + ".void-duration-ticks", 60);

        RayTraceResult ray = player.getWorld().rayTraceEntities(
                player.getEyeLocation(),
                player.getEyeLocation().getDirection(),
                range,
                0.8,
                entity -> entity instanceof LivingEntity && !entity.getUniqueId().equals(player.getUniqueId())
        );
        if (ray == null || !(ray.getHitEntity() instanceof LivingEntity target)) {
            player.sendMessage("§5Look at an enemy or entity to send into the void.");
            return;
        }

        World world = target.getWorld();
        Location prevTargetLoc = target.getLocation().clone();
        Location voidLoc = new Location(world, 0.0, -150.0, 0.0);

        voidProtectedTargets.add(target.getUniqueId());
        target.teleport(voidLoc);
        world.playSound(prevTargetLoc, Sound.ENTITY_ENDERMAN_SCREAM, 1.1f, 0.65f);
        world.spawnParticle(Particle.PORTAL, prevTargetLoc.clone().add(0, 1, 0), 90, 1.0, 1.0, 1.0, 0.2);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                boolean finished = tick >= durationTicks || !target.isValid() || target.isDead();
                if (finished) {
                    if (target.isValid() && !target.isDead()) {
                        target.teleport(prevTargetLoc);
                        target.setFallDistance(0f);
                        if (target.getHealth() <= saveHp) {
                            target.setHealth(Math.min(target.getMaxHealth(), saveHp));
                        }
                        world.playSound(prevTargetLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 1.25f);
                    }
                    voidProtectedTargets.remove(target.getUniqueId());
                    cancel();
                    return;
                }

                if (target.getHealth() <= saveHp) {
                    target.setHealth(Math.min(target.getMaxHealth(), saveHp));
                    target.teleport(prevTargetLoc);
                    target.setFallDistance(0f);
                    world.playSound(prevTargetLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.4f);
                    voidProtectedTargets.remove(target.getUniqueId());
                    cancel();
                    return;
                }
                tick += 5;
            }
        }.runTaskTimer(plugin, 0L, 5L);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProtectedVoidDamage(EntityDamageEvent event) {
        if (!voidProtectedTargets.contains(event.getEntity().getUniqueId())) return;
        if (!(event.getEntity() instanceof LivingEntity living)) return;

        double saveHp = plugin.getConfig().getDouble("weapons.void_dagger.second-ability.save-health", 2.5);
        if (living.getHealth() - event.getFinalDamage() <= 0.5) {
            event.setCancelled(true);
            living.setHealth(Math.min(living.getMaxHealth(), saveHp));
            living.setFireTicks(0);
            living.setFallDistance(0f);
        }
    }

    private void runGenericAbility(Player player, ConfigurationSection sec, String path, String type, boolean allowDash) {
        double range = sec.getDouble(path + ".range", 5.0);
        double damage = sec.getDouble(path + ".damage", 6.0);
        double kb = sec.getDouble(path + ".knockback", 0.35);
        Location loc = player.getLocation().add(0, 1, 0);
        Particle particle = parseParticle(sec.getString(path + ".particle"), Particle.CRIT);
        Sound sound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_GENERIC_EXPLODE);

        player.getWorld().spawnParticle(particle, loc, 60, range * 0.35, 0.5, range * 0.35, 0.1);
        player.playSound(loc, sound, (float) sec.getDouble(path + ".sound-volume", 1.0), (float) sec.getDouble(path + ".sound-pitch", 1.0));

        for (Entity entity : player.getNearbyEntities(range, range, range)) {
            if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId())) {
                applyAbilityDamage(living, player, damage, kb, false);
                if (type.equals("PULL")) {
                    Vector pull = player.getLocation().toVector().subtract(entity.getLocation().toVector()).normalize().multiply(0.8);
                    entity.setVelocity(pull);
                } else if (type.equals("SLAM")) {
                    entity.setVelocity(new Vector(0, 0.5, 0));
                }
            }
        }
        if (allowDash && sec.getBoolean("dash.enabled", false)) {
            runDamageDash(player, sec.getConfigurationSection("dash"));
        }
    }
}
