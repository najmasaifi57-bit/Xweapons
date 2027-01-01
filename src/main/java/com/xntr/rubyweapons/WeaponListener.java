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

    public static void makeUnbreakable(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return;
        ItemMeta meta = item.getItemMeta();
        meta.setUnbreakable(true);
        item.setItemMeta(meta);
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

    private Sound parseSound(String name, Sound fallback) {
        if (name == null) return fallback;
        try {
            return Sound.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private void failNoTargets(Player player) {
        player.sendMessage("§cNo players found");
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.6f);
    }

    private void startBossBarCooldown(Player player, String weaponId, ConfigurationSection sec, String path, String cdSlot, BarColor bar) {
        int cd = sec.getInt(path + ".cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));
        String weaponName = sec.getString("name", weaponId).replace('&', '§');
        String abilityName = sec.getString(path + ".display-name", path).replace('&', '§');
        cooldownManager.startCooldown(player, cdSlot, cd, weaponName + " §7- §f" + abilityName, bar);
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

    private void spawnHeavySlashPattern(World world, Location center, Vector forward, Particle.DustOptions dust, Particle extra) {
        Vector right = forward.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 0.001) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = new Vector(0, 1, 0);

        int steps = 16;
        double halfLen = 1.65;

        for (int i = -steps; i <= steps; i++) {
            double t = (double) i / steps;
            // '/' slash
            Location p1 = center.clone().add(right.clone().multiply(t * halfLen).add(up.clone().multiply(t * halfLen)));
            world.spawnParticle(Particle.DUST, p1, 6, 0.06, 0.06, 0.06, 0.0, dust);
            // '\' slash (X)
            Location p2 = center.clone().add(right.clone().multiply(t * halfLen).add(up.clone().multiply(-t * halfLen)));
            world.spawnParticle(Particle.DUST, p2, 6, 0.06, 0.06, 0.06, 0.0, dust);
            // Side horizontal slash line
            Location p3 = center.clone().add(right.clone().multiply(t * (halfLen * 1.15)));
            world.spawnParticle(Particle.DUST, p3, 4, 0.05, 0.05, 0.05, 0.0, dust);

            if (extra != null && i % 2 == 0) {
                world.spawnParticle(extra, p1, 3, 0.06, 0.06, 0.06, 0.02);
                world.spawnParticle(extra, p2, 3, 0.06, 0.06, 0.06, 0.02);
            }
        }
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        makeUnbreakable(event.getMainHandItem());
        makeUnbreakable(event.getOffHandItem());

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

        if (cooldownManager.isOnCooldown(player, cdSlot)) {
            String cdMsg = plugin.getConfig()
                    .getString("settings.messages.cooldown", "&cCooldown: &f%time%s")
                    .replace('&', '§')
                    .replace("%time%", String.valueOf(cooldownManager.getRemainingSeconds(player, cdSlot)));
            player.sendMessage(cdMsg);
            return;
        }

        String type = sec.getString(path + ".type", "SHOCKWAVE").toUpperCase();
        boolean started = switch (type) {
            case "RUBY_SHOCKWAVE" -> runRubyShockwave(player, sec, path);
            case "AXE_DROP" -> runAxeDrop(player, sec, path);
            case "PULL_AND_LAUNCH" -> runPullAndLaunch(player, sec, path);
            case "FROST_DOMAIN" -> runFrostDomain(player, sec, path);
            case "FROST_DASH" -> runFrostDashParticlesOnly(player, sec, path);
            case "VOID_PULSE" -> runVoidPulse(player, sec, path);
            case "VOID_RIFT_SAVE" -> runVoidRiftSaveTargetOnly(player, sec, path);
            default -> runGenericAbility(player, sec, path, type, !shift);
        };

        if (started) {
            startBossBarCooldown(player, weaponId, sec, path, cdSlot, bar);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onWeaponHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        makeUnbreakable(attacker.getInventory().getItemInMainHand());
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
                Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(240, 15, 35), 2.1f);
                spawnHeavySlashPattern(world, hitLoc, forward, crimson, Particle.FLAME);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.2f, 1.05f);
                world.playSound(hitLoc, Sound.ENTITY_BLAZE_HURT, 0.7f, 1.3f);
            }
            case "frost_scythe" -> {
                Particle.DustOptions ice = new Particle.DustOptions(Color.fromRGB(110, 235, 255), 2.0f);
                spawnHeavySlashPattern(world, hitLoc, forward, ice, Particle.SNOWFLAKE);
                world.playSound(hitLoc, Sound.BLOCK_GLASS_BREAK, 0.85f, 1.4f);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.85f, 1.2f);
            }
            case "storm_axe" -> {
                Particle.DustOptions volt = new Particle.DustOptions(Color.fromRGB(255, 225, 45), 2.0f);
                spawnHeavySlashPattern(world, hitLoc, forward, volt, Particle.ELECTRIC_SPARK);
                world.playSound(hitLoc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.8f, 1.35f);
                world.playSound(hitLoc, Sound.ITEM_AXE_SCRAPE, 1.1f, 0.85f);

                ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
                double boltChance = passive != null ? passive.getDouble("lightning-chance-percent", 22.0) : 22.0;
                if (Math.random() * 100.0 <= boltChance) {
                    world.strikeLightningEffect(target.getLocation());
                    world.playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.1f, 1.05f);
                    double extraDmg = passive != null ? passive.getDouble("lightning-damage", 2.0) : 2.0;
                    if (extraDmg > 0) {
                        applyAbilityDamage(target, attacker, extraDmg, 0.0, false);
                    }
                }
            }
            case "void_dagger" -> {
                Particle.DustOptions voidBlack = new Particle.DustOptions(Color.fromRGB(20, 6, 34), 2.2f);
                spawnHeavySlashPattern(world, hitLoc, forward, voidBlack, Particle.PORTAL);
                world.playSound(hitLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.5f);
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.95f, 0.7f);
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
            target.setFreezeTicks(Math.max(target.getFreezeTicks(), passive.getInt("freeze-ticks", 140)));
        } else if (weaponId.equals("void_dagger")) {
            Vector targetLook = target.getLocation().getDirection().setY(0).normalize();
            Vector attackerToTarget = target.getLocation().toVector().subtract(attacker.getLocation().toVector()).setY(0);
            if (attackerToTarget.lengthSquared() > 0.001 && targetLook.dot(attackerToTarget.normalize()) > 0.25) {
                Vector towardAttacker = attacker.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
                if (towardAttacker.lengthSquared() > 0.001) {
                    Location pullDest = target.getLocation().add(towardAttacker.normalize().multiply(passive.getDouble("backstab-pull-blocks", 1.0)));
                    target.teleport(pullDest);
                    world.spawnParticle(Particle.PORTAL, pullDest.clone().add(0, 1, 0), 45, 0.4, 0.5, 0.4, 0.2);
                    world.playSound(pullDest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.95f, 1.75f);
                }
            }
        } else if (weaponId.equals("ruby_blade")) {
            target.setFireTicks(Math.max(target.getFireTicks(), 40));
            world.spawnParticle(Particle.FLAME, hitLoc, 35, 0.4, 0.4, 0.4, 0.08);
        }
    }

    private boolean runRubyShockwave(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 5.5);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty()) {
            failNoTargets(player);
            return false;
        }

        double damage = sec.getDouble(path + ".damage", 6.0);
        double knockback = sec.getDouble(path + ".knockback", 0.45);
        int count = sec.getInt(path + ".particle-count", 180);

        Location center = player.getLocation().add(0, 1.0, 0);
        World world = player.getWorld();

        Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(230, 15, 35), 2.0f);
        world.spawnParticle(Particle.DUST, center, count, range * 0.45, 0.7, range * 0.45, 0.06, crimson);
        world.spawnParticle(Particle.FLAME, center, 90, range * 0.35, 0.4, range * 0.35, 0.16);
        world.playSound(center, parseSound(sec.getString(path + ".sound"), Sound.ENTITY_GENERIC_EXPLODE), 1.2f, 0.75f);

        for (LivingEntity living : targets) {
            applyAbilityDamage(living, player, damage, knockback, false);
        }

        if (sec.getBoolean("dash.enabled", false)) {
            runDenseDashTrail(player, sec.getConfigurationSection("dash"), crimson, Particle.FLAME);
        }
        return true;
    }

    private boolean runFrostDashParticlesOnly(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 6.0);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty()) {
            failNoTargets(player);
            return false;
        }

        Particle.DustOptions frost = new Particle.DustOptions(Color.fromRGB(120, 235, 255), 2.0f);
        runDenseDashTrail(player, sec.getConfigurationSection(path), frost, Particle.SNOWFLAKE);
        return true;
    }

    private void runDenseDashTrail(Player player, ConfigurationSection dashSec, Particle.DustOptions dust, Particle extra) {
        if (dashSec == null) return;
        double speed = dashSec.getDouble("speed", 1.55);
        double yBoost = dashSec.getDouble("y-boost", 0.35);
        double radius = dashSec.getDouble("hit-radius", dashSec.getDouble("range", 2.6));
        double damage = dashSec.getDouble("damage-on-hit", dashSec.getDouble("damage", 5.5));
        double kb = dashSec.getDouble("knockback", 0.45);
        int maxTicks = dashSec.getInt("max-ticks", dashSec.getInt("duration-ticks", 22));

        Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
        dir.setY(Math.max(dir.getY(), yBoost));
        player.setVelocity(dir);
        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.2f, 1.2f);

        Set<UUID> hitOnce = new HashSet<>();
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
                Location feet = player.getLocation().clone().add(0, 0.15, 0);
                if (!player.isOnGround()) wasAirborne = true;

                Vector back = player.getLocation().getDirection().clone().setY(0).normalize().multiply(-0.65);
                for (int i = 0; i < 6; i++) {
                    Location pt = feet.clone().add(back.clone().multiply(i * 0.55));
                    world.spawnParticle(Particle.DUST, pt, 14, 0.25, 0.18, 0.25, 0.02, dust);
                    world.spawnParticle(extra, pt, 10, 0.25, 0.2, 0.25, 0.04);
                }
                world.spawnParticle(Particle.CLOUD, feet, 14, 0.35, 0.15, 0.35, 0.04);

                for (Entity e : world.getNearbyEntities(feet, radius, radius, radius)) {
                    if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())
                            && hitOnce.add(living.getUniqueId())) {
                        applyAbilityDamage(living, player, damage, kb, false);
                    }
                }

                if ((wasAirborne && player.isOnGround() && tick > 3) || tick >= maxTicks) {
                    world.playSound(feet, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.85f);
                    world.spawnParticle(Particle.DUST, feet, 140, radius * 0.65, 0.35, radius * 0.65, 0.06, dust);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private boolean runAxeDrop(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 12.0);
        LivingEntity target = findClosestTarget(player, range);
        if (target == null) {
            failNoTargets(player);
            return false;
        }

        double damage = sec.getDouble(path + ".damage", 6.5);
        double knockback = sec.getDouble(path + ".knockback", 0.6);
        double dropHeight = sec.getDouble(path + ".drop-height", 9.0);
        int dropTicks = Math.max(8, sec.getInt(path + ".drop-ticks", 18));
        World world = target.getWorld();

        ItemStack axeItem = new ItemStack(Material.NETHERITE_AXE);
        makeUnbreakable(axeItem);

        Location startLoc = target.getLocation().clone().add(0, dropHeight, 0);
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

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (!display.isValid() || tick >= dropTicks) {
                    Location hitLoc = target.isValid() ? target.getLocation() : startLoc;
                    world.strikeLightningEffect(hitLoc);
                    world.spawnParticle(Particle.ELECTRIC_SPARK, hitLoc.clone().add(0, 0.8, 0), 100, 1.1, 0.7, 1.1, 0.18);
                    world.playSound(hitLoc, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.2f, 1.0f);
                    if (target.isValid()) {
                        applyAbilityDamage(target, player, damage, knockback, false);
                    }
                    display.remove();
                    cancel();
                    return;
                }
                tick++;
                double t = (double) tick / dropTicks;
                Location cur = (target.isValid() ? target.getLocation() : startLoc).clone().add(0, dropHeight * (1.0 - t * t), 0);
                display.teleport(cur);
                world.spawnParticle(Particle.ELECTRIC_SPARK, cur, 10, 0.25, 0.3, 0.25, 0.05);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runPullAndLaunch(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 8.0);
        List<LivingEntity> victims = getTargets(player, range);
        if (victims.isEmpty()) {
            failNoTargets(player);
            return false;
        }

        double damage = sec.getDouble(path + ".damage", 7.0);
        double kb = sec.getDouble(path + ".knockback", 0.35);
        int pullTicks = Math.max(6, sec.getInt(path + ".pull-ticks", 25));
        double pullSpeed = sec.getDouble(path + ".pull-speed", 0.28);
        double launchPower = sec.getDouble(path + ".launch-power", 2.2);
        double launchY = sec.getDouble(path + ".launch-y", 0.85);

        player.playSound(player.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 1.2f, 1.2f);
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
                    world.spawnParticle(Particle.ELECTRIC_SPARK, pLoc.clone().add(0, 1.2, 0), 120, range * 0.35, 0.7, range * 0.35, 0.2);
                    world.playSound(pLoc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.2f, 1.0f);
                    for (LivingEntity victim : victims) {
                        if (!victim.isValid()) continue;
                        Vector away = victim.getLocation().toVector().subtract(pLoc.toVector()).normalize().multiply(launchPower).setY(launchY);
                        victim.setVelocity(away);
                        applyAbilityDamage(victim, player, damage, kb, false);
                    }
                    cancel();
                    return;
                }
                Location pCenter = player.getLocation().add(0, 2.0, 0);
                for (LivingEntity victim : victims) {
                    if (!victim.isValid()) continue;
                    Vector pull = pCenter.toVector().subtract(victim.getLocation().toVector()).normalize().multiply(pullSpeed);
                    pull.setY(Math.max(pull.getY(), 0.25));
                    victim.setVelocity(pull);
                    victim.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, victim.getLocation().add(0, 0.9, 0), 12, 0.35, 0.35, 0.35, 0.05);
                }
                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runFrostDomain(Player player, ConfigurationSection sec, String path) {
        double radius = sec.getDouble(path + ".range", 6.0);
        if (getTargets(player, radius).isEmpty()) {
            failNoTargets(player);
            return false;
        }

        double dps = sec.getDouble(path + ".damage-per-second", 4.0);
        int durationSec = sec.getInt(path + ".duration-seconds", 6);
        World world = player.getWorld();
        Location origin = player.getLocation();

        world.playSound(origin, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.75f);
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
                    if ((Math.abs(dx) + Math.abs(dz)) % 3 == 0) {
                        Block above = ground.getRelative(0, 1, 0);
                        if (above.getType().isAir() && !activeTempBlocks.containsKey(above.getLocation())) {
                            saved.put(above.getLocation(), above.getBlockData().clone());
                            activeTempBlocks.put(above.getLocation(), above.getBlockData().clone());
                            above.setType(Material.SNOW, false);
                        }
                    }
                }
            }
        }

        new BukkitRunnable() {
            int elapsed = 0;
            final int total = durationSec * 20;

            @Override
            public void run() {
                if (elapsed >= total) {
                    for (Map.Entry<Location, BlockData> e : saved.entrySet()) {
                        e.getKey().getBlock().setBlockData(e.getValue(), false);
                        activeTempBlocks.remove(e.getKey());
                    }
                    world.playSound(origin, Sound.BLOCK_SNOW_BREAK, 1.0f, 0.85f);
                    cancel();
                    return;
                }
                if (elapsed % 20 == 0) {
                    for (Entity e : world.getNearbyEntities(origin, radius + 1.0, 3.0, radius + 1.0)) {
                        if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                            living.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 4, true, false));
                            living.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 4, true, false));
                            living.setFreezeTicks(Math.max(living.getFreezeTicks(), living.getMaxFreezeTicks()));
                            applyAbilityDamage(living, player, dps, 0.0, false);
                        }
                    }
                }
                elapsed += 5;
            }
        }.runTaskTimer(plugin, 0L, 5L);
        return true;
    }

    private boolean runVoidPulse(Player player, ConfigurationSection sec, String path) {
        double radius = sec.getDouble(path + ".range", 7.0);
        List<LivingEntity> targets = getTargets(player, radius);
        if (targets.isEmpty()) {
            failNoTargets(player);
            return false;
        }

        double damage = sec.getDouble(path + ".damage", 6.0);
        double kb = sec.getDouble(path + ".knockback", 0.3);
        Location center = player.getLocation().add(0, 1.0, 0);
        World world = player.getWorld();

        world.spawnParticle(Particle.PORTAL, center, 160, radius * 0.45, 0.8, radius * 0.45, 0.25);
        world.playSound(center, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);

        for (LivingEntity living : targets) {
            applyAbilityDamage(living, player, damage, kb, false);
        }
        return true;
    }

    // Aimed target ONLY -> TP to (0, -150, 0), auto-return at save-health (default 4.0 HP = 2 hearts)
    private boolean runVoidRiftSaveTargetOnly(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 12.0);
        double saveHp = sec.getDouble(path + ".save-health", 4.0);
        int durationTicks = sec.getInt(path + ".void-duration-ticks", 80);

        RayTraceResult ray = player.getWorld().rayTraceEntities(
                player.getEyeLocation(),
                player.getEyeLocation().getDirection(),
                range,
                0.8,
                entity -> entity instanceof LivingEntity && !entity.getUniqueId().equals(player.getUniqueId())
        );
        if (ray == null || !(ray.getHitEntity() instanceof LivingEntity target)) {
            failNoTargets(player);
            return false;
        }

        World world = target.getWorld();
        Location prevTargetLoc = target.getLocation().clone();
        Location voidLoc = new Location(world, 0.0, -150.0, 0.0);

        voidProtectedTargets.add(target.getUniqueId());
        target.teleport(voidLoc);
        world.playSound(prevTargetLoc, Sound.ENTITY_ENDERMAN_SCREAM, 1.2f, 0.65f);
        world.spawnParticle(Particle.PORTAL, prevTargetLoc.clone().add(0, 1, 0), 120, 1.0, 1.0, 1.0, 0.25);

        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                boolean finished = tick >= durationTicks || !target.isValid() || target.isDead();
                if (finished || target.getHealth() <= saveHp) {
                    if (target.isValid() && !target.isDead()) {
                        if (target.getHealth() <= saveHp) {
                            target.setHealth(Math.min(target.getMaxHealth(), saveHp));
                        }
                        target.teleport(prevTargetLoc);
                        target.setFallDistance(0f);
                        world.playSound(prevTargetLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.35f);
                    }
                    voidProtectedTargets.remove(target.getUniqueId());
                    cancel();
                    return;
                }
                tick += 4;
            }
        }.runTaskTimer(plugin, 0L, 4L);
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProtectedVoidDamage(EntityDamageEvent event) {
        if (!voidProtectedTargets.contains(event.getEntity().getUniqueId())) return;
        if (!(event.getEntity() instanceof LivingEntity living)) return;

        double saveHp = plugin.getConfig().getDouble("weapons.void_dagger.second-ability.save-health", 4.0);
        if (living.getHealth() - event.getFinalDamage() <= saveHp) {
            event.setCancelled(true);
            living.setHealth(Math.min(living.getMaxHealth(), saveHp));
            living.setFireTicks(0);
            living.setFallDistance(0f);
        }
    }

    private boolean runGenericAbility(Player player, ConfigurationSection sec, String path, String type, boolean allowDash) {
        double range = sec.getDouble(path + ".range", 5.0);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty()) {
            failNoTargets(player);
            return false;
        }
        double damage = sec.getDouble(path + ".damage", 6.0);
        double kb = sec.getDouble(path + ".knockback", 0.35);
        for (LivingEntity living : targets) {
            applyAbilityDamage(living, player, damage, kb, false);
        }
        return true;
    }

    private List<LivingEntity> getTargets(Player player, double range) {
        List<LivingEntity> list = new ArrayList<>();
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                list.add(living);
            }
        }
        return list;
    }

    private LivingEntity findClosestTarget(Player player, double range) {
        LivingEntity best = null;
        double bestDist = range * range;
        for (Entity e : player.getNearbyEntities(range, range, range)) {
            if (e instanceof LivingEntity living && !e.getUniqueId().equals(player.getUniqueId())) {
                double d = e.getLocation().distanceSquared(player.getLocation());
                if (d < bestDist) {
                    bestDist = d;
                    best = living;
                }
            }
        }
        return best;
    }
}
