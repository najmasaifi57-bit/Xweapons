package com.xntr.rubyweapons;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class WeaponListener implements Listener {

    private final RubyWeaponsPlugin plugin;
    private final TrustManager trustManager;

    // Configurable damages (in half-hearts; 10.0 = 5 hearts)
    private double soulClawsAbilityDamage = 10.0;

    // Fall damage protection states
    private final Set<UUID> ancientGadaNoFall = ConcurrentHashMap.newKeySet();
    private final Set<UUID> dragonBladeFlightUsers = ConcurrentHashMap.newKeySet();

    // Void Dagger (0, -150, 0) return & loot recovery
    private final Map<UUID, Location> voidReturnLocations = new ConcurrentHashMap<>();
    private final Map<UUID, List<ItemStack>> voidSavedDrops = new ConcurrentHashMap<>();

    // XN Blade carry-damage state
    private final Map<UUID, CarryState> xbladeCarry = new ConcurrentHashMap<>();

    private static class CarryState {
        boolean absorbing = true;
        double carriedDamage = 0.0;
        int remainingHits = 5;
        long releaseExpiresAtMs = 0L;
        ArmorStand indicator;
    }

    public WeaponListener(RubyWeaponsPlugin plugin, TrustManager trustManager) {
        this.plugin = plugin;
        this.trustManager = trustManager;
    }

    // --- Fall damage rules ---

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }

        UUID id = player.getUniqueId();
        if (ancientGadaNoFall.remove(id)) {
            event.setCancelled(true);
            return;
        }

        if (isWeapon(player.getInventory().getItemInMainHand(), "Dragon Blade")
                || dragonBladeFlightUsers.contains(id)) {
            event.setCancelled(true);
        }
    }

    // --- Custom per-weapon hit particles & sounds ---

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onWeaponHit(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity target)) {
            return;
        }
        if (target instanceof Player targetPlayer && trustManager.isTrusted(attacker.getUniqueId(), targetPlayer.getUniqueId())) {
            event.setCancelled(true);
            return;
        }

        ItemStack hand = attacker.getInventory().getItemInMainHand();
        String weapon = detectWeapon(hand);
        if (weapon == null) {
            return;
        }

        Location loc = target.getLocation().add(0, 1.0, 0);
        World world = target.getWorld();

        switch (weapon) {
            case "Ruby" -> {
                world.spawnParticle(Particle.CRIMSON_SPORE, loc, 16, 0.4, 0.5, 0.4, 0.04);
                world.playSound(loc, Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.0f, 0.9f);
            }
            case "Frost Scythe" -> {
                world.spawnParticle(Particle.SNOWFLAKE, loc, 18, 0.45, 0.5, 0.45, 0.03);
                world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 0.9f, 1.4f);
            }
            case "Storm Axe" -> {
                world.spawnParticle(Particle.ELECTRIC_SPARK, loc, 16, 0.4, 0.5, 0.4, 0.08);
                world.playSound(loc, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.45f, 1.6f);
            }
            case "Void Dagger" -> {
                spawnXParticles(world, loc, Particle.PORTAL);
                world.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.5f);
            }
            case "Soul Claws" -> {
                world.spawnParticle(Particle.CRIT, loc, 14, 0.35, 0.4, 0.35, 0.15);
                world.playSound(loc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.1f);
            }
            case "XN Blade" -> {
                world.spawnParticle(Particle.END_ROD, loc, 14, 0.35, 0.45, 0.35, 0.05);
                world.playSound(loc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 1.25f);
            }
            case "Dragon Blade" -> {
                world.spawnParticle(Particle.DRAGON_BREATH, loc, 18, 0.45, 0.5, 0.45, 0.04);
                world.playSound(loc, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.45f, 1.4f);
            }
            default -> {
            }
        }
    }

    // --- XN Blade carry-damage interception & release ---

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIncomingDamageForCarry(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        CarryState state = xbladeCarry.get(player.getUniqueId());
        if (state == null) {
            return;
        }

        long now = System.currentTimeMillis();
        if (state.absorbing) {
            event.setCancelled(true);
            state.carriedDamage += event.getFinalDamage();
            updateCarryIndicator(player, state);
            return;
        }

        if (state.remainingHits > 0 && now <= state.releaseExpiresAtMs && state.carriedDamage > 0) {
            double share = state.carriedDamage / state.remainingHits;
            state.carriedDamage -= share;
            state.remainingHits--;
            event.setDamage(event.getDamage() + share);
            updateCarryIndicator(player, state);

            if (state.remainingHits <= 0 || state.carriedDamage <= 0.05) {
                cleanupCarry(player.getUniqueId());
            }
        } else if (now > state.releaseExpiresAtMs) {
            cleanupCarry(player.getUniqueId());
        }
    }

    @EventHandler
    public void onVoidDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID id = player.getUniqueId();
        if (!voidReturnLocations.containsKey(id)) {
            return;
        }

        Location returnLoc = voidReturnLocations.remove(id);
        List<ItemStack> drops = new ArrayList<>(event.getDrops());
        event.getDrops().clear();
        voidSavedDrops.put(id, drops);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            player.spigot().respawn();
            if (returnLoc != null) {
                player.teleport(returnLoc);
            }
            List<ItemStack> saved = voidSavedDrops.remove(id);
            if (saved != null) {
                for (ItemStack item : saved) {
                    if (item != null && item.getType() != Material.AIR) {
                        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
                        overflow.values().forEach(o -> player.getWorld().dropItemNaturally(player.getLocation(), o));
                    }
                }
            }
        }, 2L);
    }

    // --- F (Swap Hand) & Shift+F abilities ---

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandAbility(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getMainHandItem();
        String weapon = detectWeapon(item);
        if (weapon == null) {
            return;
        }

        event.setCancelled(true);
        boolean shift = player.isSneaking();

        switch (weapon) {
            case "Ruby" -> {
                if (!shift) rubyDash(player);
                else rubyShockwave(player);
            }
            case "Frost Scythe" -> {
                if (!shift) frostDash(player);
                else frostIcePrison(player);
            }
            case "Storm Axe" -> {
                if (!shift) stormAxeDrop(player, item);
                else stormPullAndThrow(player);
            }
            case "Void Dagger" -> {
                if (!shift) voidXStrike(player);
                else voidTeleportPrison(player);
            }
            case "Soul Claws" -> {
                if (!shift) soulClawsFlurry(player);
            }
            case "XN Blade" -> {
                if (!shift) xnBladeGoldenHearts(player);
                else xnBladeCarryStance(player);
            }
            case "Dragon Blade" -> {
                if (!shift) dragonBladeFly(player);
                else dragonBladeWrath(player);
            }
            default -> {
            }
        }
    }

    // Ancient Gada air-launch ability (call from your Gada trigger)
    public void useAncientGadaAirAbility(Player player) {
        Location start = player.getLocation();
        double range = 7.0;

        ancientGadaNoFall.add(player.getUniqueId());
        player.setVelocity(player.getLocation().getDirection().multiply(0.9).setY(1.25));

        // Range check only for air ability (7 blocks)
        for (Entity e : player.getWorld().getNearbyEntities(start, range, range, range)) {
            if (e instanceof Player target && !target.equals(player)
                    && !trustManager.isTrusted(player.getUniqueId(), target.getUniqueId())) {
                target.sendMessage(Component.text("Ancient Gada air shockwave hit you!"));
                target.playSound(target.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
            }
        }

        player.playSound(start, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.0f, 1.0f);
        player.sendMessage(Component.text("Ancient Gada air ability activated (7-block range)."));

        Bukkit.getScheduler().runTaskLater(plugin, () -> ancientGadaNoFall.remove(player.getUniqueId()), 140L);
    }

    // 1. Ruby
    private void rubyDash(Player player) {
        player.setVelocity(player.getLocation().getDirection().multiply(1.7).setY(0.45));
        player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.0f, 1.3f);

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || ticks++ > 25) {
                    // Small landing burst + sound
                    Location land = player.getLocation();
                    player.getWorld().spawnParticle(Particle.FLAME, land, 10, 0.35, 0.1, 0.35, 0.02);
                    player.getWorld().playSound(land, Sound.BLOCK_STONE_BREAK, 0.8f, 0.8f);
                    cancel();
                    return;
                }
                // Trail only under player's feet
                Location feet = player.getLocation().clone().add(0, 0.05, 0);
                player.getWorld().spawnParticle(Particle.CRIMSON_SPORE, feet, 6, 0.25, 0.02, 0.25, 0.01);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void rubyShockwave(Player player) {
        Location center = player.getLocation();
        World world = player.getWorld();
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.75f);

        for (int i = 0; i < 36; i++) {
            double angle = (2 * Math.PI * i) / 36;
            Location p = center.clone().add(Math.cos(angle) * 4.0, 0.2, Math.sin(angle) * 4.0);
            world.spawnParticle(Particle.FLAME, p, 3, 0.1, 0.1, 0.1, 0.02);
            world.spawnParticle(Particle.REDSTONE, p, 1);
        }

        for (Entity e : world.getNearbyEntities(center, 4.5, 3.0, 4.5)) {
            if (e instanceof LivingEntity target && !target.equals(player)) {
                if (target instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
                    continue;
                }
                target.damage(6.0, player);
                target.setVelocity(target.getLocation().toVector().subtract(center.toVector()).normalize().multiply(1.1).setY(0.5));
            }
        }
    }

    // 2. Frost Scythe
    private void frostDash(Player player) {
        Location launch = player.getLocation();
        player.getWorld().spawnParticle(Particle.SNOWFLAKE, launch, 25, 0.6, 0.4, 0.6, 0.08);
        player.getWorld().playSound(launch, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 1.5f);
        player.setVelocity(launch.getDirection().multiply(1.65).setY(0.4));

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || ticks++ > 22) {
                    cancel();
                    return;
                }
                Location feet = player.getLocation().clone().add(0, 0.05, 0);
                player.getWorld().spawnParticle(Particle.SNOWFLAKE, feet, 7, 0.25, 0.02, 0.25, 0.01);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void frostIcePrison(Player player) {
        World world = player.getWorld();
        Location base = player.getLocation().clone().add(player.getLocation().getDirection().normalize().multiply(4));
        List<BlockState> saved = new ArrayList<>();

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Block b = world.getBlockAt(base.getBlockX() + dx, base.getBlockY() - 1, base.getBlockZ() + dz);
                saved.add(b.getState());
                b.setType(Material.ICE);

                // Sparse snow layers on top so both ice and snow are visible
                if ((Math.abs(dx) + Math.abs(dz)) % 3 == 0) {
                    Block above = b.getRelative(0, 1, 0);
                    if (above.getType().isAir()) {
                        saved.add(above.getState());
                        above.setType(Material.SNOW);
                    }
                }
            }
        }

        world.playSound(base, Sound.BLOCK_GLASS_PLACE, 1.0f, 0.7f);

        new BukkitRunnable() {
            int seconds = 0;

            @Override
            public void run() {
                if (seconds++ >= 4) {
                    for (int i = saved.size() - 1; i >= 0; i--) {
                        saved.get(i).update(true, false);
                    }
                    cancel();
                    return;
                }

                for (Entity e : world.getNearbyEntities(base, 3.5, 3.0, 3.5)) {
                    if (e instanceof LivingEntity target && !target.equals(player)) {
                        if (target instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
                            continue;
                        }
                        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 9, false, false));
                        target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 9, false, false));
                        target.damage(2.0, player); // 1 heart per second
                        target.playHurtAnimation(0f);
                        world.playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT, 1.0f, 1.0f);
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    // 3. Storm Axe
    private void stormAxeDrop(Player player, ItemStack sourceAxe) {
        LivingEntity target = raycastTarget(player, 18.0);
        if (target == null) {
            return;
        }
        if (target instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
            return;
        }

        Location dropLoc = target.getLocation().add(0, 3.0, 0);
        ItemStack dropped = sourceAxe.clone();
        dropped.setAmount(1);
        player.getWorld().dropItem(dropLoc, dropped).setPickupDelay(40);

        player.getWorld().strikeLightningEffect(target.getLocation());
        player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, target.getLocation().add(0, 1, 0), 25, 0.5, 0.6, 0.5, 0.12);
        player.getWorld().playSound(target.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.0f, 1.1f);
        target.damage(10.0, player); // 5 hearts
    }

    private void stormPullAndThrow(Player player) {
        Location origin = player.getLocation();
        List<LivingEntity> targets = new ArrayList<>();

        for (Entity e : player.getWorld().getNearbyEntities(origin, 7.0, 5.0, 7.0)) {
            if (e instanceof LivingEntity le && !le.equals(player)) {
                if (le instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
                    continue;
                }
                targets.add(le);
                le.setVelocity(new Vector(0, 1.15, 0));
            }
        }

        player.playSound(origin, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1.0f, 1.2f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (LivingEntity target : targets) {
                if (!target.isValid()) continue;
                Vector away = target.getLocation().toVector().subtract(origin.toVector()).normalize();
                if (away.lengthSquared() < 0.01) away = player.getLocation().getDirection();
                target.setVelocity(away.multiply(0.85).setY(0.35));

                player.getWorld().strikeLightningEffect(target.getLocation());
                player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, target.getLocation().add(0, 1, 0), 20, 0.4, 0.5, 0.4, 0.1);
                target.damage(10.0, player); // 5 hearts
            }
        }, 60L); // 3 seconds
    }

    // 4. Void Dagger
    private void voidXStrike(Player player) {
        LivingEntity target = raycastTarget(player, 14.0);
        if (target == null) {
            return;
        }
        if (target instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
            return;
        }

        Location loc = target.getLocation().add(0, 1.0, 0);
        spawnXParticles(player.getWorld(), loc, Particle.PORTAL);
        player.getWorld().playSound(loc, Sound.BLOCK_NOTE_BLOCK_CHIME, 1.0f, 1.9f);
        target.damage(10.0, player); // 5 hearts
    }

    private void voidTeleportPrison(Player player) {
        LivingEntity target = raycastTarget(player, 14.0);
        if (!(target instanceof Player enemy)) {
            return;
        }
        if (trustManager.isTrusted(player.getUniqueId(), enemy.getUniqueId())) {
            return;
        }

        Location previous = enemy.getLocation().clone();
        voidReturnLocations.put(enemy.getUniqueId(), previous);

        Location prison = new Location(enemy.getWorld(), 0.5, -150.0, 0.5);
        enemy.teleport(prison);
        enemy.playSound(prison, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.6f);
        player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.6f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (enemy.isOnline() && voidReturnLocations.remove(enemy.getUniqueId()) != null) {
                enemy.teleport(previous);
                enemy.playSound(previous, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.2f);
            }
        }, 40L); // 2 seconds
    }

    // 5. Soul Claws
    private void soulClawsFlurry(Player player) {
        LivingEntity target = raycastTarget(player, 8.0);
        if (target == null) {
            return;
        }
        if (target instanceof Player tp && trustManager.isTrusted(player.getUniqueId(), tp.getUniqueId())) {
            return;
        }

        double perHitDamage = soulClawsAbilityDamage / 20.0;

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks++ >= 20 || !target.isValid() || target.isDead()) {
                    cancel();
                    return;
                }
                Location loc = target.getLocation().add(0, 1.0, 0);
                target.getWorld().spawnParticle(Particle.CRIT, loc, 8, 0.3, 0.4, 0.3, 0.15);
                target.getWorld().playSound(loc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.8f, 1.2f);
                target.damage(perHitDamage, player);
                target.playHurtAnimation(0f);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // 6. XN Blade
    private void xnBladeGoldenHearts(Player player) {
        player.setAbsorptionAmount(40.0); // 20 golden hearts above hotbar
        player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 0.8f, 1.3f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                player.setAbsorptionAmount(0.0);
            }
        }, 100L); // 5 seconds
    }

    private void xnBladeCarryStance(Player player) {
        UUID id = player.getUniqueId();
        cleanupCarry(id);

        CarryState state = new CarryState();
        state.indicator = spawnCarryIndicator(player, 0.0);
        xbladeCarry.put(id, state);
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.7f, 1.6f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            CarryState current = xbladeCarry.get(id);
            if (current != null) {
                current.absorbing = false;
                current.remainingHits = 5;
                current.releaseExpiresAtMs = System.currentTimeMillis() + 10_000L;
                updateCarryIndicator(player, current);
            }
        }, 100L); // 5s absorb window
    }

    private ArmorStand spawnCarryIndicator(Player player, double dmg) {
        Location loc = player.getLocation().add(0, 2.35, 0);
        ArmorStand stand = player.getWorld().spawn(loc, ArmorStand.class, as -> {
            as.setVisible(false);
            as.setMarker(true);
            as.setGravity(false);
            as.setSmall(true);
            as.setCustomNameVisible(true);
            as.customName(Component.text(String.format("Carry DMG: %.1f ♥", dmg / 2.0)));
        });

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!stand.isValid() || !player.isOnline() || !xbladeCarry.containsKey(player.getUniqueId())) {
                    stand.remove();
                    cancel();
                    return;
                }
                stand.teleport(player.getLocation().add(0, 2.35, 0));
            }
        }.runTaskTimer(plugin, 0L, 1L);

        return stand;
    }

    private void updateCarryIndicator(Player player, CarryState state) {
        if (state.indicator != null && state.indicator.isValid()) {
            state.indicator.customName(Component.text(String.format("Carry DMG: %.1f ♥", state.carriedDamage / 2.0)));
        }
    }

    private void cleanupCarry(UUID id) {
        CarryState removed = xbladeCarry.remove(id);
        if (removed != null && removed.indicator != null && removed.indicator.isValid()) {
            removed.indicator.remove();
        }
    }

    // 7. Dragon Blade
    private void dragonBladeFly(Player player) {
        UUID id = player.getUniqueId();
        dragonBladeFlightUsers.add(id);
        boolean prevAllow = player.getAllowFlight();
        player.setAllowFlight(true);
        player.setFlying(true);
        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.1f);

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || ticks++ >= 60) { // 3 seconds
                    dragonBladeFlightUsers.remove(id);
                    if (player.isOnline()) {
                        player.setFlying(false);
                        player.setAllowFlight(prevAllow);
                    }
                    cancel();
                    return;
                }
                Location feet = player.getLocation().clone().add(0, 0.05, 0);
                player.getWorld().spawnParticle(Particle.DRAGON_BREATH, feet, 8, 0.3, 0.05, 0.3, 0.02);
                player.getWorld().spawnParticle(Particle.PORTAL, feet, 6, 0.25, 0.05, 0.25, 0.01);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void dragonBladeWrath(Player player) {
        Location center = player.getLocation();
        World world = player.getWorld();
        world.playSound(center, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.9f);

        new BukkitRunnable() {
            int seconds = 0;

            @Override
            public void run() {
                if (seconds++ >= 5 || !player.isOnline()) { // 5 seconds
                    cancel();
                    return;
                }
                Location c = player.getLocation();
                for (int i = 0; i < 60; i++) {
                    double ox = (Math.random() * 5.0) - 2.5;
                    double oz = (Math.random() * 5.0) - 2.5;
                    world.spawnParticle(Particle.DRAGON_BREATH, c.clone().add(ox, 0.4, oz), 2, 0.15, 0.25, 0.15, 0.02);
                }

                for (Entity e : world.getNearbyEntities(c, 2.5, 2.5, 2.5)) {
                    if (e instanceof Player target && !target.equals(player)) {
                        if (trustManager.isTrusted(player.getUniqueId(), target.getUniqueId())) {
                            continue;
                        }
                        target.damage(3.0, player); // 1.5 hearts/sec
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    // --- Helpers ---

    private LivingEntity raycastTarget(Player player, double maxDistance) {
        RayTraceResult res = player.getWorld().rayTraceEntities(
                player.getEyeLocation(),
                player.getEyeLocation().getDirection(),
                maxDistance,
                0.6,
                e -> e instanceof LivingEntity && !e.equals(player)
        );
        return res != null && res.getHitEntity() instanceof LivingEntity le ? le : null;
    }

    private void spawnXParticles(World world, Location center, Particle particle) {
        for (double t = -0.8; t <= 0.8; t += 0.2) {
            world.spawnParticle(particle, center.clone().add(t, t, 0), 1, 0, 0, 0, 0);
            world.spawnParticle(particle, center.clone().add(t, -t, 0), 1, 0, 0, 0, 0);
        }
    }

    private boolean isWeapon(ItemStack item, String name) {
        return name.equals(detectWeapon(item));
    }

    private String detectWeapon(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (!meta.hasDisplayName()) {
            return null;
        }
        String plain = meta.getDisplayName().replaceAll("§[0-9a-fk-orx]", "");
        if (plain.contains("Ruby")) return "Ruby";
        if (plain.contains("Frost Scythe")) return "Frost Scythe";
        if (plain.contains("Storm Axe")) return "Storm Axe";
        if (plain.contains("Void Dagger")) return "Void Dagger";
        if (plain.contains("Soul Claws")) return "Soul Claws";
        if (plain.contains("XN Blade")) return "XN Blade";
        if (plain.contains("Dragon Blade")) return "Dragon Blade";
        return null;
    }

    @EventHandler
    public void onInteractFallback(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() == Action.LEFT_CLICK_AIR || event.getAction() == Action.LEFT_CLICK_BLOCK) {
            // Keep standard swings clean; F/Shift+F handled in PlayerSwapHandItemsEvent
        }
    }

    public void setSoulClawsAbilityDamage(double halfHearts) {
        this.soulClawsAbilityDamage = halfHearts;
    }
}
