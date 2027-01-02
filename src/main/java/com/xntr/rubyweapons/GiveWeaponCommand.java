package com.xntr.rubyweapons;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class GiveWeaponCommand implements CommandExecutor, TabCompleter {

    private final RubyWeaponsPlugin plugin;

    public GiveWeaponCommand(RubyWeaponsPlugin plugin) {
        this.plugin = plugin;
    }

    public static ItemStack createWeapon(RubyWeaponsPlugin plugin, String weaponId) {
        String id = weaponId.toLowerCase();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + id);
        if (sec == null && id.equals("ancient_gada")) {
            sec = plugin.getConfig().getConfigurationSection("ancient-gada");
        }
        if (sec == null && id.equals("driller")) {
            sec = plugin.getConfig().getConfigurationSection("driller");
        }

        Material material = Material.NETHERITE_SWORD;
        String name = "§c§lRuby Blade";
        List<String> lore = List.of(
                "§7Forged from ancient ruby energy.",
                "§eRight-Click §7to use ability."
        );
        int cmd = 0;
        String itemModelStr = null;

        if (id.equals("ancient_gada")) {
            material = Material.MACE;
            name = "§6§lAncient Gada";
            lore = List.of(
                    "§7Hanuman Ji ki divya Gada.",
                    "§6[F] Sky Slam §8• §f5.0 Hearts",
                    "§6[SHIFT+F] Stun Lock §8• §f3s Freeze"
            );
            itemModelStr = "minecraft:ancient_gada";
        } else if (id.equals("driller")) {
            material = Material.NETHERITE_PICKAXE;
            name = "§6§lDriller";
            lore = List.of(
                    "§7Instant 3x3 mining pickaxe.",
                    "§7No active ability.",
                    "§a+$2/block §7+ rarity multiplier."
            );
            itemModelStr = null;
        }

        if (sec != null) {
            String matName = sec.getString("material", material.name()).toUpperCase();
            try {
                material = Material.valueOf(matName);
            } catch (IllegalArgumentException ignored) {
                // keep default material
            }

            name = sec.getString("name", name).replace('&', '§');
            cmd = sec.getInt("custom-model-data", 0);
            if (!id.equals("driller")) {
                itemModelStr = sec.getString("item-model", itemModelStr);
            }

            List<String> rawLore = sec.getStringList("lore");
            if (!rawLore.isEmpty()) {
                List<String> colored = new ArrayList<>(rawLore.size());
                for (String line : rawLore) {
                    colored.add(line.replace('&', '§'));
                }
                lore = colored;
            }
        }

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);

            if (!id.equals("driller") && itemModelStr != null && !itemModelStr.isBlank()) {
                NamespacedKey modelKey = NamespacedKey.fromString(
                        itemModelStr.contains(":") ? itemModelStr.trim().toLowerCase() : "minecraft:" + itemModelStr.trim().toLowerCase()
                );
                if (modelKey != null) {
                    try {
                        meta.setItemModel(modelKey);
                    } catch (NoSuchMethodError ignored) {
                        // Older API fallback
                    }
                }
            }

            if (!id.equals("driller") && cmd > 0) {
                CustomModelDataComponent cmdComp = meta.getCustomModelDataComponent();
                cmdComp.setFloats(List.of((float) cmd));
                meta.setCustomModelDataComponent(cmdComp);
            }

            NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
            meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);

            if (id.equals("ancient_gada")) {
                NamespacedKey gadaKey = new NamespacedKey(plugin, "ancient_gada");
                meta.getPersistentDataContainer().set(gadaKey, PersistentDataType.BYTE, (byte) 1);
            } else if (id.equals("driller")) {
                NamespacedKey drillerKey = new NamespacedKey(plugin, "driller_pickaxe");
                meta.getPersistentDataContainer().set(drillerKey, PersistentDataType.BYTE, (byte) 1);
            }

            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static ItemStack createRubyBlade(RubyWeaponsPlugin plugin) {
        return createWeapon(plugin, "ruby_blade");
    }

    private Set<String> getAvailableWeapons() {
        Set<String> available = new LinkedHashSet<>();
        ConfigurationSection weaponsSec = plugin.getConfig().getConfigurationSection("weapons");
        if (weaponsSec != null) {
            for (String key : weaponsSec.getKeys(false)) {
                available.add(key.toLowerCase());
            }
        }
        if (plugin.getConfig().isConfigurationSection("ancient-gada")) {
            available.add("ancient_gada");
        }
        if (plugin.getConfig().isConfigurationSection("driller")) {
            available.add("driller");
        }
        if (available.isEmpty()) {
            available.add("ruby_blade");
        }
        return available;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String noPerm = plugin.getConfig().getString("settings.messages.no-permission", "&cNo permission.").replace('&', '§');
        if (!sender.hasPermission("server.admin")) {
            sender.sendMessage(noPerm);
            return true;
        }

        Set<String> available = getAvailableWeapons();

        if (args.length < 2) {
            sender.sendMessage("§eUsage: /giveweapon <player> <" + String.join("|", available) + ">");
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage("§cPlayer not found.");
            return true;
        }

        String weaponId = args[1].toLowerCase();
        if (!available.contains(weaponId)) {
            sender.sendMessage("§cUnknown weapon: " + args[1] + " §7(" + String.join(", ", available) + ")");
            return true;
        }

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons." + weaponId);
        if (sec == null && weaponId.equals("ancient_gada")) {
            sec = plugin.getConfig().getConfigurationSection("ancient-gada");
        }
        if (sec == null && weaponId.equals("driller")) {
            sec = plugin.getConfig().getConfigurationSection("driller");
        }
        if (sec != null && !sec.getBoolean("enabled", true)) {
            sender.sendMessage("§cWeapon disabled in config: " + weaponId);
            return true;
        }

        target.getInventory().addItem(createWeapon(plugin, weaponId));
        String display = sec != null ? sec.getString("name", weaponId).replace('&', '§') : weaponId;
        sender.sendMessage("§aGave " + display + " §ato " + target.getName());
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("server.admin")) return Collections.emptyList();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase();
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase().startsWith(prefix)) {
                    names.add(p.getName());
                }
            }
            return names;
        }
        if (args.length == 2) {
            String prefix = args[1].toLowerCase();
            List<String> matches = new ArrayList<>();
            for (String key : getAvailableWeapons()) {
                if (key.toLowerCase().startsWith(prefix)) {
                    matches.add(key);
                }
            }
            return matches;
        }
        return Collections.emptyList();
    }
}
