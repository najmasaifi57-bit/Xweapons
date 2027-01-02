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
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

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

    private final RubyWeaponsPlugin plugin;
    private final CooldownManager cooldownManager;

    private final Map<UUID, Location> voidReturnLocs = new HashMap<>();
    private final Map<Location, BlockData> activeTempBlocks = new HashMap<>();

    // Ancient Gada state
    private final Map<UUID, Integer> gadaHitCounter = new HashMap<>();
    private final Map<UUID, Long> gadaFrozenUntilMs = new HashMap<>();
    private final Set<UUID> gadaSlamming = new HashSet<>();
    private final Set<UUID> gadaAerialBonus = new HashSet<>();
    private BukkitTask gadaWarningTask;

    // Driller state (3x3 instant break + economy)
    private final Set<UUID> drillerMining = new HashSet<>();
    private Object vaultEconomy;
    private boolean vaultChecked = false;

    private static final Set<Material> ILLEGAL_BLOCKS = EnumSet.of(
            Material.BEDROCK,
            Material.BARRIER,
            Material.END_PORTAL,
            Material.END_PORTAL_FRAME,
            Material.NETHER_PORTAL,
            Material.COMMAND_BLOCK,
            Material.CHAIN_COMMAND_BLOCK,
            Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK,
            Material.STRUCTURE_VOID,
            Material.JIGSAW,
            Material.LIGHT,
            Material.REINFORCED_DEEPSLATE
    );

    private enum SlashShape {
        CROSS_X,
        CRESCENT_ARC,
        OVERHEAD_CLEAVE,
        DOUBLE_VOID_X
    }

    public WeaponListener(RubyWeaponsPlugin plugin, CooldownManager cooldownManager) {
        this.plugin = plugin;
        this.cooldownManager = cooldownManager;
    }

    public void startAncientGadaWarningTask() {
        stopAncientGadaTask();
        FileConfiguration cfg = plugin.getConfig();
        long period = Math.max(5L, cfg.getLong("ancient-gada.warning.interval-ticks", 20L));

        gadaWarningTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            FileConfiguration current = plugin.getConfig();
            if (!current.getBoolean("ancient-gada.warning.enabled", true)) return;

            double range = current.getDouble("ancient-gada.warning.range", 16.0);
            Component bar = LegacyComponentSerializer.legacyAmpersand()
                    .deserialize(current.getString("ancient-gada.warning.actionbar", "&4&l⚠ Tum Ancient Gada ki range me ho! ⚠"));
            Sound siren = parseSound(current.getString("ancient-gada.warning.sound"), Sound.BLOCK_NOTE_BLOCK_PLING);
            float vol = (float) current.getDouble("ancient-gada.warning.volume", 1.5);
            float pitch = (float) current.getDouble("ancient-gada.warning.pitch", 1.9);

            Set<UUID> warned = new HashSet<>();
            for (Player holder : Bukkit.getOnlinePlayers()) {
                if (!isAncientGada(holder.getInventory().getItemInMainHand())
                        && !isAncientGada(holder.getInventory().getItemInOffHand())) {
                    continue;
                }
                for (Entity e : holder.getWorld().getNearbyEntities(holder.getLocation(), range, range, range)) {
                    if (!(e instanceof Player nearby) || nearby.getUniqueId().equals(holder.getUniqueId())) continue;
                    if (!warned.add(nearby.getUniqueId())) continue;

                    nearby.sendActionBar(bar);
                    nearby.playSound(nearby.getLocation(), siren, vol, pitch);
                }
            }
        }, 20L, period);
    }

    public void stopAncientGadaTask() {
        if (gadaWarningTask != null) {
            gadaWarningTask.cancel();
            gadaWarningTask = null;
        }
    }

    public ItemStack createAncientGada() {
        FileConfiguration cfg = plugin.getConfig();
        Material mat = Material.matchMaterial(cfg.getString("ancient-gada.material", "MACE"));
        if (mat == null) mat = Material.MACE;

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(LegacyComponentSerializer.legacyAmpersand()
                    .deserialize(cfg.getString("ancient-gada.name", "&6&lAncient Gada")));
            List<String> lore = cfg.getStringList("ancient-gada.lore");
            if (!lore.isEmpty()) {
                meta.lore(lore.stream().map(LegacyComponentSerializer.legacyAmpersand()::deserialize).toList());
            }
            int cmd = cfg.getInt("ancient-gada.custom-model-data", 0);
            if (cmd > 0) meta.setCustomModelData(cmd);

            applyItemModel(meta, cfg.getString("ancient-gada.item-model", "minecraft:ancient_gada"));

            NamespacedKey idKey = new NamespacedKey(plugin, "weapon_id");
            NamespacedKey gadaKey = new NamespacedKey(plugin, "ancient_gada");
            meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, "ancient_gada");
            meta.getPersistentDataContainer().set(gadaKey, PersistentDataType.BYTE, (byte) 1);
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
            meta.displayName(LegacyComponentSerializer.legacyAmpersand()
                    .deserialize(cfg.getString("driller.name", "&6&lDriller")));
            List<String> lore = cfg.getStringList("driller.lore");
            if (!lore.isEmpty()) {
                meta.lore(lore.stream().map(LegacyComponentSerializer.legacyAmpersand()::deserialize).toList());
            }

            int cmd = cfg.getInt("driller.custom-model-data", 0);
            if (cmd > 0) meta.setCustomModelData(cmd);

            applyItemModel(meta, cfg.getString("driller.item-model", "minecraft:driller"));

            NamespacedKey idKey = new NamespacedKey(plugin, "weapon_id");
            NamespacedKey drillerKey = new NamespacedKey(plugin, "driller_pickaxe");
            meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, "driller");
            meta.getPersistentDataContainer().set(drillerKey, PersistentDataType.BYTE, (byte) 1);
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

        if (gadaSlot >= 0 && gadaSlot < gui.getSize()) {
            gui.setItem(gadaSlot, createAncientGada());
        } else {
            gui.addItem(createAncientGada());
        }

        if (drillerSlot >= 0 && drillerSlot < gui.getSize()) {
            gui.setItem(drillerSlot, createDriller());
        } else {
            gui.addItem(createDriller());
        }
    }

    private void applyItemModel(ItemMeta meta, String itemModel) {
        if (meta == null || itemModel == null || itemModel.isBlank()) return;
        NamespacedKey modelKey = NamespacedKey.fromString(
                itemModel.contains(":") ? itemModel : "minecraft:" + itemModel
        );
        if (modelKey == null) return;
        try {
            meta.setItemModel(modelKey);
        } catch (NoSuchMethodError ignored) {
        }
    }

    public boolean isAncientGada(ItemStack item) {
        if ("ancient_gada".equals(getWeaponId(item))) return true;
        if (item == null || !item.hasItemMeta()) return false;
        NamespacedKey gadaKey = new NamespacedKey(plugin, "ancient_gada");
        Byte val = item.getItemMeta().getPersistentDataContainer().get(gadaKey, PersistentDataType.BYTE);
        return val != null && val == 1;
    }

    public boolean isDriller(ItemStack item) {
        if ("driller".equals(getWeaponId(item))) return true;
        if (item == null || !item.hasItemMeta()) return false;
        NamespacedKey key = new NamespacedKey(plugin, "driller_pickaxe");
        Byte val = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return val != null && val == 1;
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

    private int readCooldown(ConfigurationSection sec, String path) {
        if (sec.contains(path + ".cooldown-seconds")) {
            return sec.getInt(path + ".cooldown-seconds");
        }
        return sec.getInt(path + ".cooldown", plugin.getConfig().getInt("settings.default-cooldown", 10));
    }

    private void startBossBarCooldown(Player player, String weaponId, ConfigurationSection sec, String path, String cdSlot, BarColor bar) {
        int cd = readCooldown(sec, path);
        String weaponName = sec.getString("name", weaponId).replace('&', '§');
        String abilityName = sec.getString(path + ".display-name", path).replace('&', '§');
        cooldownManager.startCooldown(player, cdSlot, cd, weaponName + " §7- §f" + abilityName, bar);
    }

    private void applyAbilityDamage(LivingEntity target, Player attacker, double damage, double knockback, boolean zeroMomentum) {
        if (target == null || !target.isValid() || target.isDead()) return;

        double clamped = Math.max(0.0, damage);
        double currentHp = target.getHealth();
        double nextHp = currentHp - clamped;

        if (nextHp <= 0.0) {
            target.damage(currentHp + 1000.0, attacker);
            return;
        }

        target.setLastDamageCause(new EntityDamageByEntityEvent(
                attacker,
                target,
                EntityDamageEvent.DamageCause.CUSTOM,
                0.0
        ));
        target.setHealth(nextHp);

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
                    if (extra != null && i % 4 == 0) {
                        world.spawnParticle(extra, p1, 1, 0.04, 0.04, 0.04, 0.01);
                    }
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
                    if (extra != null && i % 4 == 0) {
                        world.spawnParticle(extra, pt, 2, 0.05, 0.05, 0.05, 0.02);
                    }
                }
            }
            case OVERHEAD_CLEAVE -> {
                for (int i = -steps; i <= steps; i++) {
                    double t = (double) i / steps;
                    Location vert = center.clone().add(up.clone().multiply(t * (halfLen * 1.1)));
                    Location slash = center.clone().add(right.clone().multiply(t * 0.3).add(up.clone().multiply(t * halfLen)));
                    world.spawnParticle(Particle.DUST, vert, 5, 0.04, 0.04, 0.04, 0.0, dust);
                    world.spawnParticle(Particle.DUST, slash, 4, 0.04, 0.04, 0.04, 0.0, dust);
                    if (extra != null && i % 4 == 0) {
                        world.spawnParticle(extra, vert, 2, 0.05, 0.05, 0.05, 0.04);
                    }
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

        // Driller: no active ability
        if (isDriller(event.getMainHandItem()) || isDriller(event.getOffHandItem())) {
            event.setCancelled(true);
            return;
        }

        if (isAncientGada(event.getMainHandItem()) || isAncientGada(event.getOffHandItem())) {
            event.setCancelled(true);
            if (player.isSneaking()) {
                triggerAncientGadaFreeze(player);
            } else {
                triggerAncientGadaSkySlam(player);
            }
            return;
        }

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
            case "VOID_RIFT_SAVE" -> runVoidRiftTargetOnly(player, sec, path);
            default -> runGenericAbility(player, sec, path, type, !shift);
        };

        if (started) {
            startBossBarCooldown(player, weaponId, sec, path, cdSlot, bar);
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

                if (econEnabled) {
                    totalPayout += baseMoney * getRarityMultiplier(cfg, type);
                }
            }

            if (brokenCount > 0) {
                player.playSound(origin.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.25f, 1.8f);
                if (totalPayout > 0.0 && depositEconomy(player, totalPayout)) {
                    String format = cfg.getString("driller.economy.payout-actionbar", "&a+$%.2f &7(Driller 3x3)");
                    String msg = String.format(format, totalPayout);
                    player.sendActionBar(LegacyComponentSerializer.legacyAmpersand().deserialize(msg));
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

        int ox = center.getX();
        int oy = center.getY();
        int oz = center.getZ();
        World w = center.getWorld();

        if (pitch > 55f || pitch < -55f) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    list.add(w.getBlockAt(ox + dx, oy, oz + dz));
                }
            }
        } else if (Math.abs(dir.getX()) > Math.abs(dir.getZ())) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    list.add(w.getBlockAt(ox, oy + dy, oz + dz));
                }
            }
        } else {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    list.add(w.getBlockAt(ox + dx, oy + dy, oz));
                }
            }
        }
        return list;
    }

    private double getRarityMultiplier(FileConfiguration cfg, Material type) {
        String name = type.name();
        if (name.contains("ANCIENT_DEBRIS") || name.contains("EMERALD_BLOCK") || name.contains("DIAMOND_BLOCK")) {
            return cfg.getDouble("driller.economy.rarity-multipliers.mythic", 5.0);
        }
        if (name.contains("DIAMOND") || name.contains("EMERALD") || name.contains("NETHERITE")) {
            return cfg.getDouble("driller.economy.rarity-multipliers.rare", 3.0);
        }
        if (name.contains("GOLD") || name.contains("LAPIS") || name.contains("REDSTONE") || name.contains("AMETHYST")) {
            return cfg.getDouble("driller.economy.rarity-multipliers.uncommon", 1.75);
        }
        if (name.contains("COAL") || name.contains("IRON") || name.contains("COPPER") || name.contains("QUARTZ")) {
            return cfg.getDouble("driller.economy.rarity-multipliers.common", 1.25);
        }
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
                } catch (Throwable ignored) {
                }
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

        double launchHeight = cfg.getDouble("ancient-gada.slam.launch-height", 50.0);
        double vy = Math.min(Math.sqrt(2.0 * 0.08 * launchHeight), 4.2);
        player.setVelocity(new Vector(0, vy, 0));
        player.getWorld().playSound(player.getLocation(),
                parseSound(cfg.getString("ancient-gada.slam.launch-sound"), Sound.ENTITY_WIND_CHARGE_WIND_BURST), 1.5f, 0.7f);

        long dropDelay = cfg.getLong("ancient-gada.slam.drop-delay-ticks", 26L);
        double dropSpeed = cfg.getDouble("ancient-gada.slam.drop-speed", -3.4);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                gadaSlamming.remove(id);
                return;
            }
            player.setVelocity(new Vector(0, dropSpeed, 0));
            new BukkitRunnable() {
                int ticks = 0;

                @Override
                public void run() {
                    ticks++;
                    if (!player.isOnline() || ticks > 120) {
                        gadaSlamming.remove(id);
                        cancel();
                        return;
                    }
                    if (player.isOnGround()) {
                        gadaSlamming.remove(id);
                        cancel();
                        detonateAncientGadaShockwave(player, player.getLocation());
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

        String victimMsg = cfg.getString("ancient-gada.freeze.victim-msg", "&c&lAncient Gada ne tumhe 3s ke liye lock kar diya!");
        for (Entity entity : caster.getWorld().getNearbyEntities(caster.getLocation(), radius, radius, radius)) {
            if (!(entity instanceof Player target) || target.getUniqueId().equals(caster.getUniqueId())) continue;
            gadaFrozenUntilMs.put(target.getUniqueId(), Math.max(gadaFrozenUntilMs.getOrDefault(target.getUniqueId(), 0L), until));
            target.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(victimMsg));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenMove(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Long until = gadaFrozenUntilMs.get(uuid);
        if (until == null) return;

        if (System.currentTimeMillis() >= until) {
            gadaFrozenUntilMs.remove(uuid);
            return;
        }

        Location from = event.getFrom();
        Location to = event.getTo();
        if (to != null && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
            Location lock = from.clone();
            lock.setYaw(to.getYaw());
            lock.setPitch(to.getPitch());
            event.setTo(lock);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onWeaponHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        makeUnbreakable(attacker.getInventory().getItemInMainHand());
        String weaponId = resolveAttackerWeaponId(attacker);
        if (weaponId == null || "driller".equals(weaponId)) return;

        World world = target.getWorld();
        Location hitLoc = target.getLocation().add(0, 1.1, 0);
        Vector toTarget = target.getLocation().toVector().subtract(attacker.getLocation().toVector());

        if (weaponId.equals("ancient_gada")) {
            FileConfiguration cfg = plugin.getConfig();
            Particle.DustOptions gray = new Particle.DustOptions(Color.fromRGB(145, 145, 145), 1.85f);
            spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.OVERHEAD_CLEAVE, gray, Particle.SMOKE);
            world.playSound(hitLoc, parseSound(cfg.getString("ancient-gada.hit-sound"), Sound.ITEM_MACE_SMASH_GROUND), 1.25f, 0.85f);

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
                world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.1f, 1.05f);
            }
            case "frost_scythe" -> {
                Particle.DustOptions ice = new Particle.DustOptions(Color.fromRGB(110, 235, 255), 1.75f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.CRESCENT_ARC, ice, Particle.SNOWFLAKE);
                world.playSound(hitLoc, Sound.BLOCK_GLASS_BREAK, 0.85f, 1.4f);
            }
            case "storm_axe" -> {
                Particle.DustOptions volt = new Particle.DustOptions(Color.fromRGB(255, 225, 45), 1.75f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.OVERHEAD_CLEAVE, volt, Particle.ELECTRIC_SPARK);
                world.playSound(hitLoc, Sound.ITEM_AXE_SCRAPE, 1.05f, 0.85f);

                ConfigurationSection passive = weaponSec.getConfigurationSection("passive");
                double boltChance = passive != null ? passive.getDouble("lightning-chance-percent", 22.0) : 22.0;
                if (Math.random() * 100.0 <= boltChance) {
                    world.strikeLightningEffect(target.getLocation());
                    world.playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.05f, 1.05f);
                    double extraDmg = passive != null ? passive.getDouble("lightning-damage", 2.0) : 2.0;
                    if (extraDmg > 0) {
                        applyAbilityDamage(target, attacker, extraDmg, 0.0, false);
                    }
                }
            }
            case "void_dagger" -> {
                Particle.DustOptions voidBlack = new Particle.DustOptions(Color.fromRGB(25, 8, 42), 1.85f);
                spawnWeaponSlash(world, hitLoc, toTarget, SlashShape.DOUBLE_VOID_X, voidBlack, Particle.PORTAL);
                world.playSound(hitLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.45f);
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

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent event) {
        UUID id = event.getEntity().getUniqueId();
        Location prevLoc = voidReturnLocs.remove(id);
        if (prevLoc == null || prevLoc.getWorld() == null) return;

        List<ItemStack> drops = new ArrayList<>(event.getDrops());
        event.getDrops().clear();
        for (ItemStack item : drops) {
            if (item != null && item.getType() != Material.AIR) {
                prevLoc.getWorld().dropItemNaturally(prevLoc, item);
            }
        }
        prevLoc.getWorld().spawnParticle(Particle.PORTAL, prevLoc.clone().add(0, 1, 0), 40, 0.6, 0.6, 0.6, 0.15);
        prevLoc.getWorld().playSound(prevLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 0.7f);
    }

    private List<LivingEntity> getTargets(Player player, double range) {
        List<LivingEntity> result = new ArrayList<>();
        for (Entity entity : player.getWorld().getNearbyEntities(player.getLocation(), range, range, range)) {
            if (entity instanceof LivingEntity living && !entity.getUniqueId().equals(player.getUniqueId())) {
                result.add(living);
            }
        }
        return result;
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
        world.playSound(center, parseSound(sec.getString(path + ".sound"), Sound.ENTITY_GENERIC_EXPLODE), 1.15f, 0.75f);

        for (LivingEntity living : targets) {
            applyAbilityDamage(living, player, damage, knockback, false);
        }

        if (sec.getBoolean("dash.enabled", false)) {
            runDenseDashTrail(player, sec.getConfigurationSection("dash"), crimson, Particle.CRIT);
        }
        return true;
    }

    private boolean runAxeDrop(Player player, ConfigurationSection sec, String path) {
        return runGenericAbility(player, sec, path, "AXE_DROP", true);
    }

    private boolean runPullAndLaunch(Player player, ConfigurationSection sec, String path) {
        return runGenericAbility(player, sec, path, "PULL_AND_LAUNCH", true);
    }

    private boolean runFrostDomain(Player player, ConfigurationSection sec, String path) {
        return runGenericAbility(player, sec, path, "FROST_DOMAIN", true);
    }

    private boolean runFrostDashParticlesOnly(Player player, ConfigurationSection sec, String path) {
        Particle.DustOptions frost = new Particle.DustOptions(Color.fromRGB(110, 235, 255), 1.85f);
        runDenseDashTrail(player, sec.getConfigurationSection(path), frost, Particle.SNOWFLAKE);
        return true;
    }

    private boolean runVoidPulse(Player player, ConfigurationSection sec, String path) {
        return runGenericAbility(player, sec, path, "VOID_PULSE", true);
    }

    private boolean runVoidRiftTargetOnly(Player player, ConfigurationSection sec, String path) {
        return runGenericAbility(player, sec, path, "VOID_RIFT_SAVE", false);
    }

    private boolean runGenericAbility(Player player, ConfigurationSection sec, String path, String type, boolean allowEmpty) {
        double range = sec.getDouble(path + ".range", 6.0);
        List<LivingEntity> targets = getTargets(player, range);
        if (targets.isEmpty() && !allowEmpty) {
            failNoTargets(player);
            return false;
        }
        double damage = sec.getDouble(path + ".damage", 4.0);
        double knockback = sec.getDouble(path + ".knockback", 0.4);
        for (LivingEntity living : targets) {
            applyAbilityDamage(living, player, damage, knockback, false);
        }
        return true;
    }

    private void runDenseDashTrail(Player player, ConfigurationSection dashSec, Particle.DustOptions dust, Particle extra) {
        if (dashSec == null) return;
        double speed = dashSec.getDouble("speed", 1.2);
        Vector dir = player.getLocation().getDirection().normalize().multiply(speed);
        dir.setY(Math.max(0.25, dir.getY()));
        player.setVelocity(dir);
        player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add(0, 1, 0), 35, 0.5, 0.5, 0.5, 0.05, dust);
        if (extra != null) {
            player.getWorld().spawnParticle(extra, player.getLocation().add(0, 1, 0), 15, 0.4, 0.4, 0.4, 0.08);
        }
    }
}
