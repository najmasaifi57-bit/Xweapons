package com.xntr.rubyweapons;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public class RubyWeaponsPlugin extends JavaPlugin {

    public static final NamespacedKey WEAPON_ID_KEY = new NamespacedKey("rubyweapons", "weapon_id");

    private CooldownManager cooldownManager;
    private TrustManager trustManager;
    private WeaponListener weaponListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.cooldownManager = new CooldownManager(this);
        this.trustManager = new TrustManager();
        this.weaponListener = new WeaponListener(this, cooldownManager, trustManager);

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

        PluginCommand trustCmd = getCommand("trust");
        if (trustCmd != null) {
            trustCmd.setExecutor(this::handleTrustCommand);
        }

        PluginCommand untrustCmd = getCommand("untrust");
        if (untrustCmd != null) {
            untrustCmd.setExecutor(this::handleUntrustCommand);
        }

        getServer().getPluginManager().registerEvents(this.weaponListener, this);
        this.weaponListener.startAncientGadaWarningTask();
    }

    @Override
    public void onDisable() {
        if (weaponListener != null) {
            weaponListener.stopAncientGadaTask();
            weaponListener.restoreAllTempBlocks();
            weaponListener.cleanupAllIndicators();
        }
        if (cooldownManager != null) {
            cooldownManager.clearAll();
        }
    }

    private boolean handleTrustCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this command.");
            return true;
        }
        if (args.length != 1) {
            player.sendMessage(ChatColor.RED + "Usage: /trust <playername>");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            player.sendMessage(ChatColor.RED + "Player not found.");
            return true;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "You cannot trust yourself.");
            return true;
        }
        trustManager.trust(player.getUniqueId(), target.getUniqueId());
        player.sendMessage(ChatColor.GREEN + "Trusted " + target.getName() + ". Your weapon abilities will not affect them.");
        return true;
    }

    private boolean handleUntrustCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can use this command.");
            return true;
        }
        if (args.length != 1) {
            player.sendMessage(ChatColor.RED + "Usage: /untrust <playername>");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            player.sendMessage(ChatColor.RED + "Player not found.");
            return true;
        }
        trustManager.untrust(player.getUniqueId(), target.getUniqueId());
        player.sendMessage(ChatColor.YELLOW + "Removed trust for " + target.getName() + ".");
        return true;
    }

    public CooldownManager getCooldownManager() {
        return cooldownManager;
    }

    public TrustManager getTrustManager() {
        return trustManager;
    }

    public WeaponListener getWeaponListener() {
        return weaponListener;
    }

    public ItemStack createWeaponItem(String weaponId) {
        if ("ancient_gada".equalsIgnoreCase(weaponId) && weaponListener != null) {
            return weaponListener.createAncientGada();
        }
        if ("driller".equalsIgnoreCase(weaponId) && weaponListener != null) {
            return weaponListener.createDriller();
        }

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

        meta.getPersistentDataContainer().set(WEAPON_ID_KEY, PersistentDataType.STRING, weaponId);

        item.setItemMeta(meta);
        return item;
    }
}
