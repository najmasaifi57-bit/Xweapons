package com.xntr.rubyweapons;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

public class GuiCommand implements CommandExecutor {

    public static final String MAIN_GUI_TITLE = ChatColor.DARK_RED + "XWeapons Menu";
    public static final String WEAPONS_GUI_TITLE = ChatColor.RED + "All Weapons";

    private final RubyWeaponsPlugin plugin;

    public GuiCommand(RubyWeaponsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(color("&cOnly players can use this command."));
            return true;
        }

        if (args.length == 0 || !args[0].equalsIgnoreCase("gui")) {
            player.sendMessage(color("&cUsage: /xw gui"));
            return true;
        }

        openMainGui(player);
        return true;
    }

    public void openMainGui(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, MAIN_GUI_TITLE);

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta paneMeta = pane.getItemMeta();
        if (paneMeta != null) {
            paneMeta.setDisplayName(" ");
            pane.setItemMeta(paneMeta);
        }
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }

        ItemStack rubyIcon = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = rubyIcon.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color("&c&lRuby Blade"));
            meta.setLore(List.of(
                    color("&7Click to view all weapons"),
                    color("&e▶ Open Weapons GUI")
            ));
            rubyIcon.setItemMeta(meta);
        }

        inv.setItem(13, rubyIcon);
        player.openInventory(inv);
    }

    public void openWeaponsGui(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, WEAPONS_GUI_TITLE);

        ItemStack pane = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta paneMeta = pane.getItemMeta();
        if (paneMeta != null) {
            paneMeta.setDisplayName(" ");
            pane.setItemMeta(paneMeta);
        }
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }

        inv.setItem(10, createRubyBlade());

        ItemStack back = new ItemStack(Material.ARROW);
        ItemMeta backMeta = back.getItemMeta();
        if (backMeta != null) {
            backMeta.setDisplayName(color("&7← Back"));
            back.setItemMeta(backMeta);
        }
        inv.setItem(22, back);

        player.openInventory(inv);
    }

    public ItemStack createRubyBlade() {
        int cmd = plugin.getConfig().getInt("ruby-blade.cmd", 1001);
        String name = plugin.getConfig().getString("ruby-blade.name", "&c&lRuby Blade");
        double cdF = plugin.getConfig().getDouble("ruby-blade.cooldown-f", 6.0);
        double cdSf = plugin.getConfig().getDouble("ruby-blade.cooldown-sf", 12.0);

        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = sword.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(name));
            meta.setCustomModelData(cmd);
            meta.setLore(List.of(
                    color("&7Custom Weapon"),
                    color("&b&lCRIMSON DASH &7(" + cdF + "s · [F])"),
                    color("&7Dash forward ~15m & slice enemies."),
                    "",
                    color("&c&lBLOOD BURST &7(" + cdSf + "s · [Shift + F])"),
                    color("&75m shockwave ring + knockback."),
                    "",
                    color("&aClick to claim in inventory")
            ));
            sword.setItemMeta(meta);
        }
        return sword;
    }

    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }
}
