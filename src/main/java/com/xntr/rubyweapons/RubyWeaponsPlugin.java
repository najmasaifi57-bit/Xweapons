package com.xntr.rubyweapons;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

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
}
