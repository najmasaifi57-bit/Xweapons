package com.xntr.rubyweapons;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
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
    public void onInventoryDrag(InventoryDragEvent event) {
        String title = event.getView().getTitle();
        if (title.equals(GuiCommand.MAIN_MENU_TITLE) || title.equals(GuiCommand.WEAPONS_MENU_TITLE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        String title = event.getView().getTitle();
        boolean isMain = title.equals(GuiCommand.MAIN_MENU_TITLE);
        boolean isWeapons = title.equals(GuiCommand.WEAPONS_MENU_TITLE);
        if (!isMain && !isWeapons) return;

        boolean preventTheft = plugin.getConfig().getBoolean("settings.prevent-gui-theft", true);
        boolean clickedTop = event.getClickedInventory() != null
                && event.getClickedInventory().equals(event.getView().getTopInventory());

        if (preventTheft || clickedTop) {
            event.setCancelled(true);
        }
        if (!clickedTop) return;

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) return;

        if (isMain) {
            if (clicked.getType() == Material.NETHERITE_SWORD) {
                guiCommand.openWeaponsMenu(player);
            } else if (clicked.getType() == Material.COMPARATOR) {
                plugin.reloadConfig();
                if (plugin.getWeaponListener() != null) {
                    plugin.getWeaponListener().startAncientGadaWarningTask();
                }
                String msg = plugin.getConfig()
                        .getString("settings.messages.reloaded", "&aXweapons config reloaded.")
                        .replace('&', '§');
                player.sendMessage(msg);
                guiCommand.openMainMenu(player);
            }
            return;
        }

        if (clicked.getType() == Material.ARROW) {
            guiCommand.openMainMenu(player);
            return;
        }

        if (!clicked.hasItemMeta()) return;
        ItemMeta meta = clicked.getItemMeta();

        NamespacedKey idKey = new NamespacedKey(plugin, "weapon_id");
        String weaponId = meta.getPersistentDataContainer().get(idKey, PersistentDataType.STRING);

        if (weaponId == null) {
            NamespacedKey gadaKey = new NamespacedKey(plugin, "ancient_gada");
            Byte gadaFlag = meta.getPersistentDataContainer().get(gadaKey, PersistentDataType.BYTE);
            if (gadaFlag != null && gadaFlag == 1) {
                weaponId = "ancient_gada";
            }
        }

        if (weaponId == null) {
            NamespacedKey drillerKey = new NamespacedKey(plugin, "driller_pickaxe");
            Byte drillerFlag = meta.getPersistentDataContainer().get(drillerKey, PersistentDataType.BYTE);
            if (drillerFlag != null && drillerFlag == 1) {
                weaponId = "driller";
            }
        }

        if (weaponId == null) return;

        String normalizedId = weaponId.toLowerCase();
        ItemStack given;
        if ("driller".equals(normalizedId) && plugin.getWeaponListener() != null) {
            given = plugin.getWeaponListener().createDriller();
        } else if ("ancient_gada".equals(normalizedId) && plugin.getWeaponListener() != null) {
            given = plugin.getWeaponListener().createAncientGada();
        } else {
            given = GiveWeaponCommand.createWeapon(plugin, normalizedId);
        }
        if (given == null) return;

        player.getInventory().addItem(given);

        String displayName = meta.hasDisplayName()
                ? meta.getDisplayName()
                : (given.hasItemMeta() && given.getItemMeta().hasDisplayName()
                        ? given.getItemMeta().getDisplayName()
                        : normalizedId);

        String template = plugin.getConfig()
                .getString("settings.messages.claimed", "&aClaimed %weapon%.")
                .replace('&', '§')
                .replace("%weapon%", displayName);
        player.sendMessage(template);
    }
}
