package pl.sula008.pCore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.lang.reflect.Method;
import java.util.Locale;

public class TabManager {

    private final pCore core;
    private File configFile;
    private FileConfiguration config;

    private long refreshTicks = 40L;
    private String header = "";
    private String footer = "";
    private BukkitTask refreshTask;

    public TabManager(pCore core) {
        this.core = core;
        reload();
    }

    public void reload() {
        configFile = new File(core.getDataFolder(), "config-tab.yml");
        if (!configFile.exists()) {
            core.saveResource("config-tab.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);

        refreshTicks = Math.max(20L, config.getLong("settings.refresh-ticks", 40L));
        header = config.getString("settings.header", "");
        footer = config.getString("settings.footer", "");

        restartRefreshTask();
        refreshAllOnline();
    }

    private void restartRefreshTask() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        if (core.isEnabled()) {
            refreshTask = Bukkit.getScheduler().runTaskTimer(core, this::refreshAllOnline, refreshTicks, refreshTicks);
        }
    }

    public void shutdown() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
    }

    public void applyTab(Player p, pCore.PlayerData data) {
        if (p == null || !p.isOnline()) return;

        int lvl = (data != null) ? data.lvl : 1;
        double xp = (data != null) ? data.xp : 0.0;
        String pfx = (data != null && data.prefix != null) ? data.prefix : "";

        // Format gracza na liscie (z config-lvl.yml)
        String rawFormat = resolvePlayerFormat(p);
        String formatWithPrefix = applyPrefix(rawFormat, pfx);
        p.setPlayerListName(color(applyPlaceholders(p, formatWithPrefix, lvl, xp, pfx)));

        // Header i Footer
        String coloredHeader = color(applyPlaceholders(p, header, lvl, xp, pfx).replace("\\n", "\n"));
        String coloredFooter = color(applyPlaceholders(p, footer, lvl, xp, pfx).replace("\\n", "\n"));
        p.setPlayerListHeaderFooter(coloredHeader, coloredFooter);
    }

    public void refreshAllOnline() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            applyTab(p, core.getCache().get(p.getUniqueId()));
        }
    }

    private String resolvePlayerFormat(Player p) {
        FileConfiguration lvlCfg = (core.getLvlManager() != null) ? core.getLvlManager().getLvlConfig() : null;
        ConfigurationSection formats = (lvlCfg != null)
                ? lvlCfg.getConfigurationSection("settings.tab-formats")
                : null;

        if (formats == null && config != null) {
            formats = config.getConfigurationSection("settings.tab-formats");
        }

        String rawFormat = "&7[&a{LEVEL}&7] &f{PLAYER}";
        if (formats != null) {
            for (String key : formats.getKeys(false)) {
                String perm = formats.getString(key + ".permission");
                if ("none".equalsIgnoreCase(perm) || (perm != null && p.hasPermission(perm))) {
                    String candidate = formats.getString(key + ".format");
                    if (candidate != null) {
                        rawFormat = candidate;
                    }
                    break;
                }
            }
        }
        return rawFormat;
    }

    private String applyPlaceholders(Player p, String template, int lvl, double xp, String pfx) {
        String out = replacePlaceholders(template, p, lvl, xp, pfx);
        if (out.isEmpty() || p == null) return out;

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                Class<?> papiClass = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                Method setPlaceholders = papiClass.getMethod("setPlaceholders", Player.class, String.class);
                Object result = setPlaceholders.invoke(null, p, out);
                if (result instanceof String s) {
                    out = s;
                }
            } catch (ReflectiveOperationException ex) {
                core.getLogger().fine("Nie udalo sie przetworzyc PlaceholderAPI dla " + p.getName() + ": " + ex.getMessage());
            }
        }
        return out;
    }

    private String replacePlaceholders(String template, Player p, int lvl, double xp, String pfx) {
        if (template == null) return "";
        String money = "0";
        if (core.getEcon() != null) {
            money = String.format(Locale.US, "%.0f", core.getEcon().getBalance(p));
        }
        return template
                .replace("{LEVEL}", String.valueOf(lvl))
                .replace("%lvl%", String.valueOf(lvl))
                .replace("{XP}", String.format(Locale.US, "%.1f", xp))
                .replace("{PING}", String.valueOf(Math.max(0, p.getPing())))
                .replace("{PLAYER}", p.getName())
                .replace("%player%", p.getName())
                .replace("{PREFIX}", pfx)
                .replace("%prefix%", pfx)
                .replace("{MONEY}", money)
                .replace("{KASA}", money)
                .replace("{ONLINE}", String.valueOf(Bukkit.getOnlinePlayers().size()))
                .replace("{MAX}", String.valueOf(Bukkit.getMaxPlayers()));
    }

    private String applyPrefix(String template, String pfx) {
        String coloredPfx = (pfx == null) ? "" : color(pfx);
        boolean hasPrefix = !ChatColor.stripColor(coloredPfx).trim().isEmpty();
        if (!hasPrefix) {
            return template
                    .replace("&8[{PREFIX}&8]", "")
                    .replace("[{PREFIX}]", "")
                    .replace("{PREFIX}", "")
                    .replace("%prefix%", "");
        }
        return template
                .replace("{PREFIX}", pfx)
                .replace("%prefix%", pfx);
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }
}
