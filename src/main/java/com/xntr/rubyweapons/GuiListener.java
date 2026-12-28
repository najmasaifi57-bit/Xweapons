package com.xntr.rubyweapons;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

public class GuiListener implements Listener {

    private final RubyWeaponsPlugin plugin;
    private final GuiCommand guiCommand;

    public GuiListener(RubyWeaponsPlugin plugin, GuiCommand guiCommand) {
        this.plugin = plugin;
        this.guiCommand = guiCommand;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        String title = event.getView().getTitle();
        boolean preventTheft = plugin.getConfig().getBoolean("settings.prevent-gui-theft", true);

        if (title.equals(GuiCommand.MAIN_MENU_TITLE)) {
            if (preventTheft) event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || clicked.getType() == Material.AIR) return;

            if (clicked.getType() == Material.NETHERITE_SWORD) {
                guiCommand.openWeaponsMenu(player);
            } else if (clicked.getType() == Material.COMPARATOR) {
                plugin.reloadConfig();
                String msg = plugin.getConfig()
                        .getString("settings.messages.reloaded", "&aXweapons config reloaded.")
                        .replace('&', '§');
                player.sendMessage(msg);
                guiCommand.openMainMenu(player);
            }
            return;
        }

        if (title.equals(GuiCommand.WEAPONS_MENU_TITLE)) {
            if (preventTheft) event.setCancelled(true);
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || clicked.getType() == Material.AIR) return;

            if (clicked.getType() == Material.ARROW) {
                guiCommand.openMainMenu(player);
                return;
            }

            if (!clicked.hasItemMeta()) return;
            ItemMeta meta = clicked.getItemMeta();
            NamespacedKey key = new NamespacedKey(plugin, "weapon_id");
            String weaponId = meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
            if (weaponId == null) return;

            player.getInventory().addItem(GiveWeaponCommand.createWeapon(plugin, weaponId));
            String displayName = meta.hasDisplayName() ? meta.getDisplayName() : weaponId;
            String template = plugin.getConfig()
                    .getString("settings.messages.claimed", "&aClaimed %weapon%.")
                    .replace('&', '§')
                    .replace("%weapon%", displayName);
            player.sendMessage(template);
        }
    }
}
