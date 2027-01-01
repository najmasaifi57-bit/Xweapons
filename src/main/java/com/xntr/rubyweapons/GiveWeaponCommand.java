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

        Material material = Material.NETHERITE_SWORD;
        String name = "§c§lRuby Blade";
        List<String> lore = List.of(
                "§7Forged from ancient ruby energy.",
                "§eRight-Click §7to use ability."
        );
        int cmd = 0;
        String itemModelStr = null;

        if (sec != null) {
            String matName = sec.getString("material", "NETHERITE_SWORD").toUpperCase();
            try {
                material = Material.valueOf(matName);
            } catch (IllegalArgumentException ignored) {
                material = Material.NETHERITE_SWORD;
            }

            name = sec.getString("name", "&c&l" + id).replace('&', '§');
            cmd = sec.getInt("custom-model-data", 0);
            itemModelStr = sec.getString("item-model", null);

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

            if (itemModelStr != null && !itemModelStr.isBlank()) {
                NamespacedKey modelKey = NamespacedKey.fromString(itemModelStr.trim().toLowerCase());
                if (modelKey != null) {
                    meta.setItemModel(modelKey);
                }
            }

            if (cmd > 0) {
                CustomModelDataComponent cmdComp = meta.getCustomModelDataComponent();
                cmdComp.setFloats(List.of((float) cmd));
                meta.setCustomModelDataComponent(cmdComp);
            }

            NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
            meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static ItemStack createRubyBlade(RubyWeaponsPlugin plugin) {
        return createWeapon(plugin, "ruby_blade");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String noPerm = plugin.getConfig().getString("settings.messages.no-permission", "&cNo permission.").replace('&', '§');
        if (!sender.hasPermission("server.admin")) {
            sender.sendMessage(noPerm);
            return true;
        }

        ConfigurationSection weaponsSec = plugin.getConfig().getConfigurationSection("weapons");
        Set<String> available = weaponsSec != null ? weaponsSec.getKeys(false) : Set.of("ruby_blade");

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
            ConfigurationSection weaponsSec = plugin.getConfig().getConfigurationSection("weapons");
            if (weaponsSec == null) return Collections.emptyList();
            String prefix = args[1].toLowerCase();
            List<String> matches = new ArrayList<>();
            for (String key : weaponsSec.getKeys(false)) {
                if (key.toLowerCase().startsWith(prefix)) {
                    matches.add(key);
                }
            }
            return matches;
        }
        return Collections.emptyList();
    }
}
