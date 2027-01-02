package com.xntr.rubyweapons;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class GuiCommand implements CommandExecutor, TabCompleter {

    public static final String MAIN_MENU_TITLE = "§4§lXweapons §8- §7Main Menu";
    public static final String WEAPONS_MENU_TITLE = "§4§lXweapons §8- §7Weapons";

    private final RubyWeaponsPlugin plugin;

    public GuiCommand(RubyWeaponsPlugin plugin) {
        this.plugin = plugin;
    }

    public void openMainMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, MAIN_MENU_TITLE);

        ItemStack weaponsBtn = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = weaponsBtn.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§c§lCustom Weapons");
            meta.setLore(List.of("§7Click to view & claim all configured weapons."));
            weaponsBtn.setItemMeta(meta);
        }
        inv.setItem(11, weaponsBtn);

        ItemStack reloadBtn = new ItemStack(Material.COMPARATOR);
        ItemMeta reloadMeta = reloadBtn.getItemMeta();
        if (reloadMeta != null) {
            reloadMeta.setDisplayName("§e§lReload Config");
            reloadMeta.setLore(List.of("§7Reload config.yml values live."));
            reloadBtn.setItemMeta(reloadMeta);
        }
        inv.setItem(15, reloadBtn);

        player.openInventory(inv);
    }

    public void openWeaponsMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, WEAPONS_MENU_TITLE);

        int slot = 10;
        ConfigurationSection weaponsSec = plugin.getConfig().getConfigurationSection("weapons");
        if (weaponsSec != null) {
            for (String weaponId : weaponsSec.getKeys(false)) {
                if (slot >= 17) break;
                ConfigurationSection sec = weaponsSec.getConfigurationSection(weaponId);
                if (sec != null && !sec.getBoolean("enabled", true)) continue;

                ItemStack weaponItem = GiveWeaponCommand.createWeapon(plugin, weaponId);
                inv.setItem(slot++, weaponItem);
            }
        }

        ConfigurationSection gadaSec = plugin.getConfig().getConfigurationSection("ancient-gada");
        if (slot < 17 && (gadaSec == null || gadaSec.getBoolean("enabled", true))) {
            inv.setItem(slot++, GiveWeaponCommand.createWeapon(plugin, "ancient_gada"));
        }

        ItemStack backBtn = new ItemStack(Material.ARROW);
        ItemMeta backMeta = backBtn.getItemMeta();
        if (backMeta != null) {
            backMeta.setDisplayName("§7Back");
            backBtn.setItemMeta(backMeta);
        }
        inv.setItem(22, backBtn);

        player.openInventory(inv);
    }

    private Set<String> getAllWeaponKeys() {
        Set<String> keys = new LinkedHashSet<>();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("weapons");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                keys.add(key.toLowerCase());
            }
        }
        if (plugin.getConfig().isConfigurationSection("ancient-gada")) {
            keys.add("ancient_gada");
        }
        return keys;
    }

    private String resolveConfigRoot(String weapon) {
        if (weapon.equalsIgnoreCase("ancient_gada") && !plugin.getConfig().isConfigurationSection("weapons.ancient_gada")) {
            return "ancient-gada";
        }
        return "weapons." + weapon.toLowerCase();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String noPerm = plugin.getConfig().getString("settings.messages.no-permission", "&cNo permission.").replace('&', '§');
        if (!sender.hasPermission("server.admin")) {
            sender.sendMessage(noPerm);
            return true;
        }

        if (args.length == 0) {
            if (sender instanceof Player player) {
                openMainMenu(player);
            } else {
                sender.sendMessage("Usage: /xw <gui|reload|list|set>");
            }
            return true;
        }

        String sub = args[0].toLowerCase();

        if (sub.equals("gui")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Players only.");
                return true;
            }
            openMainMenu(player);
            return true;
        }

        if (sub.equals("reload")) {
            plugin.reloadConfig();
            String msg = plugin.getConfig().getString("settings.messages.reloaded", "&aXweapons config reloaded.").replace('&', '§');
            sender.sendMessage(msg);
            return true;
        }

        if (sub.equals("list")) {
            Set<String> keys = getAllWeaponKeys();
            sender.sendMessage("§eWeapons: §f" + (keys.isEmpty() ? "none" : String.join(", ", keys)));
            return true;
        }

        if (sub.equals("set")) {
            if (args.length < 4) {
                sender.sendMessage("§eUsage: /xw set <weapon> <path> <value>");
                return true;
            }
            String weapon = args[1].toLowerCase();
            String subPath = args[2];
            String path = resolveConfigRoot(weapon) + "." + subPath;
            if (!plugin.getConfig().contains(path)) {
                sender.sendMessage("§cPath not found: " + path);
                return true;
            }
            Object parsed = parseValue(subPath, args[3]);
            plugin.getConfig().set(path, parsed);
            plugin.saveConfig();
            sender.sendMessage("§aUpdated §f" + path + " §ato §e" + parsed);
            return true;
        }

        sender.sendMessage("§eUsage: /xw <gui|reload|list|set>");
        return true;
    }

    private Object parseValue(String path, String raw) {
        if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(raw);
        }
        try {
            if (raw.contains(".")) return Double.parseDouble(raw);
            return Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            if (path.equalsIgnoreCase("item-model") || path.endsWith(".item-model")) {
                return raw.trim().toLowerCase();
            }
            return raw.toUpperCase();
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("server.admin")) return Collections.emptyList();

        if (args.length == 1) {
            List<String> subs = List.of("gui", "reload", "list", "set");
            String prefix = args[0].toLowerCase();
            return subs.stream().filter(s -> s.startsWith(prefix)).toList();
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            String prefix = args[1].toLowerCase();
            return getAllWeaponKeys().stream().filter(k -> k.startsWith(prefix)).toList();
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
            List<String> paths = List.of(
                    "enabled",
                    "item-model",
                    "ability.enabled",
                    "ability.type",
                    "ability.damage",
                    "ability.range",
                    "ability.cooldown",
                    "slam.cooldown-seconds",
                    "slam.damage-hearts",
                    "slam.radius",
                    "freeze.cooldown-seconds",
                    "freeze.duration-seconds",
                    "dash.enabled",
                    "dash.speed",
                    "dash.cooldown",
                    "dash.damage-on-hit"
            );
            String prefix = args[2].toLowerCase();
            return paths.stream().filter(p -> p.startsWith(prefix)).toList();
        }

        return Collections.emptyList();
    }
}
