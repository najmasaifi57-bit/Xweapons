package com.xntr.rubyweapons;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.boss.BarColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class WeaponListener implements Listener {

    private static class EmpowerState {
        int remainingHits;
        double multiplier;
        EmpowerState(int remainingHits, double multiplier) {
            this.remainingHits = remainingHits;
            this.multiplier = multiplier;
        }
    }

    private static class XnCounterState {
        boolean collecting;
        int hitsCollected;
        double damageCollected;
        int releaseHitsRemaining;
        double damagePerReleaseHit;
        long releaseExpiresAtMs;
        ArmorStand indicator;
        BukkitTask indicatorTask;
    }

    private final RubyWeaponsPlugin plugin;
    private final CooldownManager cooldownManager;
    private final TrustManager trustManager;

    private final Map<UUID, Location> voidReturnLocs = new HashMap<>();
    private final Map<UUID, List<ItemStack>> voidSavedDrops = new HashMap<>();
    private final Set<UUID> voidReturnNoFall = new HashSet<>();
    private final Map<Location, BlockData> activeTempBlocks = new HashMap<>();

    // Ancient Gada state
    private final Map<UUID, Integer> gadaHitCounter = new HashMap<>();
    private final Map<UUID, Long> gadaFrozenUntilMs = new HashMap<>();
    private final Set<UUID> gadaSlamming = new HashSet<>();
    private final Set<UUID> gadaAerialNoFall = new HashSet<>();
    private final Set<UUID> gadaAerialBonus = new HashSet<>();
    private BukkitTask gadaWarningTask;

    // Soul Claws state
    private final Map<UUID, EmpowerState> soulEmpowerMap = new HashMap<>();
    private final Map<UUID, Long> soulLastRegenMs = new HashMap<>();

    // Dragon Blade state
    private final Set<UUID> dragonFlying = new HashSet<>();

    // XN Blade state
    private final Map<UUID, XnCounterState> xnCounterMap = new HashMap<>();

    // Driller state (3x3 instant break + economy)
    private final Set<UUID> drillerMining = new HashSet<>();
    private Object vaultEconomy;
    private boolean vaultChecked = false;
    private BukkitTask passiveTask;

    private static final Set<Material> ILLEGAL_BLOCKS = EnumSet.of(
            Material.BEDROCK, Material.BARRIER, Material.END_PORTAL, Material.END_PORTAL_FRAME,
            Material.NETHER_PORTAL, Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK,
            Material.REPEATING_COMMAND_BLOCK, Material.STRUCTURE_BLOCK, Material.STRUCTURE_VOID,
            Material.JIGSAW, Material.LIGHT, Material.REINFORCED_DEEPSLATE
    );

    private enum SlashShape {
        CROSS_X, CRESCENT_ARC, OVERHEAD_CLEAVE, DOUBLE_VOID_X
    }

    public WeaponListener(RubyWeaponsPlugin plugin, CooldownManager cooldownManager) {
        this(plugin, cooldownManager, new TrustManager());
    }

    public WeaponListener(RubyWeaponsPlugin plugin, CooldownManager cooldownManager, TrustManager trustManager) {
        this.plugin = plugin;
        this.cooldownManager = cooldownManager;
        this.trustManager = trustManager != null ? trustManager : new TrustManager();
        startPassiveTask();
    }

    public TrustManager getTrustManager() {
        return trustManager;
    }

    private boolean isTrusted(Player attacker, Entity target) {
        if (attacker == null || !(target instanceof Player victim)) return false;
        if (attacker.getUniqueId().equals(victim.getUniqueId())) return false;
        return trustManager.isTrusted(attacker.getUniqueId(), victim.getUniqueId());
    }

    private void startPassiveTask() {
        if (passiveTask != null) passiveTask.cancel();
        passiveTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            FileConfiguration cfg = plugin.getConfig();

            for (Player p : Bukkit.getOnlinePlayers()) {
                String id = resolveAttackerWeaponId(p);
                if (id == null || "driller".equals(id)) continue;

                switch (id) {
                    case "soul_claws" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.soul_claws.passive");
                        if (pSec != null && pSec.getBoolean("enabled", true)) {
                            long intervalMs = Math.max(1L, pSec.getLong("interval-seconds", 20L)) * 1000L;
                            long last = soulLastRegenMs.getOrDefault(p.getUniqueId(), 0L);
                            if (now - last >= intervalMs) {
                                soulLastRegenMs.put(p.getUniqueId(), now);
                                int durTicks = Math.max(20, pSec.getInt("duration-seconds", 5) * 20);
                                int amp = Math.max(0, pSec.getInt("amplifier", 1));
                                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, durTicks, amp, true, false, true));
                            }
                        }
                    }
                    case "dragon_blade" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.dragon_blade.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            int amp = Math.max(0, pSec != null ? pSec.getInt("speed-amplifier", 1) : 1);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, amp, true, false, true));
                        }
                    }
                    case "xn_blade" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.xn_blade.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            if (pSec == null || pSec.getBoolean("fire-resistance", true)) {
                                p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 60, 0, true, false, true));
                            }
                            int speedAmp = Math.max(0, pSec != null ? pSec.getInt("speed-amplifier", 1) : 1);
                            int strAmp = Math.max(0, pSec != null ? pSec.getInt("strength-amplifier", 1) : 1);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, speedAmp, true, false, true));
                            p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 60, strAmp, true, false, true));
                        }
                    }
                    case "ruby_blade" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.ruby_blade.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            if (pSec == null || pSec.getBoolean("fire-resistance", true)) {
                                p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 60, 0, true, false, true));
                            }
                        }
                    }
                    case "frost_scythe" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.frost_scythe.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            int speedAmp = Math.max(0, pSec != null ? pSec.getInt("speed-amplifier", 1) : 1);
                            int absAmp = Math.max(0, pSec != null ? pSec.getInt("absorption-amplifier", 0) : 0);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, speedAmp, true, false, true));
                            p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 60, absAmp, true, false, true));
                        }
                    }
                    case "void_dagger" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("weapons.void_dagger.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            int strAmp = Math.max(0, pSec != null ? pSec.getInt("strength-amplifier", 1) : 1);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 60, strAmp, true, false, true));
                        }
                    }
                    case "ancient_gada" -> {
                        ConfigurationSection pSec = cfg.getConfigurationSection("ancient-gada.passive");
                        if (pSec == null || pSec.getBoolean("enabled", true)) {
                            int regenAmp = Math.max(0, pSec != null ? pSec.getInt("regen-amplifier", 0) : 0);
                            int speedAmp = Math.max(0, pSec != null ? pSec.getInt("speed-amplifier", 1) : 1);
                            p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 60, regenAmp, true, false, true));
                            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, speedAmp, true, false, true));
                        }
                    }
                    default -> { }
                }
            }
        }, 20L, 20L);
    }

    public void startAncientGadaWarningTask() {
        stopAncientGadaTask();
        startPassiveTask();
    }

    public void stopAncientGadaTask() {
        if (gadaWarningTask != null) {
            gadaWarningTask.cancel();
            gadaWarningTask = null;
        }
        if (passiveTask != null) {
            passiveTask.cancel();
            passiveTask = null;
        }
        cleanupAllIndicators();
    }

    public void cleanupAllIndicators() {
        for (XnCounterState st : xnCounterMap.values()) {
            cleanupXnCounter(st);
        }
        xnCounterMap.clear();
    }

    private boolean isInBlockedRegion(Player player, Location loc) {
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("settings.blocked-regions.enabled", true)) return false;

        List<String> blocked = cfg.getStringList("settings.blocked-regions.regions");
        if (blocked.isEmpty()) return false;

        Set<String> blockedSet = new HashSet<>();
        for (String r : blocked) {
            if (r != null && !r.isBlank()) {
                blockedSet.add(r.trim().toLowerCase());
            }
        }
        if (blockedSet.isEmpty() || loc == null || loc.getWorld() == null) return false;

        try {
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object wg = wgClass.getMethod("getInstance").invoke(null);
            Object container = wgClass.getMethod("getPlatform").invoke(wg);
            Object regionContainer = container.getClass().getMethod("getRegionContainer").invoke(container);
            Object query = regionContainer.getClass().getMethod("createQuery").invoke(regionContainer);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object weLoc = adapterClass.getMethod("adapt", Location.class).invoke(null, loc);

            Object applicableSet = query.getClass().getMethod("getApplicableRegions", weLoc.getClass()).invoke(query, weLoc);
            Iterable<?> regions = (Iterable<?>) applicableSet.getClass().getMethod("getRegions").invoke(applicableSet);

            for (Object region : regions) {
                String id = (String) region.getClass().getMethod("getId").invoke(region);
                if (id != null && blockedSet.contains(id.toLowerCase())) {
                    if (player != null) {
                        String msg = cfg.getString(
                                "settings.blocked-regions.message",
                                "&cYou cannot use weapon abilities inside %region%!"
                        ).replace('&', '§').replace("%region%", id);
                        player.sendMessage(msg);
                    }
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    public ItemStack createAncientGada() {
        FileConfiguration cfg = plugin.getConfig();
        Material mat = Material.matchMaterial(cfg.getString("ancient-gada.material", "MACE"));
        if (mat == null) mat = Material.MACE;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(LegacyComponentSerializer.legacyAmpersand().deserialize(cfg.getString("ancient-gada.name", "&6&lAncient Gada")));
            List<String> lore = cfg.getStringList("ancient-gada.lore");
            if (!lore.isEmpty()) meta.lore(lore.stream().map(LegacyComponentSerializer.legacyAmpersand()::deserialize).toList());
            int cmd = cfg.getInt("ancient-gada.custom-model-data", 0);
            if (cmd > 0) meta.setCustomModelData(cmd);
            applyItemModel(meta, cfg.getString("ancient-gada.item-model", "minecraft:ancient_gada"));
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "weapon_id"), PersistentDataType.STRING, "ancient_gada");
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "ancient_gada"), PersistentDataType.BYTE, (byte) 1);
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    public ItemStack createDriller() {
        FileConfiguration cfg = plugin.getConfig();
        Material mat = Material.matchMaterial(cfg.getString("driller.material", "NETHERITE_PICKAXE"));
        if (mat == null) mat = Material.NETHERITE_PICKAXE;
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(LegacyComponentSerializer.legacyAmpersand().deserialize(cfg.getString("driller.name", "&6&l✦ THE IMMORTAL DRILLER ✦")));
            List<String> lore = cfg.getStringList("driller.lore");
            if (!lore.isEmpty()) meta.lore(lore.stream().map(LegacyComponentSerializer.legacyAmpersand()::deserialize).toList());
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "weapon_id"), PersistentDataType.STRING, "driller");
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "driller_pickaxe"), PersistentDataType.BYTE, (byte) 1);
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    public void addWeaponsToGui(Inventory gui) {
        if (gui == null) return;
        FileConfiguration cfg = plugin.getConfig();
        int gadaSlot = cfg.getInt("gui.slots.ancient_gada", -1);
        int drillerSlot = cfg.getInt("gui.slots.driller", -1);
        if (gadaSlot >= 0 && gadaSlot < gui.getSize()) gui.setItem(gadaSlot, createAncientGada());
        else gui.addItem(createAncientGada());
        if (drillerSlot >= 0 && drillerSlot < gui.getSize()) gui.setItem(drillerSlot, createDriller());
        else gui.addItem(createDriller());
    }

    private void applyItemModel(ItemMeta meta, String itemModel) {
        if (meta == null || itemModel == null || itemModel.isBlank()) return;
        NamespacedKey modelKey = NamespacedKey.fromString(itemModel.contains(":") ? itemModel : "minecraft:" + itemModel);
        if (modelKey == null) return;
        try { meta.setItemModel(modelKey); } catch (NoSuchMethodError ignored) {}
    }

    public boolean isAncientGada(ItemStack item) {
        if ("ancient_gada".equals(getWeaponId(item))) return true;
        if (item == null || !item.hasItemMeta()) return false;
        Byte val = item.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(plugin, "ancient_gada"), PersistentDataType.BYTE);
        return val != null && val == 1;
    }

    public boolean isDriller(ItemStack item) {
        if ("driller".equals(getWeaponId(item))) return true;
        if (item == null || !item.hasItemMeta()) return false;
        Byte val = item.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(plugin, "driller_pickaxe"), PersistentDataType.BYTE);
        return val != null && val == 1;
    }

    public void restoreAllTempBlocks() {
        for (Map.Entry<Location, BlockData> entry : activeTempBlocks.entrySet()) {
            entry.getKey().getBlock().setBlockData(entry.getValue(), false);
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
        return item.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(plugin, "weapon_id"), PersistentDataType.STRING);
    }

    private String resolveAttackerWeaponId(Player attacker) {
        ItemStack main = attacker.getInventory().getItemInMainHand();
        if (isAncientGada(main)) return "ancient_gada";
        if (isDriller(main)) return "driller";
        String id = getWeaponId(main);
        if (id == null) {
            ItemStack off = attacker.getInventory().getItemInOffHand();
            if (isAncientGada(off)) return "ancient_gada";
            if (isDriller(off)) return "driller";
            id = getWeaponId(off);
        }
        return id;
    }

    private Sound parseSound(String name, Sound fallback) {
        if (name == null) return fallback;
        try { return Sound.valueOf(name.toUpperCase()); } catch (IllegalArgumentException ex) { return fallback; }
    }

    private void failNoTargets(Player player) {
        player.sendMessage("§cNo players found");
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1.0f, 0.6f);
    }

    private int readCooldown(ConfigurationSection sec, String path) {
        if (sec.contains(path + ".cooldown-seconds")) return sec.getInt(path + ".cooldown-seconds");
        return sec.getInt(path + ".cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));
    }

    private void startBossBarCooldown(Player player, String weaponId, ConfigurationSection sec, String path, String cdSlot, BarColor bar) {
        int cd = readCooldown(sec, path);
        String weaponName = sec.getString("name", weaponId).replace('&', '§');
        String abilityName = sec.getString(path + ".display-name", path).replace('&', '§');
        cooldownManager.startCooldown(player, cdSlot, cd, weaponName + " §7- §f" + abilityName, bar);
    }

    private void playVanillaHurtFeedback(LivingEntity target, Player attacker, Sound customSound) {
        target.playHurtAnimation(0f);
        Sound s = customSound != null ? customSound : Sound.ENTITY_PLAYER_HURT;
        target.getWorld().playSound(target.getLocation(), s, 1.1f, 1.0f);
        if (attacker != null && attacker.isOnline()) {
            attacker.playSound(attacker.getLocation(), s, 1.0f, 1.05f);
        }
    }

    private void applyAbilityDamage(LivingEntity target, Player attacker, double damage, double knockback, boolean zeroMomentum) {
        if (target == null || !target.isValid() || target.isDead()) return;
        if (isTrusted(attacker, target)) return;
        double clamped = Math.max(0.0, damage);
        if (clamped > 0.0) {
            target.damage(clamped, attacker);
        }
        playVanillaHurtFeedback(target, attacker, Sound.ENTITY_PLAYER_HURT);
        if (zeroMomentum) target.setVelocity(new Vector(0, 0, 0));
        if (knockback > 0.0 && target.isValid() && !target.isDead()) {
            Vector dir = target.getLocation().toVector().subtract(attacker.getLocation().toVector());
            if (dir.lengthSquared() < 0.001) dir = attacker.getLocation().getDirection();
            Vector kb = dir.normalize().multiply(knockback);
            kb.setY(Math.max(0.22, knockback * 0.35));
            target.setVelocity(target.getVelocity().add(kb));
        }
    }

    private LivingEntity raycastTarget(Player player, double maxDistance) {
        RayTraceResult res = player.getWorld().rayTraceEntities(
                player.getEyeLocation(),
                player.getEyeLocation().getDirection(),
                maxDistance,
                0.65,
                e -> e instanceof LivingEntity && !e.getUniqueId().equals(player.getUniqueId()) && !isTrusted(player, e)
        );
        return res != null && res.getHitEntity() instanceof LivingEntity le ? le : null;
    }

    private Location findGroundSurface(World world, Location around) {
        int x = around.getBlockX();
        int z = around.getBlockZ();
        int startY = Math.min(world.getMaxHeight() - 1, around.getBlockY() + 1);
        int minY = world.getMinHeight() + 1;
        for (int y = startY; y >= minY; y--) {
            Block b = world.getBlockAt(x, y, z);
            if (!b.isPassable() && !b.isLiquid()) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
        }
        return around.clone();
    }

    private void spawnWeaponSlash(World world, Location center, Vector toTarget, SlashShape shape, Particle.DustOptions dust, Particle extra) {
        Vector forward = toTarget.clone().setY(0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(0, 0, 1);
        forward.normalize();
        Vector right = forward.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 0.001) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = new Vector(0, 1, 0);
        int steps = 12;
        double halfLen = 1.25;

        switch (shape) {
            case CROSS_X -> {
                for (int i = -steps; i <= steps; i++) {
                    double t = (double) i / steps;
                    Location p1 = center.clone().add(right.clone().multiply(t * halfLen).add(up.clone().multiply(t * halfLen)));
                    Location p2 = center.clone().add(right.clone().multiply(t * halfLen).add(up.clone().multiply(-t * halfLen)));
                    world.spawnParticle(Particle.DUST, p1, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    world.spawnParticle(Particle.DUST, p2, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    if (extra != null && i % 4 == 0) world.spawnParticle(extra, p1, 1, 0.04, 0.04, 0.04, 0.01);
                }
            }
            case CRESCENT_ARC -> {
                for (int i = -steps; i <= steps; i++) {
                    double angle = (i / (double) steps) * (Math.PI * 0.65);
                    double arcDepth = Math.cos(angle) * 0.35;
                    Vector offset = right.clone().multiply(Math.sin(angle) * (halfLen * 1.1))
                            .add(up.clone().multiply(Math.sin(angle) * 0.35))
                            .add(forward.clone().multiply(-arcDepth));
                    Location pt = center.clone().add(offset);
                    world.spawnParticle(Particle.DUST, pt, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    if (extra != null && i % 4 == 0) world.spawnParticle(extra, pt, 2, 0.05, 0.05, 0.05, 0.02);
                }
            }
            case OVERHEAD_CLEAVE -> {
                for (int i = -steps; i <= steps; i++) {
                    double t = (double) i / steps;
                    Location vert = center.clone().add(up.clone().multiply(t * (halfLen * 1.1)));
                    Location slash = center.clone().add(right.clone().multiply(t * 0.3).add(up.clone().multiply(t * halfLen)));
                    world.spawnParticle(Particle.DUST, vert, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    world.spawnParticle(Particle.DUST, slash, 4, 0.04, 0.04, 0.04, 0.0, dust);
                    if (extra != null && i % 4 == 0) world.spawnParticle(extra, vert, 2, 0.05, 0.05, 0.05, 0.04);
                }
            }
            case DOUBLE_VOID_X -> {
                for (int i = -steps; i <= steps; i++) {
                    double t = (double) i / steps;
                    Location p1 = center.clone().add(right.clone().multiply(t * (halfLen * 0.95)).add(up.clone().multiply(t * (halfLen * 0.95))));
                    Location p2 = center.clone().add(right.clone().multiply(t * (halfLen * 0.95)).add(up.clone().multiply(-t * (halfLen * 0.95))));
                    world.spawnParticle(Particle.DUST, p1, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    world.spawnParticle(Particle.DUST, p2, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    if (extra != null && i % 4 == 0) {
                        world.spawnParticle(extra, p1, 2, 0.05, 0.05, 0.05, 0.08);
                        world.spawnParticle(extra, p2, 2, 0.05, 0.05, 0.05, 0.08);
                    }
                }
            }
        }
    }

    @EventHandler
    public void onSwapHand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        makeUnbreakable(event.getMainHandItem());
        makeUnbreakable(event.getOffHandItem());

        if (isDriller(event.getMainHandItem()) || isDriller(event.getOffHandItem())) {
            event.setCancelled(true);
            return;
        }

        if (isAncientGada(event.getMainHandItem()) || isAncientGada(event.getOffHandItem())) {
            event.setCancelled(true);
            if (isInBlockedRegion(player, player.getLocation())) return;
            if (player.isSneaking()) triggerAncientGadaFreeze(player);
            else triggerAncientGadaSkySlam(player);
            return;
        }

        String weaponId = getWeaponId(event.getMainHandItem());
        if (weaponId == null) weaponId = getWeaponId(event.getOffHandItem());
        if (weaponId == null) return;

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null || !sec.getBoolean("enabled", true)) return;

        event.setCancelled(true);

        if (isInBlockedRegion(player, player.getLocation())) return;

        boolean shift = player.isSneaking();
        String path = shift ? "second-ability" : "ability";
        String cdSlot = weaponId + (shift ? "_2" : "_1");
        BarColor bar = shift ? BarColor.PURPLE : BarColor.RED;

        if (shift && !sec.getBoolean("second-ability.enabled", false)) return;

        if (cooldownManager.isOnCooldown(player, cdSlot)) {
            String cdMsg = plugin.getConfig().getString("settings.messages.cooldown", "&cCooldown: &f%time%s")
                    .replace('&', '§').replace("%time%", String.valueOf(cooldownManager.getRemainingSeconds(player, cdSlot)));
            player.sendMessage(cdMsg);
            return;
        }

        String type = sec.getString(path + ".type", "SHOCKWAVE").toUpperCase();
        boolean started = switch (type) {
            case "RUBY_DASH" -> runRubyDash(player, sec, path);
            case "RUBY_SHOCKWAVE" -> runRubyShockwave(player, sec, path);
            case "AXE_DROP" -> runAxeDrop(player, sec, path);
            case "PULL_AND_LAUNCH" -> runPullAndLaunch(player, sec, path);
            case "FROST_DOMAIN" -> runFrostDomain(player, sec, path);
            case "FROST_DASH" -> runFrostDashParticlesOnly(player, sec, path);
            case "VOID_PULSE" -> runVoidPulse(player, sec, path);
            case "VOID_RIFT_SAVE" -> runVoidRiftTargetOnly(player, sec, path);
            case "SOUL_FLURRY" -> runSoulFlurry(player, sec, path);
            case "SOUL_EMPOWER" -> runSoulEmpower(player, sec, path);
            case "DRAGON_FLIGHT" -> runDragonFlight(player, sec, path);
            case "DRAGON_WRAITH" -> runDragonWraith(player, sec, path);
            case "XN_HEARTS" -> runXnHearts(player, sec, path);
            case "XN_COUNTER" -> runXnCounter(player, sec, path);
            default -> runGenericAbility(player, sec, path, type, !shift);
        };

        if (started) startBossBarCooldown(player, weaponId, sec, path, cdSlot, bar);
    }

    // 1. Ruby Blade
    private boolean runRubyDash(Player player, ConfigurationSection sec, String path) {
        double speed = sec.getDouble(path + ".speed", 1.65);
        Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
        dir.setY(Math.max(0.42, dir.getY()));
        player.setVelocity(dir);

        Location start = player.getLocation();
        player.getWorld().playSound(start, parseSound(sec.getString(path + ".launch-sound"), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH), 1.1f, 1.25f);
        Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(220, 15, 30), 1.5f);

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (!player.isOnline() || ticks++ > 28) {
                    Location land = player.getLocation();
                    player.getWorld().spawnParticle(Particle.DUST, land.clone().add(0, 0.15, 0), 10, 0.35, 0.12, 0.35, 0.02, crimson);
                    player.getWorld().playSound(land, Sound.BLOCK_STONE_BREAK, 0.85f, 0.85f);
                    cancel();
                    return;
                }
                Location feet = player.getLocation().clone().add(0, 0.05, 0);
                player.getWorld().spawnParticle(Particle.DUST, feet, 7, 0.25, 0.03, 0.25, 0.01, crimson);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runRubyShockwave(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 5.5);
        List<LivingEntity> targets = getTargets(player, range);
        double damage = sec.getDouble(path + ".damage", 6.0);
        double knockback = sec.getDouble(path + ".knockback", 0.45);
        int count = sec.getInt(path + ".particle-count", 110);
        Location center = player.getLocation().add(0, 1.0, 0);
        World world = player.getWorld();
        Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(220, 15, 30), 1.85f);
        world.spawnParticle(Particle.DUST, center, count, range * 0.4, 0.6, range * 0.4, 0.05, crimson);
        world.spawnParticle(Particle.FLAME, center, 28, range * 0.3, 0.25, range * 0.3, 0.04);
        world.playSound(center, parseSound(sec.getString(path + ".sound"), Sound.ENTITY_GENERIC_EXPLODE), 1.15f, 0.75f);
        for (LivingEntity living : targets) applyAbilityDamage(living, player, damage, knockback, false);
        return true;
    }

    // 2. Frost Scythe
    private boolean runFrostDashParticlesOnly(Player player, ConfigurationSection sec, String path) {
        double speed = sec.getDouble(path + ".speed", 1.6);
        Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
        dir.setY(Math.max(0.38, dir.getY()));
        player.setVelocity(dir);

        Location launch = player.getLocation();
        Particle.DustOptions frost = new Particle.DustOptions(Color.fromRGB(110, 235, 255), 1.65f);
        player.getWorld().spawnParticle(Particle.SNOWFLAKE, launch.clone().add(0, 0.5, 0), 22, 0.5, 0.35, 0.5, 0.06);
        player.getWorld().playSound(launch, parseSound(sec.getString(path + ".sound"), Sound.ENTITY_PLAYER_ATTACK_SWEEP), 1.1f, 1.5f);

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (!player.isOnline() || ticks++ > 25) {
                    Location land = player.getLocation();
                    player.getWorld().spawnParticle(Particle.SNOWFLAKE, land.clone().add(0, 0.2, 0), 10, 0.35, 0.1, 0.35, 0.02);
                    player.getWorld().playSound(land, Sound.BLOCK_GLASS_BREAK, 0.75f, 1.3f);
                    cancel();
                    return;
                }
                Location feet = player.getLocation().clone().add(0, 0.05, 0);
                player.getWorld().spawnParticle(Particle.DUST, feet, 6, 0.25, 0.03, 0.25, 0.01, frost);
                player.getWorld().spawnParticle(Particle.SNOWFLAKE, feet, 3, 0.2, 0.03, 0.2, 0.01);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runFrostDomain(Player player, ConfigurationSection sec, String path) {
        World world = player.getWorld();
        Location rawTarget = player.getLocation().clone().add(player.getLocation().getDirection().normalize().multiply(4));
        Location base = findGroundSurface(world, rawTarget);
        Map<Location, BlockData> saved = new HashMap<>();

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Location floorSpot = findGroundSurface(world, new Location(world, base.getBlockX() + dx + 0.5, base.getBlockY(), base.getBlockZ() + dz + 0.5));
                Block floorBlock = floorSpot.getBlock().getRelative(0, -1, 0);
                if (!ILLEGAL_BLOCKS.contains(floorBlock.getType())) {
                    Location fLoc = floorBlock.getLocation();
                    if (!activeTempBlocks.containsKey(fLoc)) {
                        BlockData oldData = floorBlock.getBlockData();
                        saved.put(fLoc, oldData);
                        activeTempBlocks.put(fLoc, oldData);
                    }
                    floorBlock.setType(Material.ICE, true);
                }

                if ((Math.abs(dx) + Math.abs(dz)) % 3 == 0) {
                    Block above = floorSpot.getBlock();
                    if (above.getType().isAir() && !ILLEGAL_BLOCKS.contains(above.getType())) {
                        Location aLoc = above.getLocation();
                        if (!activeTempBlocks.containsKey(aLoc)) {
                            BlockData oldAbove = above.getBlockData();
                            saved.put(aLoc, oldAbove);
                            activeTempBlocks.put(aLoc, oldAbove);
                        }
                        above.setType(Material.SNOW, true);
                    }
                }
            }
        }

        world.playSound(base, parseSound(sec.getString(path + ".sound"), Sound.BLOCK_GLASS_PLACE), 1.2f, 0.7f);

        new BukkitRunnable() {
            int seconds = 0;
            @Override
            public void run() {
                if (seconds++ >= 4) {
                    for (Map.Entry<Location, BlockData> entry : saved.entrySet()) {
                        entry.getKey().getBlock().setBlockData(entry.getValue(), true);
                        activeTempBlocks.remove(entry.getKey());
                    }
                    cancel();
                    return;
                }
                for (LivingEntity target : getTargetsAt(player, base, 3.8)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 35, 9, false, false, true));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 35, 9, false, false, true));
                    applyAbilityDamage(target, player, 2.0, 0.0, false); // 1 heart/sec
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
        return true;
    }

    // 3. Storm Axe
    private boolean runAxeDrop(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 18.0);
        LivingEntity target = raycastTarget(player, range);
        if (target == null) {
            List<LivingEntity> nearby = getTargets(player, 6.0);
            if (!nearby.isEmpty()) target = nearby.get(0);
        }
        if (target == null) {
            failNoTargets(player);
            return false;
        }

        ItemStack source = player.getInventory().getItemInMainHand();
        if (getWeaponId(source) == null) source = player.getInventory().getItemInOffHand();
        ItemStack axeDisplayItem = source != null ? source.clone() : new ItemStack(Material.NETHERITE_AXE);
        axeDisplayItem.setAmount(1);

        final LivingEntity finalTarget = target;
        World world = finalTarget.getWorld();
        Location startLoc = finalTarget.getLocation().add(0, 7.5, 0);

        ItemDisplay display = world.spawn(startLoc, ItemDisplay.class, d -> {
            d.setItemStack(axeDisplayItem);
            d.setBillboard(Display.Billboard.FIXED);
            d.setInterpolationDuration(1);
            d.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f((float) Math.PI, 0f, 0f, 1f),
                    new Vector3f(1.8f, 1.8f, 1.8f),
                    new AxisAngle4f(0f, 0f, 0f, 1f)
            ));
        });

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (!display.isValid() || ticks++ >= 12) {
                    Location impact = finalTarget.isValid() ? finalTarget.getLocation() : display.getLocation();
                    display.remove();
                    if (finalTarget.isValid() && !finalTarget.isDead() && !isTrusted(player, finalTarget)) {
                        world.strikeLightningEffect(impact);
                        world.spawnParticle(Particle.ELECTRIC_SPARK, impact.clone().add(0, 1.0, 0), 30, 0.5, 0.6, 0.5, 0.14);
                        world.playSound(impact, parseSound(sec.getString(path + ".sound"), Sound.ENTITY_LIGHTNING_BOLT_IMPACT), 1.25f, 1.05f);
                        applyAbilityDamage(finalTarget, player, 10.0, 0.35, false); // 5 hearts
                    }
                    cancel();
                    return;
                }
                double progress = ticks / 12.0;
                Location base = finalTarget.isValid() ? finalTarget.getLocation() : display.getLocation();
                Location next = base.clone().add(0, 7.5 * (1.0 - progress), 0);
                display.teleport(next);
                float spin = (float) (ticks * 0.9);
                display.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(spin, 0f, 1f, 0f),
                        new Vector3f(1.8f, 1.8f, 1.8f),
                        new AxisAngle4f(0f, 0f, 0f, 1f)
                ));
                world.spawnParticle(Particle.ELECTRIC_SPARK, next, 4, 0.25, 0.25, 0.25, 0.04);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runPullAndLaunch(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 7.0);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty()) {
            failNoTargets(player);
            return false;
        }

        Location origin = player.getLocation();
        World world = player.getWorld();
        world.playSound(origin, parseSound(sec.getString(path + ".pull-sound"), Sound.ENTITY_ILLUSIONER_CAST_SPELL), 1.2f, 1.15f);

        // Slow tornado pull & spiraling air particles for 2 seconds
        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (ticks++ >= 40 || !player.isOnline()) {
                    // Strike lightning + push outward after 2s tornado hold
                    for (LivingEntity t : targets) {
                        if (!t.isValid() || t.isDead() || isTrusted(player, t)) continue;
                        Vector away = t.getLocation().toVector().subtract(origin.toVector()).setY(0);
                        if (away.lengthSquared() < 0.01) away = player.getLocation().getDirection().setY(0);
                        if (away.lengthSquared() < 0.01) away = new Vector(0, 0, 1);
                        t.setVelocity(away.normalize().multiply(1.15).setY(0.45));

                        Location loc = t.getLocation();
                        world.strikeLightningEffect(loc);
                        world.spawnParticle(Particle.ELECTRIC_SPARK, loc.clone().add(0, 1.0, 0), 25, 0.45, 0.5, 0.45, 0.12);
                        applyAbilityDamage(t, player, 10.0, 0.0, false);
                    }
                    cancel();
                    return;
                }

                // Tornado spiral in the air
                double baseAngle = ticks * 0.45;
                for (double y = 0.2; y <= 4.2; y += 0.35) {
                    double radius = 0.6 + (y * 0.55);
                    double angle = baseAngle + (y * 1.4);
                    Location pLoc = origin.clone().add(Math.cos(angle) * radius, y, Math.sin(angle) * radius);
                    world.spawnParticle(Particle.CLOUD, pLoc, 1, 0.05, 0.05, 0.05, 0.01);
                    world.spawnParticle(Particle.ELECTRIC_SPARK, pLoc, 1, 0.05, 0.05, 0.05, 0.02);
                }

                for (LivingEntity t : targets) {
                    if (!t.isValid() || t.isDead() || isTrusted(player, t)) continue;
                    Vector toCenter = origin.toVector().subtract(t.getLocation().toVector());
                    toCenter.setY(0);
                    Vector pull = toCenter.lengthSquared() > 0.01 ? toCenter.normalize().multiply(0.14) : new Vector();
                    pull.setY(0.16);
                    t.setVelocity(pull);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    // 4. Void Dagger
    private boolean runVoidPulse(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 14.0);
        LivingEntity target = raycastTarget(player, range);
        if (target == null) {
            List<LivingEntity> nearby = getTargets(player, 5.0);
            if (!nearby.isEmpty()) target = nearby.get(0);
        }
        if (target == null) {
            failNoTargets(player);
            return false;
        }

        Location loc = target.getLocation().add(0, 1.0, 0);
        Particle.DustOptions voidDust = new Particle.DustOptions(Color.fromRGB(115, 25, 195), 1.8f);
        spawnWeaponSlash(player.getWorld(), loc, target.getLocation().toVector().subtract(player.getLocation().toVector()), SlashShape.DOUBLE_VOID_X, voidDust, Particle.PORTAL);
        player.getWorld().playSound(loc, parseSound(sec.getString(path + ".sound"), Sound.BLOCK_NOTE_BLOCK_CHIME), 1.2f, 1.95f);
        applyAbilityDamage(target, player, 10.0, 0.2, false); // 5 hearts
        return true;
    }

    private boolean runVoidRiftTargetOnly(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 14.0);
        LivingEntity target = raycastTarget(player, range);
        if (!(target instanceof Player enemy) || isTrusted(player, enemy)) {
            failNoTargets(player);
            return false;
        }

        UUID enemyId = enemy.getUniqueId();
        Location previous = findGroundSurface(enemy.getWorld(), enemy.getLocation().clone());
        voidReturnLocs.put(enemyId, previous);

        Location prison = new Location(enemy.getWorld(), 0.5, -150.0, 0.5);
        enemy.teleport(prison);
        enemy.setGravity(false);
        enemy.setVelocity(new Vector(0, 0, 0));
        enemy.setFallDistance(0f);
        enemy.playSound(prison, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.65f);
        player.playSound(player.getLocation(), parseSound(sec.getString(path + ".sound"), Sound.ENTITY_ENDERMAN_TELEPORT), 1.1f, 0.75f);

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (!enemy.isOnline() || !voidReturnLocs.containsKey(enemyId)) {
                    enemy.setGravity(true);
                    cancel();
                    return;
                }
                if (ticks++ >= 40) { // 2 seconds
                    voidReturnLocs.remove(enemyId);
                    voidReturnNoFall.add(enemyId);
                    enemy.setGravity(true);
                    enemy.setVelocity(new Vector(0, 0, 0));
                    enemy.setFallDistance(0f);
                    enemy.teleport(previous);
                    enemy.playSound(previous, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 1.2f);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> voidReturnNoFall.remove(enemyId), 20L);
                    cancel();
                    return;
                }
                enemy.setVelocity(new Vector(0, 0, 0));
                enemy.setFallDistance(0f);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    // 5. Soul Claws
    private boolean runSoulFlurry(Player player, ConfigurationSection sec, String path) {
        double range = sec.getDouble(path + ".range", 8.0);
        double totalDmg = sec.getDouble(path + ".damage-hearts", 5.0) * 2.0;
        double dmgPerTick = totalDmg / 20.0;
        Sound sound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_PLAYER_ATTACK_CRIT);

        new BukkitRunnable() {
            int tick = 0;
            @Override
            public void run() {
                if (!player.isOnline() || tick >= 20) {
                    cancel();
                    return;
                }
                tick++;
                World w = player.getWorld();
                for (LivingEntity t : getTargets(player, range)) {
                    Location loc = t.getLocation().add(0, 1.0, 0);
                    w.spawnParticle(Particle.CRIT, loc, 8, 0.35, 0.4, 0.35, 0.15);
                    t.setNoDamageTicks(0);
                    t.damage(dmgPerTick, player);
                    playVanillaHurtFeedback(t, player, sound);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runSoulEmpower(Player player, ConfigurationSection sec, String path) {
        int hits = Math.max(1, sec.getInt(path + ".hits-count", 4));
        double mult = sec.getDouble(path + ".damage-multiplier", 2.0);
        soulEmpowerMap.put(player.getUniqueId(), new EmpowerState(hits, mult));
        player.playSound(player.getLocation(), parseSound(sec.getString(path + ".sound"), Sound.ENTITY_WITHER_SPAWN), 1.0f, 1.3f);
        player.sendMessage("§d§lSoul Claws: §fNext §e" + hits + " §fhits deal §c" + mult + "x §fdamage!");
        return true;
    }

    // 6. XN Blade
    private boolean runXnHearts(Player player, ConfigurationSection sec, String path) {
        double extraHearts = sec.getDouble(path + ".extra-hearts", 20.0);
        int seconds = Math.max(1, sec.getInt(path + ".duration-seconds", 5));
        double absorption = extraHearts * 2.0;
        player.setAbsorptionAmount(Math.max(player.getAbsorptionAmount(), absorption));
        player.playSound(player.getLocation(), parseSound(sec.getString(path + ".sound"), Sound.ITEM_TOTEM_USE), 1.1f, 1.15f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                player.setAbsorptionAmount(0.0);
            }
        }, seconds * 20L);
        return true;
    }

    private boolean runXnCounter(Player player, ConfigurationSection sec, String path) {
        UUID id = player.getUniqueId();
        XnCounterState old = xnCounterMap.remove(id);
        if (old != null) cleanupXnCounter(old);

        int collectSec = Math.max(1, sec.getInt(path + ".collect-seconds", 5));
        int releaseSec = Math.max(1, sec.getInt(path + ".release-seconds", 10));
        int releaseHits = Math.max(1, sec.getInt(path + ".release-hits", 5));
        Sound releaseSound = parseSound(sec.getString(path + ".release-sound"), Sound.ENTITY_PLAYER_ATTACK_STRONG);

        XnCounterState state = new XnCounterState();
        state.collecting = true;
        state.releaseHitsRemaining = releaseHits;

        Location spawnLoc = player.getLocation().add(0, 2.35, 0);
        ArmorStand stand = player.getWorld().spawn(spawnLoc, ArmorStand.class, as -> {
            as.setVisible(false);
            as.setMarker(true);
            as.setGravity(false);
            as.setSmall(true);
            as.setCustomNameVisible(true);
            as.setCustomName("§e§lCarry DMG: 0.0 ♥");
        });
        state.indicator = stand;

        state.indicatorTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || stand.isDead()) return;
            stand.teleport(player.getLocation().add(0, 2.35, 0));
            double hearts = state.damageCollected / 2.0;
            if (state.collecting) {
                stand.setCustomName(String.format("§e§lCarry DMG: %.1f ♥", hearts));
            } else if (state.releaseHitsRemaining > 0 && System.currentTimeMillis() <= state.releaseExpiresAtMs) {
                stand.setCustomName(String.format("§c§lCarry DMG: %.1f ♥ §7(%d)", hearts, state.releaseHitsRemaining));
            }
        }, 1L, 2L);

        xnCounterMap.put(id, state);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            XnCounterState cur = xnCounterMap.get(id);
            if (cur != state) return;
            cur.collecting = false;
            cur.damagePerReleaseHit = cur.damageCollected / cur.releaseHitsRemaining;
            cur.releaseExpiresAtMs = System.currentTimeMillis() + (releaseSec * 1000L);
            if (player.isOnline()) {
                player.playSound(player.getLocation(), releaseSound, 1.2f, 1.0f);
                player.sendMessage(String.format("§b§lXN Blade: §fCarried §e%.1f ♥ §fover §e%d §fhits!", cur.damageCollected / 2.0, cur.releaseHitsRemaining));
            }
            if (cur.damageCollected <= 0.0) {
                cleanupXnCounter(cur);
                xnCounterMap.remove(id);
            } else {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (xnCounterMap.get(id) == cur && !cur.collecting) {
                        cleanupXnCounter(cur);
                        xnCounterMap.remove(id);
                    }
                }, releaseSec * 20L);
            }
        }, collectSec * 20L);
        return true;
    }

    private void cleanupXnCounter(XnCounterState st) {
        if (st == null) return;
        if (st.indicatorTask != null) st.indicatorTask.cancel();
        if (st.indicator != null && !st.indicator.isDead()) st.indicator.remove();
    }

    // 7. Dragon Blade
    private boolean runDragonFlight(Player player, ConfigurationSection sec, String path) {
        int seconds = Math.max(1, sec.getInt(path + ".duration-seconds", 3));
        UUID id = player.getUniqueId();
        dragonFlying.add(id);
        boolean prevAllow = player.getAllowFlight();
        player.setAllowFlight(true);
        player.setFlying(true);
        player.playSound(player.getLocation(), parseSound(sec.getString(path + ".sound"), Sound.ENTITY_ENDER_DRAGON_FLAP), 1.4f, 0.9f);
        Particle.DustOptions purple = new Particle.DustOptions(Color.fromRGB(165, 45, 255), 1.6f);

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (!player.isOnline() || ticks++ >= seconds * 20) {
                    dragonFlying.remove(id);
                    if (player.isOnline()) {
                        player.setFlying(false);
                        player.setAllowFlight(prevAllow);
                    }
                    cancel();
                    return;
                }
                Location feet = player.getLocation().clone().add(0, 0.08, 0);
                player.getWorld().spawnParticle(Particle.DUST, feet, 6, 0.28, 0.04, 0.28, 0.01, purple);
                player.getWorld().spawnParticle(Particle.DRAGON_BREATH, feet, 4, 0.25, 0.05, 0.25, 0.01);
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    private boolean runDragonWraith(Player player, ConfigurationSection sec, String path) {
        int seconds = Math.max(1, sec.getInt(path + ".duration-seconds", 5));
        double dmgPerSec = sec.getDouble(path + ".damage-hearts-per-second", 1.0) * 2.0;
        Sound sound = parseSound(sec.getString(path + ".sound"), Sound.ENTITY_ENDER_DRAGON_AMBIENT);

        player.playSound(player.getLocation(), sound, 1.5f, 0.8f);
        new BukkitRunnable() {
            int secLeft = seconds;
            @Override
            public void run() {
                if (!player.isOnline() || secLeft <= 0) {
                    cancel();
                    return;
                }
                secLeft--;
                Location ground = findGroundSurface(player.getWorld(), player.getLocation());
                World w = ground.getWorld();
                for (int i = 0; i < 90; i++) {
                    double ox = (Math.random() * 5.0) - 2.5;
                    double oz = (Math.random() * 5.0) - 2.5;
                    Location pLoc = findGroundSurface(w, ground.clone().add(ox, 0.5, oz));
                    w.spawnParticle(Particle.DRAGON_BREATH, pLoc.add(0, 0.15, 0), 3, 0.12, 0.12, 0.12, 0.015);
                }
                for (Entity e : w.getNearbyEntities(ground, 2.5, 2.5, 2.5)) {
                    if (e instanceof Player target && !target.getUniqueId().equals(player.getUniqueId()) && !isTrusted(player, target)) {
                        applyAbilityDamage(target, player, dmgPerSec, 0.1, false);
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerIncomingDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        UUID id = victim.getUniqueId();

        if (event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            if (gadaAerialNoFall.remove(id) || voidReturnNoFall.remove(id)
                    || dragonFlying.contains(id) || "dragon_blade".equals(resolveAttackerWeaponId(victim))) {
                event.setCancelled(true);
                return;
            }
        }

        XnCounterState xn = xnCounterMap.get(id);
        if (xn != null && xn.collecting) {
            event.setCancelled(true);
            xn.hitsCollected++;
            xn.damageCollected += event.getFinalDamage();
            Sound blockSound = parseSound(plugin.getConfig().getString("weapons.xn_blade.second-ability.block-sound"), Sound.ITEM_SHIELD_BLOCK);
            victim.getWorld().playSound(victim.getLocation(), blockSound, 1.1f, 1.0f);
            return;
        }

        if (event.getFinalDamage() >= victim.getHealth() && "dragon_blade".equals(resolveAttackerWeaponId(victim))) {
            ConfigurationSection pSec = plugin.getConfig().getConfigurationSection("weapons.dragon_blade.passive");
            if (pSec != null && pSec.getBoolean("revive-enabled", true)) {
                event.setCancelled(true);
                double hp = Math.max(2.0, pSec.getDouble("revive-health", 10.0));
                victim.setHealth(Math.min(victim.getMaxHealth(), hp));
                victim.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
                victim.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 200, 0));
                victim.getWorld().playSound(victim.getLocation(), parseSound(pSec.getString("revive-sound"), Sound.ENTITY_ENDER_DRAGON_GROWL), 1.8f, 0.9f);
                victim.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, victim.getLocation().add(0, 1, 0), 40, 0.6, 0.8, 0.6, 0.2);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onWeaponHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        if (isTrusted(attacker, target)) {
            event.setCancelled(true);
            return;
        }

        makeUnbreakable(attacker.getInventory().getItemInMainHand());
        String weaponId = resolveAttackerWeaponId(attacker);
        if (weaponId == null || "driller".equals(weaponId)) return;

        EmpowerState emp = soulEmpowerMap.get(attacker.getUniqueId());
        if (emp != null && emp.remainingHits > 0) {
            event.setDamage(event.getDamage() * emp.multiplier);
            emp.remainingHits--;
            if (emp.remainingHits <= 0) soulEmpowerMap.remove(attacker.getUniqueId());
        }

        XnCounterState xn = xnCounterMap.get(attacker.getUniqueId());
        if (xn != null && !xn.collecting && xn.releaseHitsRemaining > 0 && System.currentTimeMillis() <= xn.releaseExpiresAtMs) {
            double share = xn.damageCollected / xn.releaseHitsRemaining;
            xn.damageCollected = Math.max(0.0, xn.damageCollected - share);
            applyAbilityDamage(target, attacker, share, 0.0, false);
            xn.releaseHitsRemaining--;
            if (xn.releaseHitsRemaining <= 0 || xn.damageCollected <= 0.05) {
                cleanupXnCounter(xn);
                xnCounterMap.remove(attacker.getUniqueId());
            }
        }

        World world = target.getWorld();
        Location hitLoc = target.getLocation().add(0, 1.1, 0);
        Vector toTarget = target.getLocation().toVector().subtract(attacker.getLocation().toVector());

        if (weaponId.equals("ancient_gada")) {
            FileConfiguration cfg = plugin.getConfig();
            Particle.DustOptions gray = new Particle.DustOptions(Color.fromRGB(145, 145, 145), 1.85f);
            spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.OVERHEAD_CLEAVE, gray, Particle.SMOKE);
            playVanillaHurtFeedback(target, attacker, parseSound(cfg.getString("ancient-gada.hit-sound"), Sound.ITEM_MACE_SMASH_GROUND));

            UUID attackerId = attacker.getUniqueId();
            if (gadaAerialBonus.remove(attackerId) && attacker.getFallDistance() > 1.0f) {
                double mult = cfg.getDouble("ancient-gada.passive.drop-damage-multiplier", 1.5);
                event.setDamage(event.getDamage() * mult);
                world.playSound(hitLoc, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.8f, 0.9f);
                world.spawnParticle(Particle.DUST, hitLoc, 26, 0.6, 0.5, 0.6, 0.08, gray);
                return;
            }

            int everyHits = Math.max(1, cfg.getInt("ancient-gada.passive.every-hits", 10));
            double tpHeight = cfg.getDouble("ancient-gada.passive.tp-height", 8.0);
            int count = gadaHitCounter.getOrDefault(attackerId, 0) + 1;
            if (count >= everyHits) {
                gadaHitCounter.put(attackerId, 0);
                Location above = target.getLocation().clone().add(0, tpHeight, 0);
                attacker.teleport(above);
                attacker.setFallDistance((float) tpHeight);
                attacker.setVelocity(new Vector(0, -1.6, 0));
                gadaAerialBonus.add(attackerId);
                world.playSound(above, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.8f);
                world.spawnParticle(Particle.DUST, above, 20, 0.4, 0.4, 0.4, 0.05, gray);
            } else {
                gadaHitCounter.put(attackerId, count);
            }
            return;
        }

        ConfigurationSection weaponSec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (weaponSec == null) return;

        switch (weaponId) {
            case "ruby_blade" -> {
                Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(220, 15, 30), 1.75f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.CROSS_X, crimson, null);
                playVanillaHurtFeedback(target, attacker, Sound.ENTITY_PLAYER_ATTACK_CRIT);
            }
            case "frost_scythe" -> {
                Particle.DustOptions ice = new Particle.DustOptions(Color.fromRGB(110, 235, 255), 1.75f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.CRESCENT_ARC, ice, Particle.SNOWFLAKE);
                playVanillaHurtFeedback(target, attacker, Sound.BLOCK_GLASS_BREAK);
            }
            case "storm_axe" -> {
                Particle.DustOptions volt = new Particle.DustOptions(Color.fromRGB(255, 225, 45), 1.75f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.OVERHEAD_CLEAVE, volt, Particle.ELECTRIC_SPARK);
                playVanillaHurtFeedback(target, attacker, Sound.ITEM_AXE_SCRAPE);
                ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
                double boltChance = passive != null ? passive.getDouble("lightning-chance-percent", 22.0) : 22.0;
                if (Math.random() * 100.0 <= boltChance) {
                    world.strikeLightningEffect(target.getLocation());
                    world.playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.05f, 1.05f);
                    double extraDmg = passive != null ? passive.getDouble("lightning-damage", 2.0) : 2.0;
                    if (extraDmg > 0) applyAbilityDamage(target, attacker, extraDmg, 0.0, false);
                }
            }
            case "void_dagger" -> {
                Particle.DustOptions voidBlack = new Particle.DustOptions(Color.fromRGB(25, 8, 42), 1.85f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.DOUBLE_VOID_X, voidBlack, Particle.PORTAL);
                playVanillaHurtFeedback(target, attacker, Sound.ENTITY_ENDERMAN_TELEPORT);
            }
            case "soul_claws" -> {
                world.spawnParticle(Particle.CRIT, hitLoc, 10, 0.3, 0.3, 0.3, 0.12);
                world.spawnParticle(Particle.SOUL_FIRE_FLAME, hitLoc, 6, 0.25, 0.25, 0.25, 0.03);
                playVanillaHurtFeedback(target, attacker, Sound.ENTITY_PLAYER_ATTACK_CRIT);
            }
            case "dragon_blade" -> {
                world.spawnParticle(Particle.DRAGON_BREATH, hitLoc, 12, 0.35, 0.35, 0.35, 0.04);
                playVanillaHurtFeedback(target, attacker, Sound.ENTITY_ENDER_DRAGON_GROWL);
            }
            case "xn_blade" -> {
                world.spawnParticle(Particle.ELECTRIC_SPARK, hitLoc, 10, 0.3, 0.3, 0.3, 0.05);
                playVanillaHurtFeedback(target, attacker, Sound.ENTITY_PLAYER_ATTACK_SWEEP);
            }
            default -> {}
        }

        ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
        if (passive == null || !passive.getBoolean("enabled", true) || !passive.contains("chance-percent")) return;

        double chance = passive.getDouble("chance-percent", 25.0);
        if (Math.random() * 100.0 > chance) return;

        double mult = passive.getDouble("damage-multiplier", 1.5);
        event.setDamage(event.getDamage() * mult);

        if (weaponId.equals("frost_scythe")) {
            target.setFreezeTicks(Math.max(target.getFreezeTicks(), passive.getInt("freeze-ticks", 140)));
        } else if (weaponId.equals("void_dagger")) {
            Vector targetLook = target.getLocation().getDirection().setY(0);
            Vector attackerToTarget = target.getLocation().toVector().subtract(attacker.getLocation().toVector()).setY(0);
            if (targetLook.lengthSquared() > 0.001 && attackerToTarget.lengthSquared() > 0.001) {
                double dot = targetLook.normalize().dot(attackerToTarget.normalize());
                if (dot > -0.15) {
                    Vector pull = attacker.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
                    if (pull.lengthSquared() > 0.001) {
                        double pullStrength = passive.getDouble("backstab-pull-blocks", 1.0);
                        Vector vel = pull.normalize().multiply(Math.min(1.1, 0.45 * pullStrength)).setY(0.18);
                        target.setVelocity(vel);
                        world.spawnParticle(Particle.REVERSE_PORTAL, hitLoc, 18, 0.35, 0.35, 0.35, 0.12);
                        world.playSound(hitLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.8f);
                    }
                }
            }
        } else if (weaponId.equals("ruby_blade")) {
            target.setFireTicks(Math.max(target.getFireTicks(), 40));
            Particle.DustOptions crimson = new Particle.DustOptions(Color.fromRGB(220, 15, 30), 1.5f);
            world.spawnParticle(Particle.DUST, hitLoc, 16, 0.35, 0.35, 0.35, 0.04, crimson);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrillerBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (!isDriller(tool)) return;

        Block origin = event.getBlock();
        if (ILLEGAL_BLOCKS.contains(origin.getType()) || isProtectedRegion(player, origin.getLocation())) {
            event.setCancelled(true);
            return;
        }
        UUID id = player.getUniqueId();
        if (drillerMining.contains(id)) return;
        FileConfiguration cfg = plugin.getConfig();
        if (!cfg.getBoolean("driller.enabled", true)) return;

        drillerMining.add(id);
        try {
            event.setCancelled(true);
            List<Block> targets = get3x3Blocks(player, origin);
            double baseMoney = cfg.getDouble("driller.economy.base-per-block", 2.0);
            boolean econEnabled = cfg.getBoolean("driller.economy.enabled", true);
            double totalPayout = 0.0;
            int brokenCount = 0;

            for (Block b : targets) {
                Material type = b.getType();
                if (type.isAir() || ILLEGAL_BLOCKS.contains(type)) continue;
                if (isProtectedRegion(player, b.getLocation())) continue;
                b.breakNaturally(tool, true);
                brokenCount++;
                if (econEnabled) totalPayout += baseMoney * getRarityMultiplier(cfg, type);
            }
            if (brokenCount > 0) {
                player.playSound(origin.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.25f, 1.8f);
                if (totalPayout > 0.0 && depositEconomy(player, totalPayout)) {
                    String format = cfg.getString("driller.economy.payout-actionbar", "&a+$%.2f &7(Driller 3x3)");
                    player.sendActionBar(LegacyComponentSerializer.legacyAmpersand().deserialize(String.format(format, totalPayout)));
                }
            }
        } finally {
            drillerMining.remove(id);
        }
    }

    private List<Block> get3x3Blocks(Player player, Block center) {
        List<Block> list = new ArrayList<>(9);
        float pitch = player.getLocation().getPitch();
        Vector dir = player.getLocation().getDirection();
        int ox = center.getX(), oy = center.getY(), oz = center.getZ();
        World w = center.getWorld();

        if (pitch > 55f || pitch < -55f) {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) list.add(w.getBlockAt(ox + dx, oy, oz + dz));
        } else if (Math.abs(dir.getX()) > Math.abs(dir.getZ())) {
            for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) list.add(w.getBlockAt(ox, oy + dy, oz + dz));
        } else {
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) list.add(w.getBlockAt(ox + dx, oy + dy, oz));
        }
        return list;
    }

    private double getRarityMultiplier(FileConfiguration cfg, Material type) {
        String name = type.name();
        if (name.contains("ANCIENT_DEBRIS") || name.contains("EMERALD_BLOCK") || name.contains("DIAMOND_BLOCK"))
            return cfg.getDouble("driller.economy.rarity-multipliers.mythic", 5.0);
        if (name.contains("DIAMOND") || name.contains("EMERALD") || name.contains("NETHERITE"))
            return cfg.getDouble("driller.economy.rarity-multipliers.rare", 3.0);
        if (name.contains("GOLD") || name.contains("LAPIS") || name.contains("REDSTONE") || name.contains("AMETHYST"))
            return cfg.getDouble("driller.economy.rarity-multipliers.uncommon", 1.75);
        if (name.contains("COAL") || name.contains("IRON") || name.contains("COPPER") || name.contains("QUARTZ"))
            return cfg.getDouble("driller.economy.rarity-multipliers.common", 1.25);
        return cfg.getDouble("driller.economy.rarity-multipliers.default", 1.0);
    }

    private boolean isProtectedRegion(Player player, Location loc) {
        if (player.hasPermission("rubyweapons.driller.bypass")) return false;
        try {
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object wg = wgClass.getMethod("getInstance").invoke(null);
            Object container = wgClass.getMethod("getPlatform").invoke(wg);
            Object regionContainer = container.getClass().getMethod("getRegionContainer").invoke(container);
            Object query = regionContainer.getClass().getMethod("createQuery").invoke(regionContainer);
            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object weLoc = adapterClass.getMethod("adapt", Location.class).invoke(null, loc);
            Object wePlayer = adapterClass.getMethod("adapt", Player.class).invoke(null, player);
            Class<?> flagsClass = Class.forName("com.sk89q.worldguard.protection.flags.Flags");
            Object buildFlag = flagsClass.getField("BUILD").get(null);
            Class<?> stateFlagArray = Array.newInstance(buildFlag.getClass(), 1).getClass();
            Method testState = query.getClass().getMethod("testState", weLoc.getClass(), wePlayer.getClass(), stateFlagArray);
            Object flagArray = Array.newInstance(buildFlag.getClass(), 1);
            Array.set(flagArray, 0, buildFlag);
            Boolean allowed = (Boolean) testState.invoke(query, weLoc, wePlayer, flagArray);
            return allowed != null && !allowed;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean depositEconomy(Player player, double amount) {
        if (!vaultChecked) {
            vaultChecked = true;
            if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
                try {
                    Class<?> econClass = Class.forName("net.milkbowl.vault.economy.Economy");
                    var rsp = Bukkit.getServicesManager().getRegistration(econClass);
                    if (rsp != null) vaultEconomy = rsp.getProvider();
                } catch (Throwable ignored) {}
            }
        }
        if (vaultEconomy == null) return false;
        try {
            Method deposit = vaultEconomy.getClass().getMethod("depositPlayer", OfflinePlayer.class, double.class);
            deposit.invoke(vaultEconomy, player, amount);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void triggerAncientGadaSkySlam(Player player) {
        FileConfiguration cfg = plugin.getConfig();
        String cdSlot = "ancient_gada_slam";
        if (cooldownManager.isOnCooldown(player, cdSlot)) {
            player.sendMessage("§cAncient Gada Slam cooldown: §e" + cooldownManager.getRemainingSeconds(player, cdSlot) + "s");
            return;
        }
        int cd = cfg.getInt("ancient-gada.slam.cooldown-seconds", 12);
        cooldownManager.startCooldown(player, cdSlot, cd, "§6§lAncient Gada §7- §fSky Slam", BarColor.YELLOW);
        UUID id = player.getUniqueId();
        gadaSlamming.add(id);
        gadaAerialNoFall.add(id);

        double launchHeight = cfg.getDouble("ancient-gada.slam.launch-height", 50.0);
        double vy = Math.min(Math.sqrt(2.0 * 0.08 * launchHeight), 4.2);
        player.setVelocity(new Vector(0, vy, 0));
        Location start = player.getLocation();
        player.getWorld().playSound(start, parseSound(cfg.getString("ancient-gada.slam.launch-sound"), Sound.ENTITY_WIND_CHARGE_WIND_BURST), 1.5f, 0.7f);

        Component rangeMsg = LegacyComponentSerializer.legacyAmpersand()
                .deserialize(cfg.getString("ancient-gada.air-range.message", "&6&lAncient Gada &7air ability activated within 7 blocks!"));
        Sound rangeSound = parseSound(cfg.getString("ancient-gada.air-range.sound"), Sound.BLOCK_NOTE_BLOCK_PLING);
        player.sendMessage(rangeMsg);
        player.playSound(start, rangeSound, 1.3f, 1.6f);
        for (Entity e : start.getWorld().getNearbyEntities(start, 7.0, 7.0, 7.0)) {
            if (e instanceof Player nearby && !nearby.getUniqueId().equals(id) && !isTrusted(player, nearby)) {
                nearby.sendMessage(rangeMsg);
                nearby.playSound(nearby.getLocation(), rangeSound, 1.3f, 1.6f);
            }
        }

        long dropDelay = cfg.getLong("ancient-gada.slam.drop-delay-ticks", 26L);
        double dropSpeed = cfg.getDouble("ancient-gada.slam.drop-speed", -3.4);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) { gadaSlamming.remove(id); gadaAerialNoFall.remove(id); return; }
            player.setVelocity(new Vector(0, dropSpeed, 0));
            new BukkitRunnable() {
                int ticks = 0;
                @Override
                public void run() {
                    ticks++;
                    if (!player.isOnline() || ticks > 120) { gadaSlamming.remove(id); gadaAerialNoFall.remove(id); cancel(); return; }
                    if (player.isOnGround()) {
                        gadaSlamming.remove(id);
                        cancel();
                        detonateAncientGadaShockwave(player, player.getLocation());
                        Bukkit.getScheduler().runTaskLater(plugin, () -> gadaAerialNoFall.remove(id), 10L);
                    }
                }
            }.runTaskTimer(plugin, 1L, 1L);
        }, dropDelay);
    }

    private void detonateAncientGadaShockwave(Player caster, Location center) {
        FileConfiguration cfg = plugin.getConfig();
        double radius = cfg.getDouble("ancient-gada.slam.radius", 8.0);
        double damage = cfg.getDouble("ancient-gada.slam.damage-hearts", 5.0) * 2.0;
        World world = center.getWorld();
        if (world == null) return;
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.6f);
        world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.2f, 0.8f);
        Particle.DustOptions gray = new Particle.DustOptions(Color.fromRGB(145, 145, 145), 1.8f);
        for (int i = 0; i < 36; i++) {
            double angle = (2 * Math.PI * i) / 36.0;
            Location pLoc = center.clone().add(Math.cos(angle) * radius, 0.2, Math.sin(angle) * radius);
            world.spawnParticle(Particle.EXPLOSION, pLoc, 1);
            world.spawnParticle(Particle.DUST, pLoc, 4, 0.15, 0.15, 0.15, 0.02, gray);
        }
        for (Entity entity : world.getNearbyEntities(center, radius, radius, radius)) {
            if (!(entity instanceof LivingEntity living) || entity.getUniqueId().equals(caster.getUniqueId())) continue;
            if (isTrusted(caster, living)) continue;
            applyAbilityDamage(living, caster, damage, 1.1, false);
        }
    }

    private void triggerAncientGadaFreeze(Player caster) {
        FileConfiguration cfg = plugin.getConfig();
        String cdSlot = "ancient_gada_freeze";
        if (cooldownManager.isOnCooldown(caster, cdSlot)) {
            caster.sendMessage("§cAncient Gada Freeze cooldown: §e" + cooldownManager.getRemainingSeconds(caster, cdSlot) + "s");
            return;
        }
        int cd = cfg.getInt("ancient-gada.freeze.cooldown-seconds", 18);
        cooldownManager.startCooldown(caster, cdSlot, cd, "§6§lAncient Gada §7- §fStun Lock", BarColor.PURPLE);
        double radius = cfg.getDouble("ancient-gada.freeze.radius", 7.0);
        long durationMs = (long) (cfg.getDouble("ancient-gada.freeze.duration-seconds", 3.0) * 1000L);
        long until = System.currentTimeMillis() + durationMs;
        caster.getWorld().playSound(caster.getLocation(), Sound.BLOCK_ANVIL_LAND, 1.5f, 0.5f);
        Particle.DustOptions gray = new Particle.DustOptions(Color.fromRGB(130, 130, 130), 1.6f);
        caster.getWorld().spawnParticle(Particle.DUST, caster.getLocation().add(0, 0.6, 0), 45, radius * 0.5, 0.5, radius * 0.5, 0.03, gray);
        String victimMsg = cfg.getString("ancient-gada.freeze.victim-msg", "&c&lAncient Gada locked you for 3s!");
        for (Entity entity : caster.getWorld().getNearbyEntities(caster.getLocation(), radius, radius, radius)) {
            if (!(entity instanceof Player target) || target.getUniqueId().equals(caster.getUniqueId())) continue;
            if (isTrusted(caster, target)) continue;
            gadaFrozenUntilMs.put(target.getUniqueId(), Math.max(gadaFrozenUntilMs.getOrDefault(target.getUniqueId(), 0L), until));
            target.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(victimMsg));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenMove(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Long until = gadaFrozenUntilMs.get(uuid);
        if (until == null) return;
        if (System.currentTimeMillis() >= until) { gadaFrozenUntilMs.remove(uuid); return; }
        Location from = event.getFrom(), to = event.getTo();
        if (to != null && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
            Location lock = from.clone();
            lock.setYaw(to.getYaw());
            lock.setPitch(to.getPitch());
            event.setTo(lock);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID id = player.getUniqueId();
        Location prevLoc = voidReturnLocs.remove(id);
        if (prevLoc == null || prevLoc.getWorld() == null) return;

        List<ItemStack> drops = new ArrayList<>(event.getDrops());
        event.getDrops().clear();
        voidSavedDrops.put(id, drops);
        voidReturnNoFall.add(id);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            player.spigot().respawn();
            player.setGravity(true);
            player.setFallDistance(0f);
            player.teleport(prevLoc);
            List<ItemStack> saved = voidSavedDrops.remove(id);
            if (saved != null) {
                for (ItemStack item : saved) {
                    if (item != null && item.getType() != Material.AIR) {
                        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
                        overflow.values().forEach(o -> prevLoc.getWorld().dropItemNaturally(prevLoc, o));
                    }
                }
            }
            prevLoc.getWorld().spawnParticle(Particle.PORTAL, prevLoc.clone().add(0, 1, 0), 40, 0.6, 0.6, 0.6, 0.15);
            prevLoc.getWorld().playSound(prevLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 0.7f);
            Bukkit.getScheduler().runTaskLater(plugin, () -> voidReturnNoFall.remove(id), 20L);
        }, 2L);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player) return;
        UUID id = event.getEntity().getUniqueId();
        Location prevLoc = voidReturnLocs.remove(id);
        if (prevLoc == null || prevLoc.getWorld() == null) return;
        List<ItemStack> drops = new ArrayList<>(event.getDrops());
        event.getDrops().clear();
        for (ItemStack item : drops) {
            if (item != null && item.getType() != Material.AIR) prevLoc.getWorld().dropItemNaturally(prevLoc, item);
        }
        prevLoc.getWorld().spawnParticle(Particle.PORTAL, prevLoc.clone().add(0, 1, 0), 40, 0.6, 0.6, 0.6, 0.15);
        prevLoc.getWorld().playSound(prevLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 0.7f);
    }

    private List<LivingEntity> getTargets(Player player, double range) {
        return getTargetsAt(player, player.getLocation(), range);
    }

    private List<LivingEntity> getTargetsAt(Player player, Location center, double range) {
        List<LivingEntity> result = new ArrayList<>();
        for (Entity entity : center.getWorld().getNearbyEntities(center, range, range, range)) {
            if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId()) && !isTrusted(player, living)) {
                result.add(living);
            }
        }
        return result;
    }

    private boolean runGenericAbility(Player player, ConfigurationSection sec, String path, String type, boolean allowEmpty) {
        double range = sec.getDouble(path + ".range", 6.0);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty() && !allowEmpty) { failNoTargets(player); return false; }
        double damage = sec.getDouble(path + ".damage", 4.0);
        double knockback = sec.getDouble(path + ".knockback", 0.4);
        for (LivingEntity living : targets) applyAbilityDamage(living, player, damage, knockback, false);
        return true;
    }
}
