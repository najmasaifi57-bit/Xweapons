package com.xntr.rubyweapons;

import org.bukkit.plugin.java.JavaPlugin;

public class RubyWeaponsPlugin extends JavaPlugin {

    private CooldownManager cooldownManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.cooldownManager = new CooldownManager(this);

        if (getCommand("giveweapon") != null) {
            getCommand("giveweapon").setExecutor(new GiveWeaponCommand(this));
        }

        GuiCommand guiCommand = new GuiCommand(this);
        if (getCommand("xw") != null) {
            getCommand("xw").setExecutor(guiCommand);
        }

        getServer().getPluginManager().registerEvents(new WeaponListener(this, cooldownManager), this);
        getServer().getPluginManager().registerEvents(new GuiListener(this, guiCommand), this);
    }

    @Override
    public void onDisable() {
        if (cooldownManager != null) {
            cooldownManager.clearAll();
        }
    }
}
