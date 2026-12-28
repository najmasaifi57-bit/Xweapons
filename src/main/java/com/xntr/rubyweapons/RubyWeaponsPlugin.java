package com.xntr.rubyweapons;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public class RubyWeaponsPlugin extends JavaPlugin {

    private CooldownManager cooldownManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.cooldownManager = new CooldownManager(this);

        PluginCommand giveCmd = getCommand("giveweapon");
        if (giveCmd != null) {
            GiveWeaponCommand giveExecutor = new GiveWeaponCommand(this);
            giveCmd.setExecutor(giveExecutor);
            giveCmd.setTabCompleter(giveExecutor);
        }

        PluginCommand xwCmd = getCommand("xw");
        if (xwCmd != null) {
            GuiCommand guiCommand = new GuiCommand(this);
            xwCmd.setExecutor(guiCommand);
            xwCmd.setTabCompleter(guiCommand);
            getServer().getPluginManager().registerEvents(new GuiListener(this, guiCommand), this);
        }

        getServer().getPluginManager().registerEvents(new WeaponListener(this, cooldownManager), this);
    }

    @Override
    public void onDisable() {
        if (cooldownManager != null) {
            cooldownManager.clearAll();
        }
    }

    public CooldownManager getCooldownManager() {
        return cooldownManager;
    }

    public ItemStack createWeaponItem(String weaponId) {
        ConfigurationSection section = getConfig().getConfigurationSection("weapons." + weaponId);
        if (section == null) {
            return null;
        }

        String materialName = section.getString("material", "NETHERITE_SWORD");
        Material material = Material.matchMaterial(materialName);
        if (material == null) {
            material = Material.NETHERITE_SWORD;
        }

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        String name = section.getString("name");
        if (name != null) {
            meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', name));
        }

        List<String> lore = section.getStringList("lore");
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream()
                    .map(line -> ChatColor.translateAlternateColorCodes('&', line))
                    .toList());
        }

        int cmd = section.getInt("custom-model-data", 0);
        if (cmd > 0) {
            CustomModelDataComponent cmdComp = meta.getCustomModelDataComponent();
            cmdComp.setFloats(List.of((float) cmd));
            meta.setCustomModelDataComponent(cmdComp);
        }

        NamespacedKey weaponKey = new NamespacedKey("rubyweapons", "weapon_id");
        meta.getPersistentDataContainer().set(weaponKey, PersistentDataType.STRING, weaponId);

        item.setItemMeta(meta);
        return item;
    }
}
